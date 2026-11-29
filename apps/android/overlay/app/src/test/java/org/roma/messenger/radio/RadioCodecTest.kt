// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import org.junit.Assert.*
import org.junit.Test
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.ToRadio

class RadioCodecTest {
    @Test fun configUsesOfficialHandshakeField() {
        assertArrayEquals(byteArrayOf(0x18, 0x01), RadioCodec.config(1))
    }
    @Test fun textPreservesUtf8DestinationChannelAndAckIntent() {
        val bytes = RadioCodec.text("Olá 👋", 0x12345678, 2, 123)
        val packet = ToRadio.ADAPTER.decode(bytes).packet!!
        assertEquals(0x12345678, packet.to)
        assertEquals(2, packet.channel)
        assertEquals(123, packet.id)
        assertTrue(packet.want_ack)
        assertTrue(packet.pki_encrypted)
        assertEquals(PortNum.TEXT_MESSAGE_APP, packet.decoded!!.portnum)
        assertEquals("Olá 👋", packet.decoded!!.payload.utf8())
        val broadcast = ToRadio.ADAPTER.decode(RadioCodec.text("canal", -1, 0, 1)).packet!!
        assertFalse(broadcast.want_ack)
        assertFalse(broadcast.pki_encrypted)
    }
    @Test fun unsignedNodeAndPacketIdentifiersKeepAllBits() {
        val packet = ToRadio.ADAPTER.decode(RadioCodec.text("bits", Int.MIN_VALUE, 0, -1)).packet!!
        assertEquals(Int.MIN_VALUE, packet.to)
        assertEquals(-1, packet.id)
    }
    @Test fun oversizeCountsBytesAndRejectsInvalidEnvelope() {
        for (value in listOf("", " ", "á".repeat(101))) {
            assertThrows(IllegalArgumentException::class.java) { RadioCodec.text(value, 10, 0, 1) }
        }
        assertThrows(IllegalArgumentException::class.java) { RadioCodec.text("ok", 10, 8, 1) }
        assertThrows(IllegalArgumentException::class.java) { RadioCodec.text("ok", 10, 0, 0) }
        assertNotNull(ToRadio.ADAPTER.decode(RadioCodec.text("a".repeat(200), 10, 0, 1)))
    }
    @Test fun unknownFieldsSurviveAndMalformedFramesFail() {
        assertNotNull(FromRadio.ADAPTER.decode(byteArrayOf(0x08, 0x01, 0xA0.toByte(), 0x06, 0x01)))
        assertThrows(Exception::class.java) { FromRadio.ADAPTER.decode(byteArrayOf(0x12, 0x7F)) }
    }
}
