// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import java.io.ByteArrayOutputStream

/**
 * Meshtastic stream API used over USB serial and TCP: 0x94 0xC3, a 16-bit big-endian length, then one protobuf.
 * Bytes outside frames are the radio's debug console and are discarded. Same rules as the Mac's MeshtasticStreamFramer.
 * https://meshtastic.org/docs/development/device/client-api/#streaming-version
 */
class StreamFramer {
    private var buffer = ByteArray(0)

    fun push(bytes: ByteArray, count: Int = bytes.size): List<ByteArray> {
        buffer += bytes.copyOf(count)
        val frames = mutableListOf<ByteArray>()
        var at = 0
        while (true) {
            while (at < buffer.size && buffer[at] != START1) at++
            if (buffer.size - at < 2) break
            if (buffer[at + 1] != START2) { at++; continue }
            if (buffer.size - at < 4) break
            val length = ((buffer[at + 2].toInt() and 0xff) shl 8) or (buffer[at + 3].toInt() and 0xff)
            if (length > MAX_PAYLOAD) { at++; continue }
            if (buffer.size - at < 4 + length) break
            frames += buffer.copyOfRange(at + 4, at + 4 + length)
            at += 4 + length
        }
        buffer = buffer.copyOfRange(at, buffer.size)
        if (buffer.size > 4 * MAX_PAYLOAD) buffer = ByteArray(0)
        return frames
    }

    companion object {
        const val START1 = 0x94.toByte()
        const val START2 = 0xC3.toByte()
        const val MAX_PAYLOAD = 512
        /** Sent once before the first frame so a sleeping radio switches its serial port to the protobuf API. */
        val WAKE = ByteArray(32) { START2 }

        fun frame(payload: ByteArray): ByteArray {
            require(payload.size <= MAX_PAYLOAD) { "Pacote grande demais para o rádio." }
            return ByteArrayOutputStream(payload.size + 4).apply {
                write(START1.toInt()); write(START2.toInt()); write(payload.size shr 8); write(payload.size and 0xff); write(payload)
            }.toByteArray()
        }
    }
}
