// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import Combine
#if os(iOS)
import UIKit
#endif
@testable import bitchat

final class AudioArchiveTests: XCTestCase {
    #if os(iOS)
    @MainActor
    func testStopRestoresIdleSettingAndRejectsLateEncoderCompletion() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let audio = AudioSession(archive: AudioArchive(root: root, keychain: MockKeychain()))
        let loaded = expectation(description: "archive loaded")
        let observation = audio.$ready.filter { $0 }.first().sink { _ in loaded.fulfill() }
        await fulfillment(of: [loaded], timeout: 5)
        withExtendedLifetime(observation) { }
        let previous = UIApplication.shared.isIdleTimerDisabled
        defer { UIApplication.shared.isIdleTimerDisabled = previous }
        UIApplication.shared.isIdleTimerDisabled = false
        audio.sstv = true; audio.send()
        XCTAssertNil(audio.photo); XCTAssertFalse(audio.busy)
        audio.photo = AudioSession.testImage(); audio.send()
        XCTAssertTrue(audio.busy); XCTAssertTrue(UIApplication.shared.isIdleTimerDisabled)
        audio.stop()
        XCTAssertFalse(audio.busy); XCTAssertFalse(UIApplication.shared.isIdleTimerDisabled)
        try await Task.sleep(nanoseconds: 600_000_000)
        XCTAssertFalse(audio.busy); XCTAssertFalse(UIApplication.shared.isIdleTimerDisabled)
        XCTAssertTrue(audio.gallery.isEmpty)
        UIApplication.shared.isIdleTimerDisabled = true
        audio.send(); audio.stop()
        XCTAssertTrue(UIApplication.shared.isIdleTimerDisabled)
    }
    #endif
    func testSequenceRecoversUncertainPartAndRetainsOriginalNumbering() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let archive = AudioArchive(root: root, keychain: MockKeychain())
        let epoch = archive.epoch
        _ = try archive.settings(epoch: epoch)
        let started = AudioEntry(outgoing: true, encrypted: false, text: "1/2 sintético", state: "Transmitindo")
        let pending = AudioSequence(parts: ["1/2 sintético", "2/2 restante"], next: 1, inFlight: started, keyID: nil)
        try archive.saveSequence(pending, kind: "open", epoch: epoch)
        let restored = try XCTUnwrap(archive.sequence("open", epoch: epoch))
        XCTAssertEqual(restored.parts[restored.next], "2/2 restante")
        XCTAssertNil(restored.inFlight)
        let page = try archive.page(kind: "open", before: nil, epoch: epoch)
        XCTAssertEqual(page.first?.state, "Resultado desconhecido — envio interrompido")
        XCTAssertEqual(page.first?.id, started.id)
        var reservation = restored; reservation.next = 2
        let second = AudioEntry(outgoing: true, encrypted: false, text: "2/2 restante", state: "Transmitindo")
        reservation.inFlight = second
        try archive.reserveSequence(restored, reservation: reservation, kind: "open", epoch: epoch)
        XCTAssertThrowsError(try archive.reserveSequence(restored, reservation: reservation, kind: "open", epoch: epoch))
        var completed = second; completed.state = "Transmitida"
        try archive.finishSequence(reservation, kind: "open", entry: completed, epoch: epoch)
        XCTAssertNil(try archive.sequence("open", epoch: epoch))
        XCTAssertEqual(try archive.page(kind: "open", before: nil, epoch: epoch).count, 2)
    }

    func testIdleDeadlineUsesRecognizedDataAndExactBoundary() {
        var idle = AudioIdleDeadline(now: 100)
        XCTAssertFalse(idle.expired(now: 159.99))
        XCTAssertTrue(idle.expired(now: 160))
        idle.recognized(now: 150)
        XCTAssertFalse(idle.expired(now: 209.99))
        XCTAssertTrue(idle.expired(now: 210))
    }
    func testPairingValidatesNamespaceVersionAndLength() throws {
        let key = AudioEnvelope.newKey()
        XCTAssertEqual(try AudioPairing.key(AudioPairing.prefix + key, qr: true), key)
        XCTAssertEqual(try AudioPairing.key(" \(key)\n"), key)
        for value in [key, "roma-audio-key:v2:" + key, AudioPairing.prefix + "YWJj", "https://example.com"] {
            XCTAssertThrowsError(try AudioPairing.key(value, qr: true))
        }
    }
    func testEncryptedArchivePagingRotationAndPanicBarrier() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let keys = MockKeychain()
        let archive = AudioArchive(root: root, keychain: keys)
        let epoch = archive.epoch
        let settings = try archive.settings(epoch: epoch)
        for i in 0..<53 {
            var entry = AudioEntry(outgoing: i % 2 == 0, encrypted: true, text: "segredo-\(i)", state: "Recebida")
            entry.id = String(format: "%013d", i) + "-entry"
            try archive.save(entry, epoch: epoch)
        }
        let page = try archive.page(kind: "secure", before: nil, epoch: epoch)
        XCTAssertEqual(page.count, 50)
        XCTAssertEqual(try archive.page(kind: "secure", before: page.last?.filename, epoch: epoch).count, 3)
        XCTAssertTrue(try archive.page(kind: "open", before: nil, epoch: epoch).isEmpty)
        let bytes = try Data(contentsOf: root.appendingPathComponent(page[0].filename))
        XCTAssertNil(bytes.range(of: Data("segredo".utf8)))
        var photo = AudioEntry(outgoing: false, encrypted: false, state: "Recebida")
        photo.id = "photo"
        let pixels = [UInt32](repeating: 0xff123456, count: 320*240)
        try archive.save(photo, pixels: pixels, epoch: epoch)
        XCTAssertEqual(try archive.pixels(photo, epoch: epoch), pixels)
        try archive.saveSettings(AudioSettings(sharedKey: AudioEnvelope.newKey(), vox: true), epoch: epoch)
        let reopened = AudioArchive(root: root, keychain: keys)
        XCTAssertNotEqual(try reopened.settings(epoch: reopened.epoch).sharedKey, settings.sharedKey)
        XCTAssertEqual(try reopened.page(kind: "secure", before: nil, epoch: reopened.epoch).count, 50)
        archive.block()
        XCTAssertThrowsError(try archive.save(page[0], epoch: epoch))
        try archive.erase()
        archive.resume()
        XCTAssertThrowsError(try archive.save(page[0], epoch: epoch))
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
        _ = try archive.settings(epoch: archive.epoch)
        XCTAssertTrue(try archive.page(kind: "photo", before: nil, epoch: archive.epoch).isEmpty)
        let oldClear = archive.epoch
        archive.block()
        XCTAssertFalse(archive.resume(expectedEpoch: oldClear))
        XCTAssertThrowsError(try archive.erase(expectedEpoch: oldClear))
        archive.resume()
    }
    func testTamperedMissingKeyAndWriteFailurePreserveArchive() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let keys = MockKeychain(), archive = AudioArchive(root: root, keychain: MockKeychain())
        let epoch = archive.epoch
        _ = try archive.settings(epoch: epoch)
        let entry = AudioEntry(outgoing: false, encrypted: false, text: "aberta", state: "Recebida")
        try archive.save(entry, epoch: epoch)
        let path = root.appendingPathComponent(entry.filename)
        var bytes = try Data(contentsOf: path); bytes[bytes.count-1] ^= 1; try bytes.write(to: path)
        XCTAssertThrowsError(try archive.page(kind: "open", before: nil, epoch: epoch))
        XCTAssertEqual(try Data(contentsOf: path), bytes)
        let missingKey = AudioArchive(root: root, keychain: keys)
        XCTAssertThrowsError(try missingKey.settings(epoch: missingKey.epoch))
        XCTAssertEqual(try Data(contentsOf: path), bytes)
        let file = root.appendingPathComponent("not-a-directory")
        try Data([1]).write(to: file)
        let failed = AudioArchive(root: file, keychain: MockKeychain())
        XCTAssertThrowsError(try failed.save(entry, epoch: failed.epoch))
        XCTAssertEqual(try Data(contentsOf: file), Data([1]))
        try archive.delete(entry, epoch: epoch)
        XCTAssertFalse(FileManager.default.fileExists(atPath: path.path))
    }
}
