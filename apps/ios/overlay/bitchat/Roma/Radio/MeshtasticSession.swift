// SPDX-License-Identifier: GPL-3.0-or-later
import CoreBluetooth
import Combine
import CryptoKit
import Foundation
import MeshtasticProtobufs

@MainActor
final class MeshtasticSession: NSObject, ObservableObject, @preconcurrency CBCentralManagerDelegate, @preconcurrency CBPeripheralDelegate {
    private static let sessions = NSHashTable<MeshtasticSession>.weakObjects()
    private static var panicBlocked = false
    static let service = CBUUID(string: "6ba1b218-15a8-461f-9fa8-5dcae273eafd")
    private static let fromRadio = CBUUID(string: "2c55e69e-4993-11ed-b878-0242ac120002")
    private static let toRadio = CBUUID(string: "f75c76d2-129e-4dad-a1dd-7866124401e7")
    private static let fromNum = CBUUID(string: "ed9da18c-a800-4f66-a670-aa7547e34453")
    @Published private(set) var radios: [CBPeripheral] = []
    @Published private(set) var nodes: [RadioNode] = []
    @Published private(set) var channels: [UInt32: String] = [:]
    @Published private(set) var messages: [RadioMessage] = []
    @Published private(set) var state = "Desconectado"
    @Published private(set) var ready = false
    @Published private(set) var scanning = false
    @Published private(set) var error: String?
    @Published var requestedThread: String?
    @Published private(set) var multiple = UserDefaults.standard.bool(forKey: "roma.mesh.multiple")
    @Published private(set) var activeBatch: String?
    @Published private var awaitingQueue: UInt32?
    private var queueDeadline: Task<Void, Never>?
    @Published private(set) var radioName = "Meshtastic"
    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var input: CBCharacteristic?
    private var output: CBCharacteristic?
    private var configID: UInt32 = 0
    private var hopLimit: UInt32 = 3
    @Published private(set) var radioSettings = ""
    @Published private(set) var owner: User?
    @Published private(set) var lora: Config.LoRaConfig?
    @Published private(set) var editableChannels: [Int32: Channel] = [:]
    @Published private(set) var adminStatus: String?
    @Published private(set) var adminBusy = false
    @Published private(set) var configRevision = 0
    private var managed = false
    private var adminFrames: [(Foundation.Data, UInt32)] = []
    private var adminFlight: UInt32?
    private var adminDeadline: Task<Void, Never>?
    private var review: (key: String, node: UInt32, edit: RadioEdit)?
    private var myNode: UInt32 = 0
    var canEdit: Bool { ready && !managed && !adminBusy }
    var needsReview: Bool { review != nil && review?.key == archiveKey && !ready }
    private var lastRadio: CBPeripheral?

    func reconnectForReview() {
        if needsReview, let lastRadio { connect(lastRadio) }
    }

    func applyEdit(_ edit: RadioEdit, revision: Int) {
        guard canEdit, revision == configRevision, activeBatch == nil, writes.isEmpty,
              let key = archiveKey, let peripheral else {
            adminStatus = "Aguarde ou recarregue a configuração do rádio."
            return
        }
        let commands = edit.commands
        if commands.isEmpty { adminStatus = "Nenhuma alteração."; return }
        do {
            var ids = Set(messages.map(\.packetID))
            let frames = try commands.map { command -> (Foundation.Data, UInt32) in
                var id = UInt32.random(in: 1...UInt32.max)
                while !ids.insert(id).inserted { id = UInt32.random(in: 1...UInt32.max) }
                var data = DataMessage(); data.portnum = .adminApp; data.payload = try command.serializedData()
                var packet = MeshPacket(); packet.id = id; packet.to = myNode; packet.decoded = data
                packet.wantAck = true; packet.priority = .reliable
                var frame = ToRadio(); frame.packet = packet
                let bytes = try frame.serializedData()
                guard bytes.count <= peripheral.maximumWriteValueLength(for: .withResponse) else {
                    throw RadioEditError("A conexão Bluetooth não comporta esta alteração.")
                }
                return (bytes, id)
            }
            adminBusy = true; error = nil
            adminStatus = "Salvando configuração no rádio…"
            review = (key, myNode, edit)
            adminFrames = frames
            pump()
        } catch { adminStatus = error.localizedDescription }
    }

