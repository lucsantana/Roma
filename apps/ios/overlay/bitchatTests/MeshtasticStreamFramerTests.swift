// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import Testing
@testable import bitchat

struct MeshtasticStreamFramerTests {
    @Test func framesUseTheOfficialHeader() throws {
        #expect(try MeshtasticStreamFramer.frame(Foundation.Data([0x18, 0x01])) == Foundation.Data([0x94, 0xC3, 0x00, 0x02, 0x18, 0x01]))
        #expect(MeshtasticStreamFramer.wake == Foundation.Data(repeating: 0xC3, count: 32))
    }
    @Test func oversizedPayloadIsRejected() {
        #expect(throws: (any Error).self) { try MeshtasticStreamFramer.frame(Foundation.Data(count: 513)) }
    }
    @Test func debugTextIsSkippedAndSplitFramesAreJoined() throws {
        var framer = MeshtasticStreamFramer()
        let first = try MeshtasticStreamFramer.frame(Foundation.Data([1, 2, 3]))
        let second = try MeshtasticStreamFramer.frame(Foundation.Data([0x94, 0xC3]))
        var stream = Foundation.Data("INFO | boot\r\n".utf8)
        stream.append(first); stream.append(Foundation.Data([0x94, 0x00])); stream.append(second)
        #expect(framer.push(stream.prefix(15)) == [])
        #expect(framer.push(stream.dropFirst(15)) == [Foundation.Data([1, 2, 3]), Foundation.Data([0x94, 0xC3])])
    }
    @Test func impossibleLengthDoesNotStallTheStream() throws {
        var framer = MeshtasticStreamFramer()
        var stream = Foundation.Data([0x94, 0xC3, 0xFF, 0xFF])
        stream.append(try MeshtasticStreamFramer.frame(Foundation.Data([7])))
        #expect(framer.push(stream) == [Foundation.Data([7])])
    }
}
