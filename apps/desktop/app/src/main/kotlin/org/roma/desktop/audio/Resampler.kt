// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Streaming PCM16 mono rate converter for sound cards that refuse 16 kHz.
 * Linear interpolation plus a 63-tap windowed-sinc low-pass at 7 kHz, applied at the higher rate,
 * keeps the modem band (up to about 4 kHz) clean in both directions.
 */
class Resampler(private val from: Int, private val to: Int) {
    private val step = from.toDouble() / to
    private val taps: DoubleArray = lowPass(7000.0 / maxOf(from, to), 63)
    private val history = DoubleArray(taps.size)
    private var historyAt = 0
    private var position = 0.0
    private var previous = 0.0
    private var started = false

    private fun filter(sample: Double): Double {
        history[historyAt] = sample
        var sum = 0.0
        var index = historyAt
        for (tap in taps) {
            sum += tap * history[index]
            index = if (index == 0) history.size - 1 else index - 1
        }
        historyAt = (historyAt + 1) % history.size
        return sum
    }

    fun process(input: ShortArray, count: Int = input.size): ShortArray {
        if (from == to) return input.copyOf(count)
        val output = ArrayList<Short>(((count / step) + 2).toInt())
        fun emit(value: Double) {
            val filtered = if (to > from) filter(value) else value
            output.add(filtered.roundToInt().coerceIn(-32768, 32767).toShort())
        }
        for (i in 0 until count) {
            val current = if (to < from) filter(input[i].toDouble()) else input[i].toDouble()
            if (!started) { previous = current; started = true; position = 0.0 }
            // Emit every output sample whose time falls between the previous and the current input sample.
            while (position <= 1.0) {
                emit(previous + (current - previous) * position)
                position += step
            }
            position -= 1.0
            previous = current
        }
        return output.toShortArray()
    }

    private companion object {
        fun lowPass(cutoff: Double, length: Int): DoubleArray {
            val middle = (length - 1) / 2.0
            val taps = DoubleArray(length) { n ->
                val x = n - middle
                val sinc = if (x == 0.0) 2 * cutoff else sin(2 * PI * cutoff * x) / (PI * x)
                sinc * (0.54 - 0.46 * cos(2 * PI * n / (length - 1)))
            }
            val sum = taps.sum()
            return DoubleArray(length) { taps[it] / sum }
        }
    }
}