    private func stopAdmin() {
        if adminBusy { adminStatus = "Resultado parcial ou incerto. Reconecte o mesmo rádio para conferir." }
        adminBusy = false; adminFrames = []; adminFlight = nil
        adminDeadline?.cancel(); adminDeadline = nil
    }

    private func adminWritten(_ id: UInt32) {
        adminDeadline?.cancel()
        adminDeadline = Task { [weak self] in
            try? await Task.sleep(for: .seconds(10))
            guard let self, !Task.isCancelled, self.adminFlight == id else { return }
            self.stopAdmin()
            self.disconnect()
        }
    }

    private func adminResult(_ id: UInt32, accepted: Bool) {
        guard adminFlight == id else { return }
        adminFlight = nil; adminDeadline?.cancel(); adminDeadline = nil
        guard accepted else {
            stopAdmin()
            disconnect()
            return
        }
        if adminFrames.isEmpty { reloadRadio() }
    }

    private func reloadRadio() {
        ready = false; configSent = false
        owner = nil; lora = nil; editableChannels = [:]; channels = [:]; managed = false
        configID = UInt32.random(in: 1...UInt32.max)
        state = "Conferindo configuração"
        adminStatus = "Conferindo alterações no mesmo rádio…"
        if let bytes = try? RadioCodec.config(configID) {
            writes.append((bytes, nil))
            deadline("Reconecte o mesmo rádio para conferir a configuração.", seconds: 30)
            pump()
        } else { disconnect() }
    }
    private var configSent = false
    private var reading = false
    private var writes: [(Foundation.Data, UInt32?)] = []
    private var writing = false
    private var timer: Task<Void, Never>?
    private var scanTask: Task<Void, Never>?
    private var archiveKey: String?
    @Published private var drafts: [String: String] = [:]
    func draft(_ thread: String) -> String { drafts[(archiveKey ?? "") + ":" + thread] ?? "" }
    func setDraft(_ text: String, thread: String) { drafts[(archiveKey ?? "") + ":" + thread] = text }
    private var archiveHealthy = true

    override init() {
        super.init()
        Self.sessions.add(self)
        central = CBCentralManager(delegate: self, queue: .main)
        archiveKey = UserDefaults.standard.string(forKey: "roma.mesh.lastArchive")
        radioName = UserDefaults.standard.string(forKey: "roma.mesh.lastRadioName") ?? "Meshtastic"
        if !Self.panicBlocked, let key = archiveKey { _ = loadArchive(key) }
    }
    var threads: [RadioThread] {
        Dictionary(grouping: messages, by: \.thread).compactMap { key, values in
            guard let last = values.last else { return nil }
            return RadioThread(id: key, name: title(key), last: last, unread: values.contains { $0.unread })
        }.sorted { $0.last.date > $1.last.date }
    }
    func title(_ thread: String) -> String {
        if thread.hasPrefix("c:"), let n = UInt32(thread.dropFirst(2)) { return channels[n] ?? "Canal \(n)" }
        let n = UInt32(thread.dropFirst(2)) ?? 0
        return nodes.first { $0.id == n }?.name ?? String(format: "!%08x", n)
    }
    static func stopForPanic() {
        panicBlocked = true
        for session in sessions.allObjects {
            session.disconnect(); session.messages = []; session.nodes = []; session.channels = [:]
            session.review = nil; session.lastRadio = nil; session.adminStatus = nil
            session.drafts = [:]; session.archiveKey = nil; session.radioName = "Meshtastic"; session.multiple = false
        }
    }
    static func resumeAfterPanic() { panicBlocked = false }
    func scan() {
        guard !Self.panicBlocked else { error = "Limpeza de dados pendente."; return }
        guard central.state == .poweredOn else { error = "Ative e autorize o Bluetooth."; return }
        guard peripheral == nil else { return }
        scanTask?.cancel()
        radios = []; error = nil; scanning = true; state = "Buscando rádios"
        central.scanForPeripherals(withServices: [Self.service], options: nil)
        scanTask = Task { try? await Task.sleep(for: .seconds(15)); if !Task.isCancelled && self.scanning { self.central.stopScan(); self.scanning = false; self.state = "Selecione um rádio" } }
    }
    func connect(_ radio: CBPeripheral) {
        guard !Self.panicBlocked else { error = "Limpeza de dados pendente."; return }
        guard central.state == .poweredOn else { error = "Ative o Bluetooth."; return }
        disconnect(); central.stopScan(); scanning = false; radios = []
        peripheral = radio; lastRadio = radio; radio.delegate = self; radioName = radio.name ?? "Meshtastic"
        archiveKey = "roma.mesh.messages.\(radio.identifier.uuidString)"
        guard loadArchive(archiveKey!) else { radio.delegate = nil; peripheral = nil; state = "Desconectado"; return }
        nodes = []; channels = [:]; myNode = 0; hopLimit = 3; radioSettings = ""; error = nil; state = "Conectando"
        owner = nil; lora = nil; editableChannels = [:]; managed = false; configRevision += 1
        if review?.key != archiveKey { review = nil; adminStatus = nil }
        central.connect(radio); deadline("A conexão/configuração do rádio expirou.", seconds: 45)
    }
    func disconnect() {
        scanTask?.cancel(); scanTask = nil
        timer?.cancel(); timer = nil; ready = false; scanning = false; configSent = false; reading = false; writing = false
        stopAdmin(); owner = nil; lora = nil; editableChannels = [:]; configRevision += 1
        pauseBatch(); failPending(); writes = []; input = nil; output = nil; central.stopScan()
        if let p = peripheral { p.delegate = nil; central.cancelPeripheralConnection(p) }
        peripheral = nil; state = "Desconectado"
    }
    func markRead(_ thread: String) {
        for i in messages.indices where messages[i].thread == thread { messages[i].unread = false }; save()
    }
    func setMultiple(_ enabled: Bool) {
        guard !Self.panicBlocked else { return }
        multiple = enabled
        UserDefaults.standard.set(enabled, forKey: "roma.mesh.multiple")
    }

