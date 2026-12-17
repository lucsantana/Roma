// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
#if os(macOS)
import Darwin
#endif

/// Meshtastic stream API used over USB serial: 0x94 0xC3, a 16-bit big-endian length, then one protobuf.
/// Bytes outside frames are the radio's debug console and are discarded.
/// https://meshtastic.org/docs/development/device/client-api/#streaming-version
struct MeshtasticStreamFramer {
    static let start1: UInt8 = 0x94
    static let start2: UInt8 = 0xC3
    static let maxPayload = 512
    /// Sent once before the first frame so a sleeping radio switches its serial port to the protobuf API.
    static let wake = Data(repeating: start2, count: 32)
    private var buffer: [UInt8] = []

    static func frame(_ payload: Data) throws -> Data {
        guard payload.count <= maxPayload else { throw RadioError.invalidMessage }
        var framed = Data([start1, start2, UInt8(payload.count >> 8), UInt8(payload.count & 0xff)])
        framed.append(payload)
        return framed
    }

    mutating func push(_ bytes: Data) -> [Data] {
        buffer.append(contentsOf: bytes)
        var frames: [Data] = []
        while true {
            guard let start = buffer.firstIndex(of: Self.start1) else { buffer.removeAll(); break }
            if start > 0 { buffer.removeFirst(start) }
            guard buffer.count >= 2 else { break }
            guard buffer[1] == Self.start2 else { buffer.removeFirst(); continue }
            guard buffer.count >= 4 else { break }
            let length = Int(buffer[2]) << 8 | Int(buffer[3])
            guard length <= Self.maxPayload else { buffer.removeFirst(); continue }
            guard buffer.count >= 4 + length else { break }
            frames.append(Data(buffer[4..<(4 + length)]))
            buffer.removeFirst(4 + length)
        }
        if buffer.count > 4 * Self.maxPayload { buffer.removeAll() }
        return frames
    }
}

#if os(macOS)
/// One USB serial connection to a Meshtastic radio (115200 8N1, raw). Frames are delivered on the main queue, in order.
final class MeshtasticSerialLink {
    let path: String
    private let queue = DispatchQueue(label: "org.roma.mesh.serial", qos: .userInitiated)
    private var fd: Int32 = -1
    private var source: DispatchSourceRead?
    private var framer = MeshtasticStreamFramer()
    private let onFrame: @MainActor (Data) -> Void
    private let onClose: @MainActor () -> Void

    /// Serial devices created by the USB bridges used on Meshtastic boards (CP210x, CH34x, FTDI, native USB CDC).
    static func ports() -> [String] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: "/dev")) ?? []
        let prefixes = ["cu.usbserial", "cu.usbmodem", "cu.SLAB_USBtoUART", "cu.wchusbserial"]
        return names.filter { name in prefixes.contains { name.hasPrefix($0) } }.sorted().map { "/dev/" + $0 }
    }

    init(path: String, onFrame: @escaping @MainActor (Data) -> Void, onClose: @escaping @MainActor () -> Void) {
        self.path = path; self.onFrame = onFrame; self.onClose = onClose
    }

    func open() throws {
        let handle = Darwin.open(path, O_RDWR | O_NOCTTY | O_NONBLOCK)
        guard handle >= 0 else { throw SerialError(String(cString: strerror(errno))) }
        var settings = termios()
        guard tcgetattr(handle, &settings) == 0 else { Darwin.close(handle); throw SerialError("Porta serial inválida.") }
        cfmakeraw(&settings)
        cfsetspeed(&settings, speed_t(B115200))
        settings.c_cflag |= tcflag_t(CLOCAL | CREAD)
        settings.c_cflag &= ~tcflag_t(CRTSCTS)
        guard tcsetattr(handle, TCSANOW, &settings) == 0 else { Darwin.close(handle); throw SerialError("Não foi possível configurar a porta serial.") }
        tcflush(handle, TCIOFLUSH)
        fd = handle
        let reader = DispatchSource.makeReadSource(fileDescriptor: handle, queue: queue)
        reader.setEventHandler { [weak self] in self?.readAvailable() }
        reader.setCancelHandler { Darwin.close(handle) }
        source = reader
        reader.resume()
    }

    func wake() throws { try queue.sync { try writeAll(MeshtasticStreamFramer.wake) } }

    func write(_ payload: Data) throws {
        let framed = try MeshtasticStreamFramer.frame(payload)
        try queue.sync { try writeAll(framed) }
    }

    func close() {
        queue.sync {
            source?.cancel(); source = nil; fd = -1
        }
    }

    private func writeAll(_ data: Data) throws {
        guard fd >= 0 else { throw SerialError("Rádio USB desconectado.") }
        var offset = 0
        var attempts = 0
        try data.withUnsafeBytes { (bytes: UnsafeRawBufferPointer) in
            guard let base = bytes.baseAddress else { return }
            while offset < data.count {
                let written = Darwin.write(fd, base + offset, data.count - offset)
                if written > 0 { offset += written; attempts = 0; continue }
                guard written < 0, errno == EAGAIN || errno == EINTR, attempts < 500 else {
                    throw SerialError("Falha ao escrever na porta USB.")
                }
                attempts += 1; usleep(2000)
            }
        }
    }

    private func readAvailable() {
        guard fd >= 0 else { return }
        var bytes = [UInt8](repeating: 0, count: 2048)
        let count = Darwin.read(fd, &bytes, bytes.count)
        if count > 0 {
            let frames = framer.push(Data(bytes[0..<count]))
            guard !frames.isEmpty else { return }
            let deliver = onFrame
            DispatchQueue.main.async { for frame in frames { deliver(frame) } }
        } else if count == 0 || (errno != EAGAIN && errno != EINTR) {
            // Unplugged: stop reading and let the session report it.
            source?.cancel(); source = nil; fd = -1
            let closed = onClose
            DispatchQueue.main.async { closed() }
        }
    }
}

struct SerialError: LocalizedError {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}
#endif
