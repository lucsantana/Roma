// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import MeshtasticProtobufs
import Testing
@testable import bitchat

@MainActor
struct RadioCodecTests {
    @Test func limitsAndPartNumberingPreserveGraphemes() throws {
        for limit in [95, 170, 200, 43] {
            let full = String(repeating: "a", count: limit)
            #expect(MessageParts.split(full, limit: limit, multiple: true) == [full])
            #expect(MessageParts.split(full + "á", limit: limit, multiple: false) == nil)
            #expect(!MessageParts.fitsEdit(full + "á", replacing: full, limit: limit, multiple: false))
            #expect(MessageParts.fitsEdit(full + "b", replacing: full + "á", limit: limit, multiple: false))
            for total in 2...5 {
                let prefix = String(repeating: "a", count: limit - 5)
                let text = prefix + String(repeating: "👩🏽‍💻", count: 1) + String(repeating: "b", count: (total - 1) * (limit - 4) - 19)
                let packets = try #require(MessageParts.split(text, limit: limit, multiple: true))
                #expect(packets.count == total)
                #expect(packets.allSatisfy { $0.utf8.count <= limit })
                #expect(packets.enumerated().allSatisfy { $0.element.hasPrefix("\($0.offset + 1)/\(total) ") })
                #expect(packets.map { String($0.dropFirst(4)) }.joined() == text)
                #expect(packets[1].dropFirst(4).first == "👩🏽‍💻")
            }
            #expect(MessageParts.split(String(repeating: "a", count: (limit - 4) * 5 + 1), limit: limit, multiple: true) == nil)
        }
    }

    @Test func officialChannelLinkPlansAddAndReplaceWithoutChangingLocalPower() throws {
        var channel = Channel(); channel.index = 0; channel.role = .primary
        channel.settings.name = "Fixture"; channel.settings.psk = Foundation.Data(repeating: 42, count: 16)
        var lora = Config.LoRaConfig(); lora.modemPreset = .longFast; lora.usePreset = true
        lora.hopLimit = 4; lora.txPower = 12
        let url = try RadioChannelLink.encode(channels: [channel], lora: lora)
        let input = try RadioChannelLink.decode(url)
        #expect(input.settings.first?.psk == channel.settings.psk)
        #expect(input.loraConfig.txPower == 0)
        let adding = try RadioChannelLink.edit(input, replacing: false, installed: [:], lora: lora)
        #expect(adding.channels.first?.index == 1 && adding.channels.first?.role == .secondary)
        #expect(throws: RadioEditError.self) { try RadioChannelLink.edit(input, replacing: false, installed: [0: channel], lora: lora) }
        var local = lora; local.hopLimit = 2; local.txPower = 8
        let replacement = try RadioChannelLink.edit(input, replacing: true, installed: [1: adding.channels[0]], lora: local)
        #expect(replacement.channels.map(\.role) == [.primary, .disabled])
        #expect(replacement.lora?.txPower == 8 && replacement.lora?.hopLimit == 4)
        #expect(replacement.commands.first?.beginEditSettings == true && replacement.commands.last?.commitEditSettings == true)
        #expect(throws: RadioEditError.self) { try RadioChannelLink.decode("https://example.test/e/#abc") }
    }