    private func destination(_ thread: String) -> UInt32? {
        if thread.hasPrefix("c:") { return UInt32.max }
        guard let node = UInt32(thread.dropFirst(2)), node != 0, node != myNode else { return nil }
        return node
    }

    func textLimit(thread: String, channel: UInt32) -> Int {
        guard ready, let peripheral, let to = destination(thread) else { return RadioCodec.textLimit }
        let maxWrite = peripheral.maximumWriteValueLength(for: .withResponse)
        var low = 0, high = RadioCodec.textLimit
        while low < high {
            let size = (low + high + 1) / 2
            let sample = try? RadioCodec.text(String(repeating: "x", count: size), to: to, channel: channel, id: .max, hopLimit: hopLimit)
            if let sample, sample.count <= maxWrite { low = size } else { high = size - 1 }
        }
        return low
    }

    private func protection(channel: UInt32) -> String? {
        guard let config = editableChannels[Int32(channel)], let lora,
              let settings = try? config.serializedData(), let network = try? lora.serializedData() else { return nil }
        var digest = SHA256()
        digest.update(data: settings)
        digest.update(data: network)
        return Foundation.Data(digest.finalize()).base64EncodedString()
    }

    var canResumeBatch: Bool { ready && !adminBusy && activeBatch == nil && awaitingQueue == nil && !writing }

    func pendingBatch(thread: String) -> RadioMessage? {
        messages.first { $0.thread == thread && $0.status == "Aguardando envio" && $0.batch != nil }
    }

    func send(_ text: String, thread: String, channel: UInt32) -> Bool {
        guard !adminBusy, activeBatch == nil, awaitingQueue == nil, writes.count < 8 else { error = "Aguarde o envio das mensagens pendentes."; return false }
        guard ready, channels[channel] != nil, let to = destination(thread) else {
            error = "Conecte um rádio e escolha um destino e um canal."; return false
        }
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let parts = MessageParts.split(text, limit: textLimit(thread: thread, channel: channel), multiple: multiple) else {
            error = "O texto excede o limite de envio."; return false
        }
        error = nil
        let batch = parts.count > 1 ? UUID().uuidString : nil
        let protection = batch == nil ? nil : protection(channel: channel)
        if batch != nil && protection == nil { error = "Aguarde a leitura da configuração do canal."; return false }
        for part in parts {
            var id = UInt32.random(in: 1...UInt32.max)
            while messages.contains(where: { $0.outgoing && $0.from == myNode && $0.packetID == id }) { id = UInt32.random(in: 1...UInt32.max) }
            messages.append(RadioMessage(id: UUID().uuidString, packetID: id, from: myNode, to: to,
                channel: channel, text: part, date: Date(), outgoing: true, status: "Aguardando envio", unread: false, batch: batch, protection: protection))
        }
        if let batch {
            guard save() else { return false }
            activeBatch = batch
            pump()
            return true
        }
        return enqueue(messages.count - 1)
    }

