// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

object AudioNative {
    init { System.loadLibrary("roma_audio") }
    external fun create(sstv: Boolean): Long
    external fun destroy(handle: Long)
    external fun feed(handle: Long, samples: ShortArray, count: Int): Int
    external fun text(handle: Long): ByteArray
    external fun image(handle: Long): IntArray
    external fun lines(handle: Long): Int
    external fun encode(text: ByteArray?, image: IntArray?, leading: Int): ShortArray?
}
