// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger

import org.junit.Assert.*
import org.junit.Test
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.ToRadio
import org.roma.messenger.audio.AudioEnvelope
import org.roma.messenger.audio.AudioPairing
import org.roma.messenger.radio.RadioCodec

/** Same vectors as the Swift SharedVectorsTests, generated from shared/vectors/roma-vectors.json. */
class SharedVectorsTest {
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun audioEnvelopesDecodeToTheSameText() {
        RomaVectors.audioEnvelopes.forEach {
            val received = AudioEnvelope.decode(it.packet.toByteArray(Charsets.UTF_8), it.key)
            assertEquals(it.text, received.text)
            assertEquals(it.encrypted, received.encrypted)
            assertEquals(if (it.encrypted) it.packet else null, received.token)
        }
    }
    @Test fun envelopesEncodedHereDecodeBack() {
        RomaVectors.audioEnvelopes.forEach {
            val wire = AudioEnvelope.encode(it.text, it.encrypted, it.key)
            assertEquals(it.text, AudioEnvelope.decode(wire, it.key).text)
        }
    }
    @Test fun tamperedShortOrWrongKeyEnvelopesAreRejected() {
        RomaVectors.audioEnvelopesRejected.forEach {
            assertThrows(Exception::class.java) { AudioEnvelope.decode(it.packet.toByteArray(Charsets.UTF_8), it.key) }
        }
    }
    @Test fun pairingAcceptsAndRejectsTheSameInputs() {
        RomaVectors.audioPairings.forEach {
            if (it.key != null) assertEquals(it.key, AudioPairing.key(it.input, it.qr))
            else assertEquals(it.error, assertThrows(IllegalArgumentException::class.java) { AudioPairing.key(it.input, it.qr) }.message)
        }
    }
    @Test fun radioFramesMatchByteForByte() {
        RomaVectors.radioConfigs.forEach { assertEquals(it.hex, hex(RadioCodec.config(it.id.toInt()))) }
        RomaVectors.radioTexts.forEach {
            assertEquals(it.hex, hex(RadioCodec.text(it.text, it.to.toInt(), it.channel, it.id.toInt(), it.hopLimit)))
        }
    }
    @Test fun radioTextsCarryTheSameFields() {
        RomaVectors.radioTexts.forEach {
            val packet = ToRadio.ADAPTER.decode(bytes(it.hex)).packet!!
            assertEquals(it.to.toInt(), packet.to)
            assertEquals(it.channel, packet.channel)
            assertEquals(it.id.toInt(), packet.id)
            assertEquals(it.hopLimit, packet.hop_limit)
            assertEquals(it.wantAck, packet.want_ack)
            assertEquals(it.wantAck, it.to != 0xFFFFFFFFL)
            assertEquals(PortNum.TEXT_MESSAGE_APP, packet.decoded!!.portnum)
            assertEquals(it.text, packet.decoded!!.payload.utf8())
        }
    }
}
