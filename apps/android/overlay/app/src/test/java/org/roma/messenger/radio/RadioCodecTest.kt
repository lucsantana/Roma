// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import org.junit.Assert.*
import org.junit.Test
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.roma.messenger.MessageParts
import okio.ByteString.Companion.toByteString

class RadioCodecTest {
    @Test fun limitsAndPartNumberingPreserveGraphemes() {
        for (limit in listOf(95, 170, 200, 43)) {
            val full = "a".repeat(limit)
            assertEquals(listOf(full), MessageParts.split(full, limit, true))
            assertNull(MessageParts.split(full + "á", limit, false))
            assertFalse(MessageParts.fitsEdit(full + "á", full, limit, false))
            assertTrue(MessageParts.fitsEdit(full + "b", full + "á", limit, false))
            for (total in 2..5) {
                val text = "a".repeat(limit - 5) + "👩🏽‍💻" + "b".repeat((total - 1) * (limit - 4) - 19)
                val packets = requireNotNull(MessageParts.split(text, limit, true))
                assertEquals(total, packets.size)
                assertTrue(packets.all { MessageParts.bytes(it) <= limit })
                assertTrue(packets.withIndex().all { (i, part) -> part.startsWith("${i + 1}/$total ") })
                assertEquals(text, packets.joinToString("") { it.drop(4) })
                assertTrue(packets[1].drop(4).startsWith("👩🏽‍💻"))
            }
            assertNull(MessageParts.split("a".repeat((limit - 4) * 5 + 1), limit, true))
        }
    }

    @Test fun officialChannelLinkPlansAddAndReplaceWithoutChangingLocalPower() {
        val channel = Channel.build {
            index = 0; role = Channel.Role.PRIMARY
            settings = ChannelSettings.build { name = "Fixture"; psk = ByteArray(16) { 42 }.toByteString() }
        }
        val lora = Config.LoRaConfig.build { use_preset = true; hop_limit = 4; tx_power = 12 }
        val input = RadioChannelLink.decode(RadioChannelLink.encode(listOf(channel), lora))
        assertEquals(channel.settings?.psk, input.settings.first().psk)
        assertEquals(0, input.lora_config?.tx_power)
        val adding = RadioChannelLink.edit(input, false, emptyMap(), lora)
        assertEquals(1, adding.channels.single().index)
        assertEquals(Channel.Role.SECONDARY, adding.channels.single().role)
        assertThrows(IllegalArgumentException::class.java) { RadioChannelLink.edit(input, false, mapOf(0 to channel), lora) }
        val local = lora.newBuilder().apply { hop_limit = 2; tx_power = 8 }.build()
        val replacement = RadioChannelLink.edit(input, true, mapOf(1 to adding.channels.single()), local)
        assertEquals(listOf(Channel.Role.PRIMARY, Channel.Role.DISABLED), replacement.channels.map { it.role })
        assertEquals(8, replacement.lora?.tx_power)
        assertEquals(4, replacement.lora?.hop_limit)
        assertEquals(true, replacement.commands().first().begin_edit_settings)
        assertEquals(true, replacement.commands().last().commit_edit_settings)
        assertThrows(IllegalArgumentException::class.java) { RadioChannelLink.decode("https://example.test/e/#abc") }
    }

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
