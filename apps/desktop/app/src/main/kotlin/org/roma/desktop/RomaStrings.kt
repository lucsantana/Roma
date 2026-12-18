// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import org.roma.desktop.generated.englishStrings
import org.roma.desktop.generated.portugueseStrings
import java.util.Locale

/** Desktop-only wording. Everything shared with the phones comes from the Android strings (generated). */
private val desktopPortuguese = mapOf(
    "desktop_channels_soon" to "Chega na fase 4, com o Bluetooth do computador.",
    "desktop_about" to "Sobre",
    "desktop_version" to "Versão",
    "desktop_core" to "Protocolo Bitchat",
    "desktop_core_ready" to "Núcleo carregado",
    "desktop_privacy" to "Privacidade",
    "desktop_tor_title" to "Tor indisponível no computador",
    "desktop_tor_body" to "Nesta versão, o tráfego pela internet não passa pelo Tor e seu IP fica visível para os servidores Nostr.",
    "desktop_shortcut_hint" to "Ctrl+1 a Ctrl+5 trocam de seção.",
)

private val desktopEnglish = mapOf(
    "desktop_channels_soon" to "Arrives in phase 4, with the computer's Bluetooth.",
    "desktop_about" to "About",
    "desktop_version" to "Version",
    "desktop_core" to "Bitchat protocol",
    "desktop_core_ready" to "Core loaded",
    "desktop_privacy" to "Privacy",
    "desktop_tor_title" to "Tor is not available on desktop",
    "desktop_tor_body" to "In this version, internet traffic does not go through Tor and your IP is visible to Nostr relays.",
    "desktop_shortcut_hint" to "Ctrl+1 to Ctrl+5 switch sections.",
)

object RomaStrings {
    internal val portuguese = portugueseStrings + desktopPortuguese
    internal val english = englishStrings + desktopEnglish

    private val active: Map<String, String> =
        if (Locale.getDefault().language == "pt") portuguese else english

    operator fun get(key: String): String = active[key] ?: english[key] ?: key
}
