// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop

import org.roma.desktop.generated.englishStrings
import org.roma.desktop.generated.portugueseStrings
import java.util.Locale

/** Desktop-only wording. Everything shared with the phones comes from the Android strings (generated). */
private val desktopPortuguese = mapOf(
    "desktop_coming_title" to "Em construção no computador",
    "desktop_chats_soon" to "Conversas com pessoas próximas e pela internet chegam nas próximas fases.",
    "desktop_channels_soon" to "#mesh e canais de localização chegam junto com as conversas.",
    "desktop_radio_soon" to "Rádios Meshtastic por USB e Wi-Fi chegam na fase 2.",
    "desktop_audio_soon" to "SSTV e texto por áudio chegam na fase 1.",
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
    "desktop_coming_title" to "Being built for desktop",
    "desktop_chats_soon" to "Chats with nearby people and over the internet arrive in the next phases.",
    "desktop_channels_soon" to "#mesh and location channels arrive together with chats.",
    "desktop_radio_soon" to "Meshtastic radios over USB and Wi-Fi arrive in phase 2.",
    "desktop_audio_soon" to "SSTV and text over audio arrive in phase 1.",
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
