// SPDX-License-Identifier: GPL-3.0-or-later
package com.bitchat.android.ui.debug

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Desktop port of the part of Bitchat Android's DebugSettingsManager that the mesh engine calls: the packet
 * relay switch (on, as upstream) and the incoming-packet log. The Android debug sheet, its saved settings and
 * the Wi-Fi Aware and Bluetooth counters stay on Android; desktop logs through android.util.Log.
 */
class DebugSettingsManager private constructor() {
    private val _packetRelayEnabled = MutableStateFlow(true)
    val packetRelayEnabled: StateFlow<Boolean> = _packetRelayEnabled.asStateFlow()

    private val _verboseLoggingEnabled = MutableStateFlow(false)
    val verboseLoggingEnabled: StateFlow<Boolean> = _verboseLoggingEnabled.asStateFlow()

    @Volatile private var nicknameResolver: ((String) -> String?)? = null

    fun setPacketRelayEnabled(enabled: Boolean) { _packetRelayEnabled.value = enabled }
    fun setVerboseLoggingEnabled(enabled: Boolean) { _verboseLoggingEnabled.value = enabled }
    fun setNicknameResolver(resolver: (String) -> String?) { nicknameResolver = resolver }

    fun logIncomingPacket(senderPeerID: String, senderNickname: String?, messageType: String, viaDeviceId: String?) {
        if (!_verboseLoggingEnabled.value) return
        val who = if (!senderNickname.isNullOrBlank()) "$senderNickname ($senderPeerID)" else senderPeerID
        val route = if (!viaDeviceId.isNullOrBlank()) " via $viaDeviceId" else " (direct)"
        Log.d(TAG, "📦 Received $messageType from $who$route")
    }

    companion object {
        private const val TAG = "DebugSettingsManager"
        @Volatile private var INSTANCE: DebugSettingsManager? = null

        fun getInstance(): DebugSettingsManager =
            INSTANCE ?: synchronized(this) { INSTANCE ?: DebugSettingsManager().also { INSTANCE = it } }
    }
}
