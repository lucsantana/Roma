// SPDX-License-Identifier: GPL-3.0-or-later
package com.bitchat.android.nostr

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Desktop port of Bitchat Android's PoWPreferenceManager, which upstream NostrProtocol calls when it
 * builds a channel message. Same API and defaults (off, difficulty 12), kept in memory: the Android
 * version needs Context and SharedPreferences, and desktop has no setting for proof of work yet.
 */
object PoWPreferenceManager {
    private const val DEFAULT_POW_ENABLED = false
    private const val DEFAULT_POW_DIFFICULTY = 12

    private val _powEnabled = MutableStateFlow(DEFAULT_POW_ENABLED)
    val powEnabled: StateFlow<Boolean> = _powEnabled.asStateFlow()

    private val _powDifficulty = MutableStateFlow(DEFAULT_POW_DIFFICULTY)
    val powDifficulty: StateFlow<Int> = _powDifficulty.asStateFlow()

    private val _isMining = MutableStateFlow(false)
    val isMining: StateFlow<Boolean> = _isMining.asStateFlow()

    data class PoWSettings(val enabled: Boolean, val difficulty: Int)

    fun isPowEnabled(): Boolean = _powEnabled.value

    fun setPowEnabled(enabled: Boolean) { _powEnabled.value = enabled }

    fun getPowDifficulty(): Int = _powDifficulty.value

    fun setPowDifficulty(difficulty: Int) { _powDifficulty.value = difficulty.coerceIn(0, 32) }

    fun getCurrentSettings(): PoWSettings = PoWSettings(_powEnabled.value, _powDifficulty.value)

    fun resetToDefaults() {
        setPowEnabled(DEFAULT_POW_ENABLED)
        setPowDifficulty(DEFAULT_POW_DIFFICULTY)
    }

    fun isMining(): Boolean = _isMining.value

    fun startMining() { _isMining.value = true }

    fun stopMining() { _isMining.value = false }
}
