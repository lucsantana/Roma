// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import CryptoKit
import BitFoundation

struct AudioEntry: Codable, Identifiable, Equatable, Sendable {
    var id = String(format: "%013lld", Int64(Date().timeIntervalSince1970 * 1000)) + "-" + UUID().uuidString
    var date = Date()
    var outgoing: Bool
    var encrypted: Bool
    var text: String?
    var state: String
    var unread = false
    var kind: String { text == nil ? "photo" : encrypted ? "secure" : "open" }
    var filename: String { id + "." + kind }
}
struct AudioSettings: Codable, Sendable {
    var sharedKey = AudioEnvelope.newKey()
    var vox = false
    var multiple: Bool?
}
struct AudioSequence: Codable, Sendable {
    var id = UUID()
    var parts: [String]
    var next = 0
    var inFlight: AudioEntry?
    var process: UUID?
    let keyID: String?
}
struct AudioIdleDeadline {
    private(set) var deadline: TimeInterval
    init(now: TimeInterval) { deadline = now + 60 }
    mutating func recognized(now: TimeInterval) { deadline = now + 60 }
    func expired(now: TimeInterval) -> Bool { now >= deadline }
}

enum AudioPairing {
    static let prefix = "roma-audio-key:v1:"
    static func key(_ input: String, qr: Bool = false) throws -> String {
        let value = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if qr && !value.hasPrefix(prefix) { throw AudioEnvelope.Failure("QR de chave ROMA inválido ou versão incompatível.") }
        let raw = qr ? String(value.dropFirst(prefix.count)) : value
        guard let bytes = Data(base64Encoded: raw), bytes.count == 32 else {
            throw AudioEnvelope.Failure("Use uma chave de 32 bytes em Base64.")
        }
        return bytes.base64EncodedString()
    }
}