    func resume(_ message: RadioMessage) {
        guard canResumeBatch, message.from == myNode, channels[message.channel] != nil,
              message.status == "Aguardando envio", let batch = message.batch else { return }
        guard let expected = message.protection, expected == protection(channel: message.channel) else {
            error = "O canal ou o perfil LoRa mudou. Confira as configurações ou descarte as partes pendentes."; return
        }
        error = nil
        activeBatch = batch
        pump()
    }

    func stopSequence() { activeBatch = nil }

    func discardBatch(_ message: RadioMessage) {
        guard activeBatch == nil, let batch = message.batch else { return }
        for index in messages.indices where messages[index].batch == batch && messages[index].status == "Aguardando envio" {
            messages[index].status = "Cancelada antes do envio"
        }
        save()
    }

    private func pauseBatch() {
        activeBatch = nil; awaitingQueue = nil; queueDeadline?.cancel(); queueDeadline = nil
    }

    private func enqueue(_ index: Int) -> Bool {
        let message = messages[index]
        guard let data = try? RadioCodec.text(message.text, to: message.to, channel: message.channel, id: message.packetID, hopLimit: hopLimit),
              let peripheral, data.count <= peripheral.maximumWriteValueLength(for: .withResponse) else {
            error = "O limite Bluetooth deste rádio é insuficiente para a mensagem."
            if message.batch == nil { messages.remove(at: index) }
            pauseBatch()
            return false
        }
        messages[index].status = "Enviando ao rádio"
        guard save() else { return false }
        writes.append((data, message.packetID))
        pump()
        return true
    }

