// SPDX-License-Identifier: GPL-3.0-or-later
package com.bitchat.android.features.voice

/**
 * Desktop port of Bitchat Android's live push-to-talk player, with the same API. Android decodes the AAC
 * frames with MediaCodec while a burst arrives; desktop has no AAC decoder yet, so live playback is silent.
 * The finished voice note is still assembled and saved by the unchanged LiveVoiceManager.
 */
internal class PttAudioPlayer {
    @Volatile private var stopped = false

    fun enqueue(accessUnits: List<ByteArray>) { if (stopped) return }

    fun finishAfterDrain() { }

    fun stop() { stopped = true }
}