// One encrypted record per item: paging never decrypts the entire gallery/history.
final class AudioArchive: @unchecked Sendable {
    static let shared = AudioArchive()
    private static let process = UUID()
    private let lock = NSRecursiveLock()
    private var revision = 0
    private var blocked = false
    private let root: URL
    private let keychain: KeychainManagerProtocol
    private let keyName = "roma.audio.archive.v1"
    init(root: URL? = nil, keychain: KeychainManagerProtocol = KeychainManager.makeDefault()) {
        self.root = root ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("RomaAudio", isDirectory: true)
        self.keychain = keychain
    }
    var epoch: Int { lock.lock(); defer { lock.unlock() }; return revision }
    private func checked<T>(_ epoch: Int, _ body: () throws -> T) throws -> T {
        lock.lock(); defer { lock.unlock() }
        guard !blocked, epoch == revision else { throw CancellationError() }
        return try body()
    }
    func block() { lock.lock(); defer { lock.unlock() }; blocked = true; revision += 1 }
    @discardableResult
    func resume(expectedEpoch: Int? = nil) -> Bool {
        lock.lock(); defer { lock.unlock() }
        guard expectedEpoch == nil || expectedEpoch == revision else { return false }
        blocked = false; return true
    }
    private func key() throws -> SymmetricKey {
        switch keychain.getIdentityKeyWithResult(forKey: keyName) {
        case .success(let bytes):
            guard bytes.count == 32 else { throw AudioEnvelope.Failure("Chave do arquivo de áudio inválida. Os dados foram preservados.") }
            return SymmetricKey(data: bytes)
        case .itemNotFound: break
        default: throw AudioEnvelope.Failure("Chave do arquivo de áudio indisponível. Os dados foram preservados.")
        }
        // Never replace a missing key while an existing archive may still depend on it.
        if FileManager.default.fileExists(atPath: root.path), !(try FileManager.default.contentsOfDirectory(atPath: root.path)).isEmpty {
            throw AudioEnvelope.Failure("Chave do arquivo de áudio indisponível. Os dados foram preservados.")
        }
        let key = SymmetricKey(size: .bits256)
        guard keychain.saveIdentityKey(key.withUnsafeBytes { Data($0) }, forKey: keyName) else {
            throw AudioEnvelope.Failure("Não foi possível proteger o arquivo de áudio.")
        }
        return key
    }
    private func url(_ name: String) throws -> URL {
        guard !name.contains("/"), !name.contains("..") else { throw AudioEnvelope.Failure("Registro inválido.") }
        return root.appendingPathComponent(name)
    }
    private func write(_ bytes: Data, name: String) throws {
        let key = try key()
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        var directory = root
        var values = URLResourceValues(); values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
        let sealed = try AES.GCM.seal(bytes, using: key, authenticating: Data(name.utf8))
        guard let data = sealed.combined else { throw AudioEnvelope.Failure("Falha ao proteger arquivo.") }
        #if os(iOS)
        try data.write(to: url(name), options: [.atomic, .completeFileProtection])
        #else
        try data.write(to: url(name), options: .atomic)
        #endif
    }
    private func read(_ name: String) throws -> Data {
        let data = try Data(contentsOf: url(name))
        return try AES.GCM.open(AES.GCM.SealedBox(combined: data), using: key(), authenticating: Data(name.utf8))
    }
    func settings(epoch: Int) throws -> AudioSettings {
        try checked(epoch) {
            if FileManager.default.fileExists(atPath: try url("settings").path) {
                let value = try JSONDecoder().decode(AudioSettings.self, from: read("settings"))
                _ = try AudioPairing.key(value.sharedKey)
                return value
            }
            if FileManager.default.fileExists(atPath: root.path), !(try FileManager.default.contentsOfDirectory(atPath: root.path)).isEmpty {
                throw AudioEnvelope.Failure("Configuração de áudio indisponível. Os dados foram preservados.")
            }
            let value = AudioSettings(); try write(JSONEncoder().encode(value), name: "settings"); return value
        }
    }
    func saveSettings(_ settings: AudioSettings, epoch: Int) throws {
        try checked(epoch) { try write(JSONEncoder().encode(settings), name: "settings") }
    }
    func sequence(_ kind: String, epoch: Int) throws -> AudioSequence? {
        try checked(epoch) {
            guard var value = try readSequence(kind) else { return nil }
            guard (2...5).contains(value.parts.count), (0...value.parts.count).contains(value.next) else {
                throw AudioEnvelope.Failure("Sequência de áudio inválida.")
            }
            if var interrupted = value.inFlight {
                if value.process == Self.process { return nil }
                let existing = FileManager.default.fileExists(atPath: try url(interrupted.filename).path)
                if !existing {
                    interrupted.state = "Resultado desconhecido — envio interrompido"
                    try save(interrupted, epoch: epoch)
                }
                value.inFlight = nil; value.process = nil
                try saveSequence(value.next < value.parts.count ? value : nil, kind: kind, epoch: epoch)
            }
            return value.next < value.parts.count ? value : nil
        }
    }

    func reserveSequence(_ expected: AudioSequence, reservation: AudioSequence, kind: String, epoch: Int) throws {
        try checked(epoch) {
            let current = try readSequence(kind)
            guard (current == nil && expected.next == 0) ||
                  (current?.id == expected.id && current?.next == expected.next && current?.inFlight == nil) else {
                throw AudioEnvelope.Failure("A sequência mudou em outra janela. Reabra a conversa.")
            }
            var value = reservation; value.process = Self.process
            try saveSequence(value, kind: kind, epoch: epoch)
        }
    }

    func finishSequence(_ reservation: AudioSequence, kind: String, entry: AudioEntry, epoch: Int) throws {
        try checked(epoch) {
            try save(entry, epoch: epoch)
            guard let current = try readSequence(kind), current.id == reservation.id, current.next == reservation.next else { return }
            var value = current; value.inFlight = nil; value.process = nil
            try saveSequence(value.next < value.parts.count ? value : nil, kind: kind, epoch: epoch)
        }
    }

