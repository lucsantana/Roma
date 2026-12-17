// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.roma.messenger.audio.AudioEnvelope
import org.roma.messenger.audio.AudioNative
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** The shared C++ modem, loaded through JNI on this OS, decodes its own audio even after sound-card rate conversion. */
class ModemRoundTripTest {
    private fun decode(pcm: ShortArray, key: String): String? {
        val rx = AudioNative.create(false)
        try {
            var at = 0
            while (at < pcm.size) {
                val chunk = pcm.copyOfRange(at, minOf(at + 1600, pcm.size))
                if (AudioNative.feed(rx, chunk, chunk.size) > 0) return AudioEnvelope.decode(AudioNative.text(rx), key).text
                at += chunk.size
            }
            return null
        } finally { AudioNative.destroy(rx) }
    }

    private fun through(rate: Int, pcm: ShortArray): ShortArray {
        // Silence after the frame lets the streaming filters flush, as a real line does.
        val padded = pcm + ShortArray(16000)
        val up = Resampler(16000, rate).process(padded)
        return Resampler(rate, 16000).process(up)
    }

    @Test fun encryptedTextSurvivesDirectAnd48kAnd44kDevices() {
        val key = AudioEnvelope.newKey()
        val pcm = AudioNative.encode(AudioEnvelope.encode("olá, ROMA no Windows", true, key), null, 0)!!
        assertEquals("olá, ROMA no Windows", decode(pcm + ShortArray(16000), key))
        assertEquals("olá, ROMA no Windows", decode(through(48000, pcm), key))
        assertEquals("olá, ROMA no Windows", decode(through(44100, pcm), key))
    }

    @Test fun resamplerKeepsLengthAndToneAmplitude() {
        val tone = ShortArray(16000) { (10000 * sin(2 * PI * 1000 * it / 16000)).toInt().toShort() }
        val up = Resampler(16000, 48000).process(tone)
        assertTrue("got ${up.size}", abs(up.size - 48000) <= 3)
        val peak = up.copyOfRange(4800, 43200).maxOf { abs(it.toInt()) }
        assertTrue("peak $peak", peak in 9000..11000)
        val down = Resampler(48000, 16000).process(up)
        assertTrue("got ${down.size}", abs(down.size - 16000) <= 3)
    }
}
