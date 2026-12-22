// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import MeshtasticProtobufs
import Testing
@testable import bitchat

// Same vectors as the Kotlin SharedVectorsTest, generated from shared/vectors/roma-vectors.json.
// Swift orders protobuf fields by number and Wire by declaration, so radio texts compare fields, not bytes.
@MainActor
struct SharedVectorsTests {
    private func hex(_ data: Foundation.Data) -> String { data.map { String(format: "%02x", $0) }.joined() }
    private func bytes(_ hex: String) -> Foundation.Data {
        var data = Foundation.Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            data.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        return data
    }

    @Test func audioEnvelopesDecodeToTheSameText() throws {
        for vector in RomaVectors.audioEnvelopes {
            let received = try AudioEnvelope.decode(Foundation.Data(vector.packet.utf8), sharedKey: vector.key)
            #expect(received.text == vector.text && received.encrypted == vector.encrypted)
            #expect(received.token == (vector.encrypted ? vector.packet : nil))
        }
    }
    @Test func envelopesEncodedHereDecodeBack() throws {
        for vector in RomaVectors.audioEnvelopes {
            let wire = try AudioEnvelope.encode(vector.text, encrypted: vector.encrypted, sharedKey: vector.key)
            #expect(try AudioEnvelope.decode(wire, sharedKey: vector.key).text == vector.text)
        }
    }
    @Test func tamperedShortOrWrongKeyEnvelopesAreRejected() {
        for vector in RomaVectors.audioEnvelopesRejected {
            #expect(throws: (any Error).self) { try AudioEnvelope.decode(Foundation.Data(vector.packet.utf8), sharedKey: vector.key) }
        }
    }
    @Test func pairingAcceptsAndRejectsTheSameInputs() {
        for vector in RomaVectors.audioPairings {
            do {
                let key = try AudioPairing.key(vector.input, qr: vector.qr)
                #expect(key == vector.key)
            } catch {
                #expect(vector.key == nil && error.localizedDescription == vector.error)
            }
        }
    }
    @Test func radioConfigsMatchByteForByte() throws {
        for vector in RomaVectors.radioConfigs {
            #expect(hex(try RadioCodec.config(vector.id)) == vector.hex)
        }
    }
    @Test func radioTextsCarryTheSameFields() throws {
        for vector in RomaVectors.radioTexts {
            let packet = try ToRadio(serializedBytes: bytes(vector.hex)).packet
            #expect(packet.to == vector.to && packet.channel == vector.channel && packet.id == vector.id)
            #expect(packet.hopLimit == vector.hopLimit && packet.wantAck == vector.wantAck)
            #expect(packet.decoded.portnum == .textMessageApp)
            #expect(String(data: packet.decoded.payload, encoding: .utf8) == vector.text)
            let encoded = try RadioCodec.text(vector.text, to: vector.to, channel: vector.channel, id: vector.id, hopLimit: vector.hopLimit)
            #expect(try ToRadio(serializedBytes: encoded).packet == packet)
        }
    }
}