    private func waitForQueue(_ id: UInt32) {
        awaitingQueue = id
        queueDeadline?.cancel()
        queueDeadline = Task { [weak self] in
            try? await Task.sleep(for: .seconds(10))
            guard let self, !Task.isCancelled, self.awaitingQueue == id else { return }
            self.pauseBatch()
            if let index = self.messages.firstIndex(where: { $0.packetID == id && $0.status == "Enviado ao rádio — sem confirmação de leitura" }) {
                self.messages[index].status = "Enviado ao rádio — resultado da fila desconhecido"; self.save()
            }
            self.error = "Sem resposta da fila do rádio. Confira o histórico antes de retomar."
        }
    }
    private func deadline(_ message: String, seconds: Int) {
        timer?.cancel()
        timer = Task { try? await Task.sleep(for: .seconds(seconds)); guard !Task.isCancelled else { return }; self.error = message; self.disconnect() }
    }
    private func loadArchive(_ key: String) -> Bool {
        do {
            messages = try RadioArchive.load(key: key, defaults: .standard).map { var m = $0; if m.status == "Enviando ao rádio" { m.status = "Resultado desconhecido" }; return m }
            archiveHealthy = true; return true
        } catch {
            archiveHealthy = false; messages = []; self.error = "Histórico ilegível. Os dados foram preservados; não conecte este rádio até recuperar ou apagar o arquivo."; return false
        }
    }
    @discardableResult
    private func save() -> Bool {
        guard !Self.panicBlocked, archiveHealthy else { return false }
        guard let key = archiveKey else { return true }
        do {
            try RadioArchive.store(messages, key: key, defaults: .standard)
            UserDefaults.standard.set(key, forKey: "roma.mesh.lastArchive")
            UserDefaults.standard.set(radioName, forKey: "roma.mesh.lastRadioName")
            return true
        } catch {
            archiveHealthy = false; self.error = "Falha ao salvar o histórico. O rádio foi desconectado para evitar novas perdas."; disconnect(); return false
        }
    }
    private func failPending() {
        for i in messages.indices where messages[i].status == "Enviando ao rádio" { messages[i].status = "Resultado desconhecido — reenvie manualmente se necessário" }; save()
    }
    private func pump() {
        guard !reading, !writing, let p = peripheral, let output else { return }
        if writes.isEmpty, ready, adminBusy, adminFlight == nil, !adminFrames.isEmpty {
            let next = adminFrames.removeFirst(); adminFlight = next.1; writes.append(next)
        }
        if writes.isEmpty, ready, let batch = activeBatch, awaitingQueue == nil {
            if let index = messages.firstIndex(where: { $0.batch == batch && $0.status == "Aguardando envio" }) { _ = enqueue(index) }
            else { pauseBatch() }
            return
        }
        guard !writes.isEmpty else { return }
        writing = true; p.writeValue(writes[0].0, for: output, type: .withResponse)
        if ready { deadline("Sem resposta Bluetooth do rádio.", seconds: 15) }
    }
    private func drain() {
        guard configSent, !reading, !writing, let p = peripheral, let input else { return }
        reading = true; p.readValue(for: input)
        if ready { deadline("A leitura Bluetooth expirou.", seconds: 15) }
    }
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        if central.state != .poweredOn { disconnect(); error = "Bluetooth indisponível ou sem permissão." }
    }
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        if !radios.contains(where: { $0.identifier == peripheral.identifier }) { radios.append(peripheral) }
    }
    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard self.peripheral === peripheral else { return }
        state = "Carregando configuração"; peripheral.discoverServices([Self.service])
    }
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard self.peripheral === peripheral else { return }; self.error = "Não foi possível conectar ao rádio."; disconnect()
    }
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard self.peripheral === peripheral else { return }; disconnect()
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard self.peripheral === peripheral else { return }
        guard error == nil, let service = peripheral.services?.first(where: { $0.uuid == Self.service }) else { self.error = "Serviço Meshtastic não encontrado."; disconnect(); return }
        peripheral.discoverCharacteristics([Self.fromRadio, Self.toRadio, Self.fromNum], for: service)
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard self.peripheral === peripheral else { return }
        guard error == nil else { self.error = "Falha ao ler o serviço Meshtastic."; disconnect(); return }
        input = service.characteristics?.first { $0.uuid == Self.fromRadio }
        output = service.characteristics?.first { $0.uuid == Self.toRadio }
        guard input != nil, output != nil, let notify = service.characteristics?.first(where: { $0.uuid == Self.fromNum }) else { self.error = "Rádio sem a API Meshtastic esperada."; disconnect(); return }
        peripheral.setNotifyValue(true, for: notify)
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        guard self.peripheral === peripheral, characteristic.uuid == Self.fromNum else { return }
        guard error == nil, characteristic.isNotifying else { self.error = "Falha ao ativar notificações do rádio."; disconnect(); return }
        configID = UInt32.random(in: 1...UInt32.max)
        do { writes.append((try RadioCodec.config(configID), nil)); pump() }
        catch { self.error = "Falha ao iniciar a configuração."; disconnect() }
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard self.peripheral === peripheral, characteristic.uuid == Self.toRadio, writing, !writes.isEmpty else { return }
        let item = writes.removeFirst(); writing = false
        guard error == nil else { self.error = "O rádio recusou a escrita Bluetooth."; disconnect(); return }
        if item.1 == nil { configSent = true }
        if let id = item.1, id == adminFlight { adminWritten(id) }
        if let id = item.1, let index = messages.firstIndex(where: { $0.packetID == id && $0.outgoing }) {
            messages[index].status = "Enviado ao rádio — sem confirmação de leitura"; save()
            if messages[index].batch != nil { waitForQueue(id) }
        }
        if ready { timer?.cancel() }
        drain()
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard self.peripheral === peripheral else { return }
        if characteristic.uuid == Self.fromNum { if error == nil { drain() }; return }
        guard characteristic.uuid == Self.fromRadio else { return }
        reading = false
        guard error == nil, let bytes = characteristic.value, bytes.count <= 512 else { self.error = "Erro na leitura do rádio."; disconnect(); return }
        if bytes.isEmpty { if ready { timer?.cancel() }; pump(); return }
        do { apply(try FromRadio(serializedBytes: bytes)) }
        catch { self.error = "Pacote Meshtastic inválido."; disconnect(); return }
        drain()
    }
    private func apply(_ frame: FromRadio) {
        switch frame.payloadVariant {
        case .myInfo(let info): myNode = info.myNodeNum; nodes.removeAll { $0.id == myNode }
        case .nodeInfo(let info):
            if info.num == myNode && info.hasUser { owner = info.user }
            recordNode(info.num, name: info.user.longName.isEmpty ? info.user.shortName : info.user.longName)
        case .channel(let channel):
            if (0..<8).contains(channel.index) {
                editableChannels[channel.index] = channel
                if channel.role == .disabled { channels.removeValue(forKey: UInt32(channel.index)); return }
                channels[UInt32(channel.index)] = channel.settings.name.isEmpty ? "Canal \(channel.index)" : String(channel.settings.name.prefix(40))
            }
        case .configCompleteID(let id):
            if !ready, id == configID, myNode != 0 {
                ready = true; state = "Conectado a \(radioName)"; timer?.cancel(); configRevision += 1
                adminBusy = false
                if let review, review.key == archiveKey && review.node == myNode {
                    adminStatus = review.edit.verification(owner: owner, lora: lora, channels: editableChannels)
                    self.review = nil
                } else if review != nil { adminStatus = "O identificador do rádio mudou. Confira os valores."; review = nil }
            }
        case .config(let config):
            if case .security(let settings)? = config.payloadVariant { managed = settings.isManaged }
            if case .lora(let lora)? = config.payloadVariant {
                self.lora = lora
                hopLimit = min(7, lora.hopLimit)
                radioSettings = "Região: \(lora.region) · Saltos: \(hopLimit)"
            }
        case .queueStatus(let queue):
            adminResult(queue.meshPacketID, accepted: queue.res == 0 || queue.res == 35)
            if awaitingQueue == queue.meshPacketID {
                awaitingQueue = nil; queueDeadline?.cancel(); queueDeadline = nil
                if queue.res != 0 && queue.res != 35 { pauseBatch(); error = "A fila do rádio recusou uma parte." }
            }
            if queue.res != 0 && queue.res != 35, let index = messages.firstIndex(where: { $0.outgoing && $0.from == myNode && $0.packetID == queue.meshPacketID }) {
                messages[index].status = "Rádio recusou a mensagem (fila ocupada)"; save()
            }
        case .packet(let packet): receive(packet)
        case .rebooted(let rebooted): if rebooted { error = "O rádio reiniciou. Conecte novamente."; disconnect() }
        default: break
        }
    }
    private func recordNode(_ id: UInt32, name: String) {
        guard id != 0, id != myNode else { return }
        let label = name.isEmpty ? String(format: "!%08x", id) : String(name.prefix(80))
        if let index = nodes.firstIndex(where: { $0.id == id }) { nodes[index] = RadioNode(id: id, name: label) }
        else if nodes.count < 1000 { nodes.append(RadioNode(id: id, name: label)) }
    }
    private func receive(_ packet: MeshPacket) {
        guard case .decoded(let data)? = packet.payloadVariant else { return }
        if data.portnum == .nodeinfoApp, data.payload.count <= 233,
           let user = try? MeshtasticProtobufs.User(serializedBytes: data.payload) {
            recordNode(packet.from, name: user.longName.isEmpty ? user.shortName : user.longName); return
        }
        if data.portnum == .routingApp, packet.from == myNode || packet.from == 0, data.requestID == adminFlight,
           let routing = try? Routing(serializedBytes: data.payload), case .errorReason(let reason)? = routing.variant {
            adminResult(data.requestID, accepted: reason == .none)
            return
        }
        if data.portnum == .routingApp, data.requestID != 0,
           let index = messages.firstIndex(where: { $0.outgoing && $0.from == myNode && $0.packetID == data.requestID && (packet.from == myNode || packet.from == $0.to) }),
           let routing = try? Routing(serializedBytes: data.payload) {
            guard case .errorReason(let reason)? = routing.variant else { return }
            messages[index].status = reason == .none ? "ACK Meshtastic recebido — não é leitura" : "Falha na rede: \(reason)"
            save(); return
        }
        guard data.portnum == .textMessageApp, data.payload.count <= 233,
              let text = String(data: data.payload, encoding: .utf8), !text.isEmpty else { return }
        guard !messages.suffix(500).contains(where: { $0.from == packet.from && $0.packetID == packet.id && $0.text == text }), packet.from != myNode,
              packet.to == UInt32.max || packet.to == myNode else { return }
        if !nodes.contains(where: { $0.id == packet.from }) { recordNode(packet.from, name: "") }
        messages.append(RadioMessage(id: UUID().uuidString, packetID: packet.id, from: packet.from, to: packet.to,
            channel: packet.channel, text: text, date: Date(), outgoing: false, status: packet.pkiEncrypted ? "Rádio indica PKI Meshtastic" : "Recebido sem PKI; proteção depende do canal", unread: true)); save()
    }
}