    @Test func handshakeUsesOfficialField() throws {
        #expect(try RadioCodec.config(1) == Foundation.Data([0x18, 0x01]))
    }
    @Test func textRoundTripsWithoutChangingAddressOrUtf8() throws {
        let bytes = try RadioCodec.text("Olá 👋", to: 0x12345678, channel: 2, id: 123)
        let packet = try ToRadio(serializedBytes: bytes).packet
        #expect(packet.to == 0x12345678 && packet.channel == 2 && packet.id == 123)
        #expect(packet.wantAck && packet.pkiEncrypted)
        #expect(packet.decoded.portnum == .textMessageApp)
        #expect(String(data: packet.decoded.payload, encoding: .utf8) == "Olá 👋")
        let broadcast = try ToRadio(serializedBytes: RadioCodec.text("canal", to: .max, channel: 0, id: 1))
        #expect(!broadcast.packet.wantAck && !broadcast.packet.pkiEncrypted)
    }
    @Test func highBitIdentifiersKeepAllBits() throws {
        let packet = try ToRadio(serializedBytes: RadioCodec.text("bits", to: 0x80000000, channel: 0, id: .max)).packet
        #expect(packet.to == 0x80000000 && packet.id == UInt32.max)
    }
    @Test func rejectsOversizeOrInvalidEnvelope() throws {
        for value in ["", " ", String(repeating: "á", count: 101)] {
            #expect(throws: RadioError.self) { try RadioCodec.text(value, to: 10, channel: 0, id: 1) }
        }
        #expect(throws: RadioError.self) { try RadioCodec.text("ok", to: 10, channel: 8, id: 1) }
        #expect(throws: RadioError.self) { try RadioCodec.text("ok", to: 10, channel: 0, id: 0) }
        _ = try RadioCodec.text(String(repeating: "a", count: 200), to: 10, channel: 0, id: 1)
    }
    @Test func unknownFieldsAndMalformedFrames() throws {
        _ = try FromRadio(serializedBytes: [UInt8](arrayLiteral: 0x08, 0x01, 0xA0, 0x06, 0x01))
        #expect(throws: (any Error).self) { try FromRadio(serializedBytes: [UInt8](arrayLiteral: 0x12, 0x7F)) }
    }
}

@MainActor
struct RadioArchiveTests {
    @Test func historyRetainsMoreThanFiveHundredMessages() throws {
        let name = "RomaRadioRetentionTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defer { defaults.removePersistentDomain(forName: name) }
        let messages = (1...501).map { id in
            RadioMessage(id: "synthetic-\(id)", packetID: UInt32(id), from: 2, to: 1,
                channel: 0, text: "Synthetic message \(id)", date: Date(timeIntervalSince1970: Double(id)),
                outgoing: false, status: "Received", unread: true)
        }
        try RadioArchive.store(messages, key: "roma.mesh.messages.synthetic", defaults: defaults)
        let loaded = try RadioArchive.load(key: "roma.mesh.messages.synthetic", defaults: defaults)
        #expect(loaded.count == 501)
        #expect(loaded.first?.text == "Synthetic message 1")
        #expect(loaded.last?.text == "Synthetic message 501")
    }
    @Test func corruptHistoryThrowsWithoutReplacingTheArchive() throws {
        let name = "RomaRadioCorruptTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defer { defaults.removePersistentDomain(forName: name) }
        let raw = Foundation.Data("invalid synthetic JSON".utf8)
        defaults.set(raw, forKey: "roma.mesh.messages.synthetic")
        #expect(throws: (any Error).self) { try RadioArchive.load(key: "roma.mesh.messages.synthetic", defaults: defaults) }
        #expect(defaults.data(forKey: "roma.mesh.messages.synthetic") == raw)
    }
    @Test func panicErasesEveryRadioArchiveButKeepsUnrelatedPreferences() throws {
        let name = "RomaRadioArchiveTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defer { defaults.removePersistentDomain(forName: name) }
        defaults.set(Foundation.Data([1, 2]), forKey: "roma.mesh.messages.synthetic")
        defaults.set("synthetic", forKey: "roma.mesh.lastArchive")
        defaults.set(true, forKey: "romaDarkAppearance")
        try RadioArchive.erase(defaults: defaults)
        #expect(defaults.data(forKey: "roma.mesh.messages.synthetic") == nil)
        #expect(defaults.string(forKey: "roma.mesh.lastArchive") == nil)
        #expect(defaults.bool(forKey: "romaDarkAppearance"))
    }
}

private final class RadioFailingDefaults: UserDefaults, @unchecked Sendable {
    override func synchronize() -> Bool { false }
}
@MainActor
struct RadioArchiveFailureTests {
    @Test func failedStorageFlushIsSurfaced() throws {
        let name = "RomaRadioFailureTests.\(UUID().uuidString)"
        let defaults = RadioFailingDefaults(suiteName: name)!
        defer { defaults.removePersistentDomain(forName: name) }
        defaults.set("synthetic", forKey: "roma.mesh.lastArchive")
        #expect(throws: CocoaError.self) { try RadioArchive.erase(defaults: defaults) }
        #expect(throws: CocoaError.self) { try RadioArchive.store([], key: "roma.mesh.messages.synthetic", defaults: defaults) }
    }
}
