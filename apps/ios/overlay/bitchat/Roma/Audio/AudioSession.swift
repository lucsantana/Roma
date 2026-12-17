// SPDX-License-Identifier: GPL-3.0-or-later
import AVFoundation
import Combine
import Foundation
import CoreGraphics
import ImageIO
import RomaAudioDSP
#if os(iOS)
import UIKit
#endif

private final class AudioReceiver {
    let handle: UnsafeMutableRawPointer
    init?(_ image: Bool) {
        guard let pointer = roma_audio_create(image ? 1 : 0) else { return nil }
        handle = pointer
    }
    deinit { roma_audio_destroy(handle) }
}

@MainActor
final class AudioSession: ObservableObject {
    private static let sessions = NSHashTable<AudioSession>.weakObjects()
    @Published var sstv = false
    @Published var encrypted = true
    @Published var sharedKey = AudioEnvelope.newKey()
    @Published var draft = ""
    @Published var vox = false
    @Published private(set) var busy = false
    @Published private(set) var listening = false
    @Published private(set) var status = "Pronto"
    @Published var error: String?
    @Published private(set) var progress: Float = 0
    @Published var photo = AudioSession.testImage()
    @Published private(set) var receivedImage: [UInt32]?
    @Published private(set) var receivedComplete = false
    @Published private(set) var messages: [AudioEntry] = []
    @Published private(set) var gallery: [AudioEntry] = []
    @Published private(set) var ready = false
    @Published private(set) var more = Set(["secure", "open", "photo"])
    @Published private(set) var loadingPages = Set<String>()
    @Published var visibleKind: String? = "secure"
    private let archive: AudioArchive
    private let clock: () -> TimeInterval
    private let files = DispatchQueue(label: "org.roma.audio.archive", qos: .utility)
    var contentEpoch: Int { archive.epoch }
    private var archiveEpoch = 0
    private var healthy = true
    private var pendingEntry: AudioEntry?
    private var pendingImage: [UInt32]?
    private var idleDeadline: AudioIdleDeadline?
    #if os(iOS)
    private var previousIdleSetting: Bool?
    #else
    private var activity: NSObjectProtocol?
    #endif
    private var engine: AVAudioEngine?
    private var player: AVAudioPlayerNode?
    private var generation = UUID()
    private var receiver: AudioReceiver?
    private let worker = DispatchQueue(label: "org.roma.audio.codec", qos: .userInitiated)
    private var tapped = false
    private var subscriptions = Set<AnyCancellable>()
    private var seen: [String] = []
    private var meter: Timer?

