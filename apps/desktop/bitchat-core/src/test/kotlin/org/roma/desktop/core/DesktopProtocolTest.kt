// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.core

import com.bitchat.android.protocol.BinaryProtocol
import com.bitchat.android.protocol.BitchatPacket
import com.bitchat.android.protocol.MessageType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The unchanged Bitchat wire format must round-trip on the desktop JVM, compressed or not. */
class DesktopProtocolTest {
    private fun packet(payload: ByteArray) = BitchatPacket(
        type = MessageType.MESSAGE.value,
        senderID = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
        recipientID = byteArrayOf(-1, -1, -1, -1, -1, -1, -1, -1),
        timestamp = 1_766_000_000_000uL,
        payload = payload,
        ttl = 7u,
    )

    private fun roundTrip(payload: ByteArray) {
        val original = packet(payload)
        val wire = BinaryProtocol.encode(original)
        assertNotNull(wire)
        val decoded = BinaryProtocol.decode(wire!!)
        assertNotNull(decoded)
        decoded!!
        assertEquals(original.type, decoded.type)
        assertEquals(original.timestamp, decoded.timestamp)
        assertEquals(original.ttl, decoded.ttl)
        assertArrayEquals(original.senderID, decoded.senderID)
        assertArrayEquals(original.recipientID, decoded.recipientID)
        assertArrayEquals(original.payload, decoded.payload)
    }

    @Test fun shortMessageRoundTrips() = roundTrip("olá, Roma".encodeToByteArray())

    @Test fun compressibleMessageRoundTrips() = roundTrip("mesh ".repeat(400).encodeToByteArray())
}
