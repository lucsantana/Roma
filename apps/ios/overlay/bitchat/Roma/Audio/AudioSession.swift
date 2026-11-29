// SPDX-License-Identifier: GPL-3.0-or-later
import AVFoundation
import Combine
import Foundation
import CoreGraphics
import ImageIO
import RomaAudioDSP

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
    @Published private(set) var status = "Pronto"
    @Published var error: String?
    @Published private(set) var progress: Float = 0
    @Published var photo = AudioSession.testImage()
    @Published private(set) var receivedImage: [UInt32]?
    @Published private(set) var messages: [String] = []
    private var engine: AVAudioEngine?
    private var player: AVAudioPlayerNode?
    private var generation = UUID()
    private var receiver: AudioReceiver?
    private let worker = DispatchQueue(label: "org.roma.audio.codec", qos: .userInitiated)
    private var tapped = false
    private var subscriptions = Set<AnyCancellable>()
    private var seen: [String] = []
    private var meter: Timer?

    init() {
        Self.sessions.add(self)
        #if os(iOS)
        NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)
            .receive(on: DispatchQueue.main).sink { [weak self] _ in self?.stop() }.store(in: &subscriptions)
        NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)
            .receive(on: DispatchQueue.main).sink { [weak self] note in
                if note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { self?.stop() }
            }.store(in: &subscriptions)
        #endif
    }
    static func stopForPanic() { for session in sessions.allObjects { session.clear() } }

    private func configure() throws {
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker])
        try session.setPreferredSampleRate(16000)
        try session.setActive(true)
        #endif
    }
    func send() {
        let wire: Data?
        do { wire = sstv ? nil : try AudioEnvelope.encode(draft, encrypted: encrypted, sharedKey: sharedKey) }
        catch { self.error = error.localizedDescription; return }
        stop(); let token = generation
        busy = true; error = nil; status = "Preparando áudio"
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
                guard let result else { self.stop(); self.error = "Não foi possível gerar áudio."; return }
                do { try self.play(result, token: token) }
                catch { self.stop(); self.error = error.localizedDescription }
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
            DispatchQueue.main.async { guard let self, self.generation == token else { return }; self.stop() }
        }
        player.play(); status = "Transmitindo áudio — não confirma entrega"
        let start = Date(), duration = Double(pcm.count)/16000
        meter = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.generation == token else { return }
                self.progress = Float(min(1,Date().timeIntervalSince(start)/duration))
            }
        }
    }
    func requestListen() {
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
                                self.receivedImage = pixels; self.progress = got ? 1 : Float(lines)/240
                                if got { self.status = "Imagem recebida — sem criptografia" }
                            }
                        }
                    } else if got {
                        var bytes = [UInt8](repeating: 0,count: 170)
                        let n = roma_audio_text(rx.handle,&bytes,170)
                        let data = Data(bytes.prefix(Int(n)))
                        DispatchQueue.main.async { [weak self] in
                            guard let self, self.generation == token else { return }
                            do {
                                let frame = try AudioEnvelope.decode(data, sharedKey: key)
                                if let token = frame.token {
                                    guard !self.seen.contains(token) else { return }
                                    self.seen.append(token); if self.seen.count > 256 { self.seen.removeFirst() }
                                }
                                self.messages.insert("\(frame.encrypted ? "🔒 Criptografada" : "Aberta"): \(frame.text)",at: 0)
                                self.messages = Array(self.messages.prefix(20)); self.error = nil
                            } catch { self.error = "Pacote criptografado rejeitado. Verifique a chave compartilhada." }
                        }
                    }
                }
            }
            tapped = true
            try engine.start(); busy = true; error = nil
            status = "Ouvindo — \(sstv ? "SSTV Robot 36" : "Rattlegram")"
        } catch { stop(); self.error = error.localizedDescription }
    }
    func stop() {
        generation = UUID(); meter?.invalidate(); meter = nil
        if let engine { if tapped { engine.inputNode.removeTap(onBus: 0) }; player?.stop(); engine.stop() }
        tapped = false
        engine = nil; player = nil
        // In-flight worker closures retain their receiver until decoding finishes.
        receiver = nil
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif
        busy = false; status = "Pronto"; progress = 0
    }
    func clear() {
        stop(); sharedKey = AudioEnvelope.newKey(); draft = ""; messages = []; receivedImage = nil; photo = Self.testImage(); seen = []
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
