// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
@testable import bitchat

final class AudioEnvelopeTests: XCTestCase {
    func testSharedCompatibilityVector() throws {
        let key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        let packet = "R1:AAECAwQFBgcICQoLFU2bWuWwll2gea2r3oW7zHqr72daCCsRuJnBOOQqr/U="
        XCTAssertEqual(try AudioEnvelope.decode(Data(packet.utf8),sharedKey: key).text,"ROMA UTF-8: olá")
    }
    func testEncryptionAndRejection() throws {
        let key = AudioEnvelope.newKey()
        let frame = try AudioEnvelope.encode("Olá ROMA", encrypted: true, sharedKey: key)
        XCTAssertEqual(try AudioEnvelope.decode(frame, sharedKey: key).text,"Olá ROMA")
        XCTAssertTrue(try AudioEnvelope.decode(frame, sharedKey: key).encrypted)
        XCTAssertNotEqual(frame,try AudioEnvelope.encode("Olá ROMA",encrypted: true,sharedKey: key))
        XCTAssertThrowsError(try AudioEnvelope.decode(frame,sharedKey: AudioEnvelope.newKey()))
        var changed = frame; changed[changed.count-4] = changed[changed.count-4] == 65 ? 66 : 65
        XCTAssertThrowsError(try AudioEnvelope.decode(changed,sharedKey: key))
    }
    func testByteLimitsAndPlaintext() throws {
        let key = AudioEnvelope.newKey()
        XCTAssertLessThanOrEqual(try AudioEnvelope.encode(String(repeating: "a",count: 95),encrypted: true,sharedKey: key).count,170)
        XCTAssertThrowsError(try AudioEnvelope.encode(String(repeating: "é",count: 48),encrypted: true,sharedKey: key))
        XCTAssertEqual(try AudioEnvelope.encode(String(repeating: "a",count: 170),encrypted: false,sharedKey: "").count,170)
        XCTAssertFalse(try AudioEnvelope.decode(Data("aberta".utf8),sharedKey: "").encrypted)
        XCTAssertThrowsError(try AudioEnvelope.encode("R1:aberta",encrypted: false,sharedKey: ""))
        XCTAssertThrowsError(try AudioEnvelope.decode(Data("R1:inválido".utf8),sharedKey: key))
    }
}