    func discardSequence(_ expected: AudioSequence, kind: String, epoch: Int) throws {
        try checked(epoch) {
            guard let current = try readSequence(kind), current.id == expected.id, current.next == expected.next, current.inFlight == nil else { return }
            try saveSequence(nil, kind: kind, epoch: epoch)
        }
    }

    private func readSequence(_ kind: String) throws -> AudioSequence? {
        let name = "pending-" + kind
        guard FileManager.default.fileExists(atPath: try url(name).path) else { return nil }
        return try JSONDecoder().decode(AudioSequence.self, from: read(name))
    }

    func saveSequence(_ value: AudioSequence?, kind: String, epoch: Int) throws {
        try checked(epoch) {
            let name = "pending-" + kind
            if let value { try write(JSONEncoder().encode(value), name: name) }
            else if FileManager.default.fileExists(atPath: try url(name).path) { try FileManager.default.removeItem(at: url(name)) }
        }
    }

    func save(_ entry: AudioEntry, pixels: [UInt32]? = nil, epoch: Int) throws {
        try checked(epoch) {
            if let pixels {
                guard pixels.count == 320*240 else { throw AudioEnvelope.Failure("Imagem inválida.") }
                try write(pixels.withUnsafeBytes { Data($0) }, name: entry.id + ".pixels")
            }
            try write(JSONEncoder().encode(entry), name: entry.filename)
        }
    }
    func page(kind: String, before: String?, epoch: Int) throws -> [AudioEntry] {
        try checked(epoch) {
            guard ["secure", "open", "photo"].contains(kind) else { throw AudioEnvelope.Failure("Arquivo inválido.") }
            guard FileManager.default.fileExists(atPath: root.path) else { return [] }
            // shortcut: filenames are sorted in memory; add an index if directory enumeration becomes slow.
            let names = try FileManager.default.contentsOfDirectory(atPath: root.path)
                .filter { $0.hasSuffix("." + kind) && (before == nil || $0 < before!) }.sorted(by: >).prefix(50)
            return try names.map { name in
                var entry = try JSONDecoder().decode(AudioEntry.self, from: read(name))
                guard entry.filename == name else { throw AudioEnvelope.Failure("Registro de áudio inválido.") }
                if entry.outgoing && entry.state == "Transmitindo" {
                    entry.state = "Resultado desconhecido — envio interrompido"
                    try write(JSONEncoder().encode(entry), name: name)
                }
                return entry
            }
        }
    }
    func pixels(_ entry: AudioEntry, epoch: Int) throws -> [UInt32] {
        try checked(epoch) {
            let bytes = try read(entry.id + ".pixels")
            guard bytes.count == 320*240*4 else { throw AudioEnvelope.Failure("Imagem arquivada inválida.") }
            return bytes.withUnsafeBytes { raw in (0..<320*240).map { raw.loadUnaligned(fromByteOffset: $0*4, as: UInt32.self) } }
        }
    }
    func delete(_ entry: AudioEntry, epoch: Int) throws {
        try checked(epoch) {
            try FileManager.default.removeItem(at: url(entry.filename))
            let image = try url(entry.id + ".pixels")
            if FileManager.default.fileExists(atPath: image.path) { try FileManager.default.removeItem(at: image) }
        }
    }
    func erase(expectedEpoch: Int? = nil) throws {
        lock.lock(); defer { lock.unlock() }
        guard expectedEpoch == nil || expectedEpoch == revision else { throw CancellationError() }
        blocked = true; revision += 1
        let removed = keychain.deleteIdentityKey(forKey: keyName)
        if FileManager.default.fileExists(atPath: root.path) { try FileManager.default.removeItem(at: root) }
        guard removed else { throw AudioEnvelope.Failure("Limpeza da chave de áudio pendente.") }
    }
}
