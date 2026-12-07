// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import MeshtasticProtobufs

struct RadioMessage: Identifiable, Codable {
    let id: String
    let packetID: UInt32
    let from: UInt32
    let to: UInt32
    let channel: UInt32
    let text: String
    let date: Date
    let outgoing: Bool
    var status: String
    var unread: Bool
    var batch: String? = nil
    var protection: String? = nil
    var thread: String { to == UInt32.max ? "c:\(channel)" : "n:\(outgoing ? to : from)" }
}
struct RadioNode: Identifiable, Codable {
    let id: UInt32
    let name: String
}
struct RadioThread: Identifiable {
    let id: String
    let name: String
    let last: RadioMessage
    let unread: Bool
}
enum RadioCodec {
    static let textLimit = 200
    static func text(_ value: String, to: UInt32, channel: UInt32, id: UInt32, hopLimit: UInt32 = 3) throws -> Foundation.Data {
        guard !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              value.utf8.count <= textLimit, channel < 8, id != 0, hopLimit <= 7 else { throw RadioError.invalidMessage }
        var data = DataMessage(); data.portnum = .textMessageApp; data.payload = Foundation.Data(value.utf8)
        var packet = MeshPacket(); packet.to = to; packet.channel = channel; packet.id = id
        packet.decoded = data; packet.wantAck = to != UInt32.max; packet.pkiEncrypted = to != UInt32.max; packet.priority = .reliable; packet.hopLimit = hopLimit
        var frame = ToRadio(); frame.packet = packet
        return try frame.serializedData()
    }
    static func config(_ id: UInt32) throws -> Foundation.Data {
        var frame = ToRadio(); frame.wantConfigID = id; return try frame.serializedData()
    }
}
enum RadioError: Error { case invalidMessage }
