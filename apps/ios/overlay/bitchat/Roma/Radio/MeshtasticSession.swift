// SPDX-License-Identifier: GPL-3.0-or-later
import CoreBluetooth
import Combine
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
    @Published private(set) var radioName = "Meshtastic"
    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var input: CBCharacteristic?
    private var output: CBCharacteristic?
    private var configID: UInt32 = 0
    private var hopLimit: UInt32 = 3
    @Published private(set) var radioSettings = ""
    private var myNode: UInt32 = 0
    private var configSent = false
    private var reading = false
    private var writes: [(Foundation.Data, UInt32?)] = []
    private var writing = false
    private var timer: Task<Void, Never>?
    private var scanTask: Task<Void, Never>?
    private var archiveKey: String?
    private var archiveHealthy = true
    /// USB serial radios found on this Mac. Always empty on iPhone.
    @Published private(set) var serialPorts: [String] = []
    #if os(macOS)
    private var serial: MeshtasticSerialLink?
    #endif
    private var usingSerial: Bool {
        #if os(macOS)
        return serial != nil
        #else
        return false
        #endif
    }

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
            session.archiveKey = nil; session.radioName = "Meshtastic"
        }
    }
    static func resumeAfterPanic() { panicBlocked = false }
    func scan() {
        guard !Self.panicBlocked else { error = "Limpeza de dados pendente."; return }
        guard central.state == .poweredOn else { error = "Ative e autorize o Bluetooth."; return }
        guard peripheral == nil, !usingSerial else { return }
        scanTask?.cancel()
        radios = []; error = nil; scanning = true; state = "Buscando rádios"
        central.scanForPeripherals(withServices: [Self.service], options: nil)
        scanTask = Task { try? await Task.sleep(for: .seconds(15)); if !Task.isCancelled && self.scanning { self.central.stopScan(); self.scanning = false; self.state = "Selecione um rádio" } }
    }
    func connect(_ radio: CBPeripheral) {
        guard !Self.panicBlocked else { error = "Limpeza de dados pendente."; return }
        guard central.state == .poweredOn else { error = "Ative o Bluetooth."; return }
        disconnect(); central.stopScan(); scanning = false; radios = []
        peripheral = radio; radio.delegate = self; radioName = radio.name ?? "Meshtastic"
        archiveKey = "roma.mesh.messages.\(radio.identifier.uuidString)"
        guard loadArchive(archiveKey!) else { radio.delegate = nil; peripheral = nil; state = "Desconectado"; return }
        nodes = []; channels = [:]; myNode = 0; hopLimit = 3; radioSettings = ""; error = nil; state = "Conectando"
        central.connect(radio); deadline("A conexão/configuração do rádio expirou.", seconds: 45)
    }
    #if os(macOS)
    func refreshSerialPorts() { serialPorts = MeshtasticSerialLink.ports() }

    /// Desktop path: the same Meshtastic client API over a USB cable instead of Bluetooth.
    func connectSerial(_ path: String) {
        guard !Self.panicBlocked else { error = "Limpeza de dados pendente."; return }
        disconnect(); central.stopScan(); scanning = false; radios = []
        let port = (path as NSString).lastPathComponent
        radioName = "Meshtastic USB"
        archiveKey = "roma.mesh.messages.usb.\(port)"
        guard loadArchive(archiveKey!) else { state = "Desconectado"; return }
        nodes = []; channels = [:]; myNode = 0; hopLimit = 3; radioSettings = ""; error = nil; state = "Conectando"
        let link = MeshtasticSerialLink(path: path, onFrame: { [weak self] bytes in self?.serialFrame(bytes) },
                                        onClose: { [weak self] in self?.serialClosed() })
        do {
            try link.open()
            serial = link
            try link.wake()
            configID = UInt32.random(in: 1...UInt32.max)
            try link.write(try RadioCodec.config(configID))
            configSent = true; state = "Carregando configuração"
            deadline("A conexão/configuração do rádio expirou.", seconds: 45)
        } catch {
            link.close(); serial = nil; state = "Desconectado"
            self.error = "Não foi possível abrir \(port): \(error.localizedDescription)"
        }
    }

    private func serialFrame(_ bytes: Foundation.Data) {
        guard serial != nil else { return }
        do { apply(try FromRadio(serializedBytes: bytes)) }
        catch { self.error = "Pacote Meshtastic inválido."; disconnect() }
    }

    private func serialClosed() {
        guard serial != nil else { return }
        disconnect(); error = "Rádio USB desconectado."; refreshSerialPorts()
    }
    #endif

    func disconnect() {
        #if os(macOS)
        serial?.close(); serial = nil
        #endif
        scanTask?.cancel(); scanTask = nil
        timer?.cancel(); timer = nil; ready = false; scanning = false; configSent = false; reading = false; writing = false
        failPending(); writes = []; input = nil; output = nil; central.stopScan()
        if let p = peripheral { p.delegate = nil; central.cancelPeripheralConnection(p) }
        peripheral = nil; state = "Desconectado"
    }
    func markRead(_ thread: String) {
        for i in messages.indices where messages[i].thread == thread { messages[i].unread = false }; save()
    }
    func send(_ text: String, thread: String, channel: UInt32) {
        guard writes.count < 8 else { error = "Aguarde o envio das mensagens pendentes."; return }
        guard channels[channel] != nil else { error = "Escolha um canal configurado no rádio."; return }
        guard ready else { error = "Conecte um rádio e aguarde a configuração."; return }
        let to: UInt32
        if thread.hasPrefix("c:") { to = UInt32.max } else if let n = UInt32(thread.dropFirst(2)), n != 0, n != myNode { to = n }
        else { error = "Destino inválido."; return }
        var id = UInt32.random(in: 1...UInt32.max)
        while messages.contains(where: { $0.outgoing && $0.from == myNode && $0.packetID == id }) { id = UInt32.random(in: 1...UInt32.max) }
        do {
            let bytes = try RadioCodec.text(text, to: to, channel: channel, id: id, hopLimit: hopLimit)
            if usingSerial {
                guard bytes.count <= MeshtasticStreamFramer.maxPayload else { error = "Mensagem grande demais para o rádio."; return }
            } else {
                guard let p = peripheral, bytes.count <= p.maximumWriteValueLength(for: .withResponse) else {
                    error = "O limite Bluetooth deste rádio é insuficiente para a mensagem."; return
                }
            }
            error = nil
            messages.append(RadioMessage(id: UUID().uuidString, packetID: id, from: myNode, to: to,
                channel: channel, text: text, date: Date(), outgoing: true, status: "Enviando ao rádio", unread: false))
            guard save() else {
                if let index = messages.firstIndex(where: { $0.packetID == id && $0.outgoing }) { messages[index].status = "Não salvo — não enviado" }
                return
            }
            #if os(macOS)
            if let serial {
                do {
                    try serial.write(bytes)
                    if let index = messages.firstIndex(where: { $0.packetID == id && $0.outgoing }) {
                        messages[index].status = "Enviado ao rádio — sem confirmação de leitura"; save()
                    }
                } catch {
                    self.error = "Falha ao enviar pelo cabo USB."; disconnect()
                }
                return
            }
            #endif
            writes.append((bytes, id)); pump()
        } catch { self.error = "Use texto de até 200 bytes UTF‑8 e um canal configurado." }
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
        guard !reading, !writing, !writes.isEmpty, let p = peripheral, let output else { return }
        writing = true; p.writeValue(writes[0].0, for: output, type: .withResponse)
        if ready { deadline("Sem resposta Bluetooth do rádio.", seconds: 15) }
    }
    private func drain() {
        guard configSent, !reading, !writing, let p = peripheral, let input else { return }
        reading = true; p.readValue(for: input)
        if ready { deadline("A leitura Bluetooth expirou.", seconds: 15) }
    }
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        // A USB radio does not depend on Bluetooth.
        if central.state != .poweredOn, !usingSerial { disconnect(); error = "Bluetooth indisponível ou sem permissão." }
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
        if let id = item.1, let index = messages.firstIndex(where: { $0.packetID == id && $0.outgoing }) {
            messages[index].status = "Enviado ao rádio — sem confirmação de leitura"; save()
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
            recordNode(info.num, name: info.user.longName.isEmpty ? info.user.shortName : info.user.longName)
        case .channel(let channel):
            if channel.index >= 0, channel.index < 8, channel.role != .disabled {
                channels[UInt32(channel.index)] = channel.settings.name.isEmpty ? "Canal \(channel.index)" : String(channel.settings.name.prefix(40))
            }
        case .configCompleteID(let id):
            if id == configID, myNode != 0 { ready = true; state = "Conectado a \(radioName)"; timer?.cancel() }
        case .config(let config):
            if case .lora(let lora)? = config.payloadVariant {
                hopLimit = min(7, lora.hopLimit)
                radioSettings = "Região: \(lora.region) · Saltos: \(hopLimit)"
            }
        case .queueStatus(let queue):
            if queue.res != 0, let index = messages.firstIndex(where: { $0.outgoing && $0.from == myNode && $0.packetID == queue.meshPacketID }) {
                messages[index].status = "Rádio recusou a mensagem (fila ocupada)"; save()
            }
        case .packet(let packet): receive(packet)
        case .rebooted(let rebooted): if rebooted { error = "O rádio reiniciou. Conecte novamente."; disconnect() }
        default: break // Do not retain position, keys, telemetry or radio configuration.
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
