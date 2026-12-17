// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import org.roma.desktop.platform.NativeLibraries

/** Same JNI surface as Android (the shared AudioJni.cpp is compiled unchanged); only loading differs. */
object AudioNative {
    init { NativeLibraries.load("roma_audio") }
    external fun create(sstv: Boolean): Long
    external fun destroy(handle: Long)
    external fun feed(handle: Long, samples: ShortArray, count: Int): Int
    external fun text(handle: Long): ByteArray
    external fun image(handle: Long): IntArray
    external fun lines(handle: Long): Int
    external fun encode(text: ByteArray?, image: IntArray?, leading: Int): ShortArray?
}
