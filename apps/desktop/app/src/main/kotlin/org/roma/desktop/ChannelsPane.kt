// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.roma.desktop.generated.RomaIcons
import org.roma.desktop.radio.RadioSession

/** Canais, as on the phones: Bluetooth mesh channels (coming with the Bitchat core) and the radio's LoRa channels. */
@Composable
fun ChannelsPane(radio: RadioSession, openRadio: (String?) -> Unit) {
    val c = LocalRoma.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.widthIn(max = 720.dp)) {
            RomaLargeTitle(RomaStrings["roma_tab_channels"])
            Text(RomaStrings["roma_channels_hint"], Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = c.muted)
            RomaSectionHeader(RomaStrings["roma_channels_bluetooth"])
            RomaCard {
                RomaRow("#mesh", icon = RomaIcons.channels, subtitle = RomaStrings["desktop_channels_soon"], enabled = false)
                RomaRowDivider()
                RomaRow(RomaStrings["roma_channel_location"], icon = RomaIcons.location, subtitle = RomaStrings["roma_channel_location_subtitle"], enabled = false)
            }
            RomaSectionHeader(RomaStrings["roma_channels_lora"])
            RomaCard {
                val ids = radio.channels.keys.sorted()
                if (ids.isEmpty()) RomaRow(RomaStrings["roma_settings_radio_open"], icon = RomaIcons.lora, subtitle = RomaStrings["roma_channels_lora_empty"], chevron = true) { openRadio(null) }
                ids.forEachIndexed { index, id ->
                    RomaRow(radio.channels[id] ?: "Canal $id", icon = RomaIcons.lora, subtitle = RomaStrings["roma_channel_lora_index"].format(id), chevron = true) { openRadio("c:$id") }
                    if (index < ids.lastIndex) RomaRowDivider()
                }
            }
        }
    }
}
