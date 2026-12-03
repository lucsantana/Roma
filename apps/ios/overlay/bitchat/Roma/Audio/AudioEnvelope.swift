// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import CryptoKit

enum AudioEnvelope {
    static let prefix = "R1:"
    static let aad = Data("ROMA-AUDIO-1".utf8)
    static func newKey() -> String { SymmetricKey(size: .bits256).withUnsafeBytes { Data($0).base64EncodedString() } }
    static func key(_ value: String) throws -> SymmetricKey {
        guard let bytes = Data(base64Encoded: value.trimmingCharacters(in: .whitespacesAndNewlines)), bytes.count == 32 else {
            throw Failure("Use uma chave compartilhada de 256 bits (Base64).")
        }
        return SymmetricKey(data: bytes)
    }
    struct Failure: LocalizedError {
        let errorDescription: String?
        init(_ message: String) { errorDescription = message }
    }
    static func encode(_ text: String, encrypted: Bool, sharedKey: String) throws -> Data {
        let bytes = Data(text.utf8)
        guard !bytes.isEmpty, !bytes.contains(0) else { throw Failure("Digite uma mensagem sem bytes nulos.") }
        if encrypted {
            guard bytes.count <= 95 else { throw Failure("Com criptografia, o limite é 95 bytes.") }
            let box = try AES.GCM.seal(bytes, using: key(sharedKey), authenticating: aad)
            guard let combined = box.combined else { throw Failure("Falha ao criptografar.") }
            return Data((prefix + combined.base64EncodedString()).utf8)
        }
        guard bytes.count <= 170, !text.hasPrefix(prefix) else { throw Failure("Até 170 bytes; o prefixo R1: é reservado ao modo criptografado.") }
        return bytes
    }
    struct Received { let text: String; let encrypted: Bool; let token: String? }
    static func decode(_ bytes: Data, sharedKey: String) throws -> Received {
        guard bytes.count <= 170 else { throw Failure("Pacote de áudio grande demais.") }
        guard let text = String(data: bytes, encoding: .utf8) else { throw Failure("Texto inválido.") }
        if !text.hasPrefix(prefix) { return Received(text: text, encrypted: false, token: nil) }
        guard let combined = Data(base64Encoded: String(text.dropFirst(prefix.count))), combined.count >= 29 else {
            throw Failure("Pacote criptografado incompleto.")
        }
        let box = try AES.GCM.SealedBox(combined: combined)
        let clear = try AES.GCM.open(box, using: key(sharedKey), authenticating: aad)
        guard let message = String(data: clear, encoding: .utf8) else { throw Failure("Texto inválido.") }
        return Received(text: message, encrypted: true, token: text)
    }
}