    init(archive: AudioArchive = .shared, clock: @escaping () -> TimeInterval = { ProcessInfo.processInfo.systemUptime }) {
        self.archive = archive; self.clock = clock
        Self.sessions.add(self)
        restoreArchive()
        #if os(iOS)
        NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)
            .receive(on: DispatchQueue.main).sink { [weak self] _ in self?.stop() }.store(in: &subscriptions)
        NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)
            .receive(on: DispatchQueue.main).sink { [weak self] note in
                if note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { self?.stop() }
            }.store(in: &subscriptions)
        #endif
    }
    static func stopForPanic() {
        AudioArchive.shared.block()
        for session in sessions.allObjects { session.stop(); session.resetMemory(); session.ready = false }
    }
    static func resumeAfterPanic() {
        AudioArchive.shared.resume()
        for session in sessions.allObjects { session.restoreArchive() }
    }
    private func awake(_ value: Bool) {
        #if os(iOS)
        if value {
            if previousIdleSetting == nil { previousIdleSetting = UIApplication.shared.isIdleTimerDisabled }
            UIApplication.shared.isIdleTimerDisabled = true
        } else if let previous = previousIdleSetting {
            UIApplication.shared.isIdleTimerDisabled = previous; previousIdleSetting = nil
        }
        #else
        // A desktop station must not sleep in the middle of an SSTV image or a text burst.
        if value, activity == nil {
            activity = ProcessInfo.processInfo.beginActivity(options: [.userInitiated, .idleSystemSleepDisabled, .idleDisplaySleepDisabled],
                                                             reason: "ROMA Áudio transmitindo ou recebendo")
        } else if !value, let current = activity {
            ProcessInfo.processInfo.endActivity(current); activity = nil
        }
        #endif
    }
    private func stored(_ work: @escaping @Sendable (AudioArchive, Int) throws -> Void) {
        let store = archive, epoch = archiveEpoch
        files.async { [weak self] in
            do { try work(store, epoch) }
            catch is CancellationError { }
            catch {
                DispatchQueue.main.async { [weak self] in
                    guard let self, self.archive.epoch == epoch else { return }
                    self.healthy = false; self.ready = false; self.stop(outcome: "Falha no envio")
                    self.error = "Falha no arquivo de áudio. Os dados existentes foram preservados: \(error.localizedDescription)"
                }
            }
        }
    }
    private func restoreArchive() {
        ready = false; healthy = true; error = nil; archiveEpoch = archive.epoch
        let store = archive, epoch = archiveEpoch
        files.async { [weak self] in
            do {
                let settings = try store.settings(epoch: epoch)
                let secure = try store.page(kind: "secure", before: nil, epoch: epoch)
                let open = try store.page(kind: "open", before: nil, epoch: epoch)
                let gallery = try store.page(kind: "photo", before: nil, epoch: epoch)
                DispatchQueue.main.async { [weak self] in
                    guard let self, store.epoch == epoch else { return }
                    self.sharedKey = settings.sharedKey; self.vox = settings.vox
                    self.messages = (secure + open).sorted { $0.id < $1.id }; self.gallery = gallery
                    self.more = Set(zip(["secure", "open", "photo"], [secure.count, open.count, gallery.count]).filter { $0.1 == 50 }.map { $0.0 })
                    self.ready = true; self.markRead(self.visibleKind)
                }
            } catch {
                DispatchQueue.main.async { [weak self] in
                    guard let self, store.epoch == epoch else { return }
                    self.healthy = false; self.error = "Não foi possível abrir o arquivo de áudio. Os dados foram preservados: \(error.localizedDescription)"
                }
            }
        }
    }
    func loadMore(_ kind: String) {
        guard ready, healthy, more.contains(kind), !loadingPages.contains(kind) else { return }
        loadingPages.insert(kind)
        let before = (kind == "photo" ? gallery : messages.filter { $0.kind == kind }).map(\.filename).min()
        let store = archive, epoch = archiveEpoch
        files.async { [weak self] in
            do {
                let page = try store.page(kind: kind, before: before, epoch: epoch)
                DispatchQueue.main.async { [weak self] in
                    guard let self, store.epoch == epoch else { return }
                    self.loadingPages.remove(kind)
                    if page.count < 50 { self.more.remove(kind) }
                    if kind == "photo" { self.gallery += page.filter { entry in !self.gallery.contains { $0.id == entry.id } } }
                    else { self.messages += page.filter { entry in !self.messages.contains { $0.id == entry.id } }; self.messages.sort { $0.id < $1.id }; self.markRead(self.visibleKind) }
                }
            } catch {
                DispatchQueue.main.async { [weak self] in
                    guard let self, store.epoch == epoch else { return }
                    self.loadingPages.remove(kind); self.error = "Não foi possível carregar mais itens. Os dados foram preservados."
                }
            }
        }
    }
    func markRead(_ kind: String?) {
        visibleKind = kind
        for index in messages.indices where isVisible(messages[index].kind) && messages[index].unread {
            messages[index].unread = false
            let entry = messages[index]; stored { try $0.save(entry, epoch: $1) }
        }
    }
    /// "text" is the unified conversation: encrypted and open messages are shown together.
    private func isVisible(_ kind: String) -> Bool { visibleKind == kind || (visibleKind == "text" && kind != "photo") }
    private func append(_ entry: AudioEntry, pixels: [UInt32]? = nil) {
        if entry.text == nil { gallery.insert(entry, at: 0) }
        else { messages.append(entry) }
        stored { try $0.save(entry, pixels: pixels, epoch: $1) }
    }
    func delete(_ entry: AudioEntry) {
        let store = archive, epoch = archiveEpoch
        files.async { [weak self] in
            do {
                try store.delete(entry, epoch: epoch)
                DispatchQueue.main.async { [weak self] in
                    guard let self, store.epoch == epoch else { return }
                    self.messages.removeAll { $0.id == entry.id }; self.gallery.removeAll { $0.id == entry.id }
                }
            } catch { DispatchQueue.main.async { [weak self] in if store.epoch == epoch { self?.error = "Não foi possível excluir o item." } } }
        }
    }
    func pixels(_ entry: AudioEntry) async throws -> [UInt32] {
        let store = archive, epoch = archiveEpoch
        let value: [UInt32] = try await withCheckedThrowingContinuation { continuation in
            files.async { continuation.resume(with: Result { try store.pixels(entry, epoch: epoch) }) }
        }
        guard store.epoch == epoch else { throw CancellationError() }
        return value
    }
    func saveSettings(key: String? = nil) {
        guard ready, healthy, !busy else { return }
        do {
            let value = try AudioPairing.key(key ?? sharedKey)
            sharedKey = value
            let settings = AudioSettings(sharedKey: value, vox: vox)
            stored { try $0.saveSettings(settings, epoch: $1) }
        } catch { self.error = error.localizedDescription }
    }
    private func recognized() { idleDeadline?.recognized(now: clock()) }


    private func configure() throws {
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker])
        try session.setPreferredSampleRate(16000)
        try session.setActive(true)
        #endif
    }
    func send() {
        guard ready, healthy, !busy else { return }
        let wire: Data?
        do { wire = sstv ? nil : try AudioEnvelope.encode(draft, encrypted: encrypted, sharedKey: sharedKey) }
        catch { self.error = error.localizedDescription; return }
        stop(); let token = generation
        busy = true; awake(true); error = nil; status = "Preparando áudio"
        if sstv { pendingImage = photo }
        else {
            let entry = AudioEntry(outgoing: true, encrypted: encrypted, text: draft, state: "Transmitindo")
            pendingEntry = entry; append(entry); draft = ""
        }
        let image = sstv ? photo : nil, leading = vox ? Int32(1080) : 0
        worker.async { [weak self] in
            var pcm = [Int16](repeating: 0, count: 42*16000)
            let n: Int32
            if let image {
                n = image.withUnsafeBufferPointer { p in roma_audio_encode_sstv(p.baseAddress, Int32(p.count), leading, &pcm, Int32(pcm.count)) }
            } else if let wire {
                n = wire.withUnsafeBytes { p in roma_audio_encode_text(p.bindMemory(to: UInt8.self).baseAddress, Int32(p.count), leading, &pcm, Int32(pcm.count)) }
            } else { n = -1 }
            let result = n > 0 ? Array(pcm.prefix(Int(n))) : nil
            DispatchQueue.main.async { [weak self] in
                guard let self, self.generation == token else { return }
                guard let result else { self.stop(outcome: "Falha no envio"); self.error = "Não foi possível gerar áudio."; return }
                do { try self.play(result, token: token) }
                catch { self.stop(outcome: "Falha no envio"); self.error = error.localizedDescription }
            }
        }
    }
    private func play(_ pcm: [Int16], token: UUID) throws {
        try configure()
        let engine = AVAudioEngine(), player = AVAudioPlayerNode()
        let format = AVAudioFormat(standardFormatWithSampleRate: 16000, channels: 1)!
        guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(pcm.count)), let samples = buffer.floatChannelData?[0] else {
            throw AudioEnvelope.Failure("Saída de áudio indisponível.")
        }
        buffer.frameLength = AVAudioFrameCount(pcm.count)
        for i in pcm.indices { samples[i] = Float(pcm[i])/32768 }
        engine.attach(player); engine.connect(player, to: engine.mainMixerNode, format: format)
        self.engine = engine; self.player = player
        try engine.start()
        player.scheduleBuffer(buffer, completionCallbackType: .dataPlayedBack) { [weak self] _ in
            DispatchQueue.main.async { guard let self, self.generation == token else { return }; self.stop(outcome: "Transmitida — entrega não confirmada") }
        }
        player.play(); status = "Transmitindo áudio — não confirma entrega"
        let start = Date(), duration = Double(pcm.count)/16000
        meter = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.generation == token else { return }
                self.progress = Float(min(1,Date().timeIntervalSince(start)/duration))
            }
        }
        if let meter { RunLoop.main.add(meter, forMode: .common) }
    }
    func requestListen() {
        guard ready, healthy, !busy else { return }
        let token = generation
        AVCaptureDevice.requestAccess(for: .audio) { [weak self] allowed in
            Task { @MainActor in
                guard let self, self.generation == token else { return }
                if allowed { self.listen() } else { self.error = "Autorize o microfone para receber por áudio." }
            }
        }
    }
    private func listen() {
        stop(); let token = generation, imageMode = sstv, key = sharedKey
        do {
            try configure()
            let engine = AVAudioEngine(), input = engine.inputNode
            let source = input.outputFormat(forBus: 0)
            guard source.sampleRate > 0, source.channelCount > 0,
                  let target = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16000, channels: 1, interleaved: false),
                  let converter = AVAudioConverter(from: source, to: target),
                  let rx = AudioReceiver(imageMode) else { throw AudioEnvelope.Failure("Microfone ou decoder indisponível.") }
            receiver = rx; self.engine = engine; var lastLines: Int32 = 0
            let slots = DispatchSemaphore(value: 4)
            let queue = worker
            input.installTap(onBus: 0, bufferSize: 2048, format: source) { [weak self] buffer, _ in
                guard slots.wait(timeout: .now()) == .success else { return }
                guard buffer.format == source else {
                    slots.signal()
                    DispatchQueue.main.async { [weak self] in
                        guard let self, self.generation == token else { return }
                        self.stop(); self.error = "A entrada de áudio mudou. Inicie a recepção novamente."
                    }
                    return
                }
                // Copy before returning the tap: AVAudioEngine owns and reuses its input buffer.
                guard let copy = AVAudioPCMBuffer(pcmFormat: source, frameCapacity: buffer.frameLength) else { slots.signal(); return }
                copy.frameLength = buffer.frameLength
                let src = UnsafeMutableAudioBufferListPointer(buffer.mutableAudioBufferList)
                let dst = UnsafeMutableAudioBufferListPointer(copy.mutableAudioBufferList)
                for i in 0..<min(src.count,dst.count) {
                    guard src[i].mDataByteSize <= dst[i].mDataByteSize else { slots.signal(); return }
                    if let from = src[i].mData, let to = dst[i].mData { memcpy(to,from,Int(src[i].mDataByteSize)) }
                }
                queue.async {
                    defer { slots.signal() }
                    guard let output = AVAudioPCMBuffer(pcmFormat: target, frameCapacity: 8192) else { return }
                    var provided = false, conversionError: NSError?
                    converter.convert(to: output, error: &conversionError) { _, status in
                        if provided { status.pointee = .noDataNow; return nil }
                        provided = true; status.pointee = .haveData; return copy
                    }
                    guard conversionError == nil, output.frameLength > 0, let samples = output.int16ChannelData?[0] else { return }
                    let got = roma_audio_feed(rx.handle,samples,Int32(output.frameLength)) > 0
                    if imageMode {
                        let lines = roma_audio_lines(rx.handle)
                        if lines < lastLines { lastLines = 0 }
                        if got || lines-lastLines >= 8 {
                            lastLines = lines
                            var pixels = [UInt32](repeating: 0,count: 320*240)
                            guard roma_audio_image(rx.handle,&pixels,Int32(pixels.count)) > 0 else { return }
                            DispatchQueue.main.async { [weak self] in
                                guard let self, self.generation == token else { return }
                                self.recognized()
                                self.receivedImage = pixels; self.receivedComplete = got; self.progress = got ? 1 : Float(lines)/240
                                if got {
                                    self.status = "Imagem recebida — sem criptografia"
                                    self.append(AudioEntry(outgoing: false, encrypted: false, state: "Recebida"), pixels: pixels)
                                }
                            }
                        }
                    } else if got {
                        var bytes = [UInt8](repeating: 0,count: 170)
                        let n = roma_audio_text(rx.handle,&bytes,170)
                        let data = Data(bytes.prefix(Int(n)))
                        DispatchQueue.main.async { [weak self] in
                            guard let self, self.generation == token else { return }
                            self.recognized()
                            do {
                                let frame = try AudioEnvelope.decode(data, sharedKey: key)
                                if let token = frame.token {
                                    guard !self.seen.contains(token) else { return }
                                    self.seen.append(token); if self.seen.count > 256 { self.seen.removeFirst() }
                                }
                                let kind = frame.encrypted ? "secure" : "open"
                                self.append(AudioEntry(outgoing: false, encrypted: frame.encrypted, text: frame.text, state: "Recebida", unread: !self.isVisible(kind)))
                                self.error = nil
                            } catch { self.error = "Pacote criptografado rejeitado. Verifique a chave compartilhada." }
                        }
                    }
                }
            }
            tapped = true
            try engine.start(); busy = true; listening = true; awake(true); error = nil
            idleDeadline = AudioIdleDeadline(now: clock())
            meter = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
                Task { @MainActor in
                    guard let self, self.generation == token else { return }
                    if self.idleDeadline?.expired(now: self.clock()) == true {
                        self.stop(); self.status = "Pronto — Recepção encerrada por inatividade"
                    }
                }
            }
            if let meter { RunLoop.main.add(meter, forMode: .common) }
            status = "Ouvindo — \(sstv ? "SSTV Robot 36" : "Rattlegram")"
        } catch { stop(); self.error = error.localizedDescription }
    }
    func stop(outcome: String = "Cancelada") {
        if var entry = pendingEntry {
            pendingEntry = nil; entry.state = outcome
            if let index = messages.firstIndex(where: { $0.id == entry.id }) { messages[index] = entry }
            let saved = entry; stored { try $0.save(saved, epoch: $1) }
        }
        if let image = pendingImage {
            pendingImage = nil
            if outcome == "Transmitida — entrega não confirmada" { append(AudioEntry(outgoing: true, encrypted: false, state: outcome), pixels: image) }
        }
        idleDeadline = nil; awake(false)
        generation = UUID(); meter?.invalidate(); meter = nil
        if let engine { if tapped { engine.inputNode.removeTap(onBus: 0) }; player?.stop(); engine.stop() }
        tapped = false
        engine = nil; player = nil
        // In-flight worker closures retain their receiver until decoding finishes.
        receiver = nil
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif
        busy = false; listening = false; status = "Pronto"; progress = 0
    }
    private func resetMemory() {
        sharedKey = ""; draft = ""; messages = []; gallery = []; receivedImage = nil; receivedComplete = false; photo = Self.testImage(); seen = []; loadingPages = []; vox = false
    }
    func clear() {
        stop(); ready = false
        let store = archive
        store.block(); let epoch = store.epoch; resetMemory()
        files.async { [weak self] in
            do {
                try store.erase(expectedEpoch: epoch)
                guard store.resume(expectedEpoch: epoch + 1) else { return }
                DispatchQueue.main.async { if store.epoch == epoch + 1 { self?.restoreArchive() } }
            } catch is CancellationError { }
            catch { DispatchQueue.main.async { if store.epoch == epoch + 1 { self?.error = "Limpeza de áudio pendente. Tente novamente." } } }
        }
    }
    static func testImage() -> [UInt32] {
        let colors: [UInt32] = [0xffff0000,0xff00ff00,0xff0000ff,0xffffff00,0xff00ffff,0xffff00ff,0xffffffff,0xff333333]
        return (0..<320*240).map { colors[($0%320)/40] }
    }
    static func cgImage(_ pixels: [UInt32]) -> CGImage? {
        guard pixels.count == 320*240 else { return nil }
        let data = pixels.withUnsafeBytes { Data($0) } as CFData
        guard let provider = CGDataProvider(data: data) else { return nil }
        return CGImage(width: 320,height: 240,bitsPerComponent: 8,bitsPerPixel: 32,bytesPerRow: 1280,
                       space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: [.byteOrder32Little,CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedFirst.rawValue)],
                       provider: provider,decode: nil,shouldInterpolate: true,intent: .defaultIntent)
    }
    func loadPhoto(_ data: Data) throws {
        guard data.count <= 30*1024*1024, let source = CGImageSourceCreateWithData(data as CFData,nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source,0,[kCGImageSourceCreateThumbnailFromImageAlways: true,
                 kCGImageSourceCreateThumbnailWithTransform: true,kCGImageSourceThumbnailMaxPixelSize: 640] as CFDictionary) else {
            throw AudioEnvelope.Failure("Não foi possível abrir essa imagem.")
        }
        var pixels = [UInt32](repeating: 0xff000000,count: 320*240)
        let okay = pixels.withUnsafeMutableBytes { storage -> Bool in
            guard let ctx = CGContext(data: storage.baseAddress,width: 320,height: 240,bitsPerComponent: 8,bytesPerRow: 1280,
                space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGBitmapInfo.byteOrder32Little.rawValue|CGImageAlphaInfo.premultipliedFirst.rawValue) else { return false }
            let scale = min(320.0/Double(image.width),240.0/Double(image.height))
            let w = Double(image.width)*scale, h = Double(image.height)*scale
            ctx.draw(image,in: CGRect(x: (320-w)/2,y: (240-h)/2,width: w,height: h)); return true
        }
        guard okay else { throw AudioEnvelope.Failure("Imagem inválida.") }; photo = pixels
    }
}
