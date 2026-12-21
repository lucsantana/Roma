// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.roma.desktop.audio.AudioModel
import org.roma.desktop.internet.DesktopSealer
import org.roma.desktop.nostr.InternetChat
import org.roma.desktop.platform.LocalAppWindow
import org.roma.desktop.platform.RomaPaths
import org.roma.desktop.radio.RadioSession
import java.awt.Dimension
import java.io.File
import javax.imageio.ImageIO

private val appIcon by lazy {
    RomaSection::class.java.getResourceAsStream("/roma.png")?.use { BitmapPainter(ImageIO.read(it).toComposeImageBitmap()) }
}

fun main() = application {
    var section by remember { mutableStateOf(RomaSection.CHATS) }
    var settingsPage by remember { mutableStateOf(SettingsPage.RADIO) }
    val audio = remember { AudioModel() }
    val radio = remember { RadioSession() }
    // Conversas and Canais over the internet; nothing connects until a channel is opened.
    val internet = remember { InternetChat.create(File(RomaPaths.data, "nostr/state"), DesktopSealer("nostr")) }
    Window(
        onCloseRequest = { radio.disconnect(); radio.flushHistory(); audio.stop(); internet.close(); exitApplication() },
        title = "ROMA",
        icon = appIcon,
        state = rememberWindowState(size = DpSize(1100.dp, 720.dp)),
        onPreviewKeyEvent = { event ->
            val digit = event.key.keyCode.toInt() - java.awt.event.KeyEvent.VK_0
            val target = if (event.type == KeyEventType.KeyDown && event.isCtrlPressed) RomaSection.forShortcut(digit) else null
            if (target != null) section = target
            target != null
        },
    ) {
        window.minimumSize = Dimension(900, 600)
        CompositionLocalProvider(LocalAppWindow provides window) {
            RomaTheme { RomaRoot(section, { section = it }, settingsPage, { settingsPage = it }, audio, radio, internet.chat) }
        }
    }
}
