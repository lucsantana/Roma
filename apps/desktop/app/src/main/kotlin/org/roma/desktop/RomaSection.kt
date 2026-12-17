// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.ui.graphics.vector.ImageVector
import org.roma.desktop.generated.RomaIcons

/** The five sections, in the order of the phone tab bar and the Mac rail. Ctrl+N selects the Nth. */
enum class RomaSection(val titleKey: String, val icon: () -> ImageVector, val selectedIcon: () -> ImageVector) {
    CHATS("roma_tab_chats", { RomaIcons.chats }, { RomaIcons.chatsSelected }),
    CHANNELS("roma_tab_channels", { RomaIcons.channels }, { RomaIcons.channelsSelected }),
    RADIO("roma_tab_radio", { RomaIcons.radio }, { RomaIcons.radioSelected }),
    AUDIO("roma_tab_audio", { RomaIcons.audio }, { RomaIcons.audioSelected }),
    SETTINGS("roma_tab_settings", { RomaIcons.settings }, { RomaIcons.settingsSelected });

    companion object {
        /** Section for the digit pressed with Ctrl, or null for any other digit. */
        fun forShortcut(digit: Int): RomaSection? = entries.getOrNull(digit - 1)
    }
}
