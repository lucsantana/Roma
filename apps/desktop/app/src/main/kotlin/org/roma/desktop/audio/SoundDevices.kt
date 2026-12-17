// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Line
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine

/**
 * Speakers, microphones and USB audio interfaces through Java Sound (WASAPI/DirectSound on Windows,
 * ALSA on Linux). The modem always works at 16 kHz mono; devices that refuse it get 48 or 44.1 kHz and
 * Roma converts the rate itself.
 */
object SoundDevices {
    const val RATE = 16000
    private val rates = listOf(RATE, 48000, 44100)

    private fun mixers(type: Class<out Line>): List<Mixer.Info> = AudioSystem.getMixerInfo().filter { info ->
        runCatching { AudioSystem.getMixer(info).isLineSupported(Line.Info(type)) }.getOrDefault(false) &&
            !info.name.startsWith("Port ")
    }

    /** Device names for the picker; null (not listed) means the system default. */
    fun inputs(): List<String> = mixers(TargetDataLine::class.java).map { it.name }.distinct()
    fun outputs(): List<String> = mixers(SourceDataLine::class.java).map { it.name }.distinct()

    private fun <T : DataLine> open(type: Class<T>, device: String?, configure: (T, AudioFormat) -> Unit): Pair<T, AudioFormat> {
        val mixer = device?.let { name -> AudioSystem.getMixerInfo().firstOrNull { it.name == name } }?.let(AudioSystem::getMixer)
        var failure: Exception? = null
        for (rate in rates) for (channels in listOf(1, 2)) {
            val format = AudioFormat(rate.toFloat(), 16, channels, true, false)
            val info = DataLine.Info(type, format)
            try {
                @Suppress("UNCHECKED_CAST")
                val line = (if (mixer != null) mixer.getLine(info) else AudioSystem.getLine(info)) as T
                configure(line, format)
                return line to format
            } catch (e: Exception) { failure = e }
        }
        throw IllegalStateException(if (device == null) "Nenhum dispositivo de áudio disponível." else "Dispositivo indisponível: $device", failure)
    }

    /** Microphone or line-in delivering 16 kHz mono samples. */
    class Capture internal constructor(private val line: TargetDataLine, format: AudioFormat) : AutoCloseable {
        private val channels = format.channels
        private val resampler = Resampler(format.sampleRate.toInt(), RATE)
        private val raw = ByteArray(line.bufferSize.coerceAtMost(8192) / (2 * channels) * (2 * channels))

        fun read(): ShortArray {
            val n = line.read(raw, 0, raw.size)
            check(n > 0) { "Falha ao capturar áudio ($n)." }
            val frames = n / (2 * channels)
            val mono = ShortArray(frames) { i ->
                var sum = 0
                for (c in 0 until channels) {
                    val at = (i * channels + c) * 2
                    sum += (raw[at].toInt() and 0xff) or (raw[at + 1].toInt() shl 8)
                }
                (sum / channels).toShort()
            }
            return resampler.process(mono)
        }

        fun stop() = runCatching { line.stop() }
        override fun close() { runCatching { line.stop() }; line.close() }
    }

    /** Speaker or line-out playing 16 kHz mono samples. */
    class Playback internal constructor(private val line: SourceDataLine, format: AudioFormat) : AutoCloseable {
        private val channels = format.channels
        private val deviceRate = format.sampleRate.toInt()
        private val resampler = Resampler(RATE, deviceRate)

        /** Blocks while the device buffer is full. */
        fun write(samples: ShortArray, offset: Int, count: Int) {
            val converted = resampler.process(samples.copyOfRange(offset, offset + count))
            val bytes = ByteArray(converted.size * 2 * channels)
            converted.forEachIndexed { i, s ->
                for (c in 0 until channels) {
                    val at = (i * channels + c) * 2
                    bytes[at] = s.toByte(); bytes[at + 1] = (s.toInt() shr 8).toByte()
                }
            }
            line.write(bytes, 0, bytes.size)
        }

        /** Samples actually played, in 16 kHz units. */
        val played: Long get() = line.longFramePosition * RATE / deviceRate

        fun stop() = runCatching { line.stop(); line.flush() }
        override fun close() { runCatching { line.stop() }; line.close() }
    }

    fun openCapture(device: String?): Capture {
        val (line, format) = open(TargetDataLine::class.java, device) { line, format ->
            line.open(format, (format.frameSize * format.frameRate / 5).toInt()); line.start()
        }
        return Capture(line, format)
    }

    fun openPlayback(device: String?): Playback {
        val (line, format) = open(SourceDataLine::class.java, device) { line, format ->
            line.open(format, (format.frameSize * format.frameRate / 2).toInt()); line.start()
        }
        return Playback(line, format)
    }
}
