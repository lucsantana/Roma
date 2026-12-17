// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFramerTest {
    @Test fun framesRoundTripAcrossSplitReadsAndConsoleNoise() {
        val a = byteArrayOf(1, 2, 3)
        val b = ByteArray(300) { it.toByte() }
        val stream = "INFO boot\r\n".toByteArray() + StreamFramer.frame(a) + byteArrayOf(0x94.toByte(), 0x00) + StreamFramer.frame(b)
        val framer = StreamFramer()
        val out = stream.toList().chunked(7).flatMap { framer.push(it.toByteArray()) }
        assertEquals(2, out.size)
        assertArrayEquals(a, out[0])
        assertArrayEquals(b, out[1])
    }

    @Test fun headerAndWakeFollowTheStreamApi() {
        assertArrayEquals(byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0x01, 0x2C), StreamFramer.frame(ByteArray(300)).copyOf(4))
        assertEquals(32, StreamFramer.WAKE.size)
        assertTrue(StreamFramer.WAKE.all { it == 0xC3.toByte() })
        assertThrows(IllegalArgumentException::class.java) { StreamFramer.frame(ByteArray(513)) }
    }

    @Test fun oversizeLengthResyncsOnTheNextHeader() {
        val bogus = byteArrayOf(0x94.toByte(), 0xC3.toByte(), 0x7F, 0x7F)
        val out = StreamFramer().push(bogus + StreamFramer.frame(byteArrayOf(9)))
        assertEquals(1, out.size)
        assertArrayEquals(byteArrayOf(9), out[0])
    }

    @Test fun countLimitsWhatIsRead() {
        val framed = StreamFramer.frame(byteArrayOf(5, 6))
        val buffer = framed + ByteArray(10) { 0x94.toByte() }
        val out = StreamFramer().push(buffer, framed.size)
        assertEquals(1, out.size)
    }
}
