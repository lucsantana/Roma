// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import java.net.URI
import java.util.Base64
import java.util.Locale
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.User

internal data class RadioEdit(
    val owner: User? = null,
    val lora: Config.LoRaConfig? = null,
    val channels: List<Channel> = emptyList()
) {
    fun commands(): List<AdminMessage> {
        val items = buildList {
            owner?.let { value -> add(AdminMessage.build { set_owner = value }) }
            channels.forEach { value -> add(AdminMessage.build { set_channel = value }) }
            lora?.let { value -> add(AdminMessage.build { set_config = Config.build { lora = value } }) }
        }
        if (items.isEmpty()) return items
        return listOf(AdminMessage.build { begin_edit_settings = true }) + items + AdminMessage.build { commit_edit_settings = true }
    }

    fun verification(owner: User?, lora: Config.LoRaConfig?, channels: Map<Int, Channel>): String {
        val result = buildList {
            this@RadioEdit.owner?.let { target -> add("Identidade" to (target.long_name == owner?.long_name && target.short_name == owner.short_name)) }
            this@RadioEdit.lora?.let { target -> add("LoRa" to (lora != null && RadioChannelLink.parameters(target) == RadioChannelLink.parameters(lora))) }
            this@RadioEdit.channels.forEach { target ->
                val actual = channels[target.index]
                val same = if (target.role == Channel.Role.DISABLED) actual == null || actual.role == Channel.Role.DISABLED
                    else actual?.role == target.role && actual.settings == target.settings
                add("Canal ${target.index}" to same)
            }
        }
        val confirmed = result.filter { it.second }.joinToString(", ") { it.first }
        val pending = result.filterNot { it.second }.joinToString(", ") { it.first }
        return listOfNotNull(confirmed.takeIf { it.isNotEmpty() }?.let { "Confirmado: $it" },
            pending.takeIf { it.isNotEmpty() }?.let { "Confira no rádio: $it" }).joinToString("\n")
    }
}

internal object RadioChannelLink {
    fun decode(text: String): ChannelSet {
        require(text.length <= 4096) { "Link Meshtastic inválido." }
        val uri = URI(text.trim())
        val fragment = uri.fragment
        require(uri.scheme == "https" && uri.host == "meshtastic.org" && uri.userInfo == null && uri.port == -1 &&
            uri.path in listOf("/d", "/d/", "/e", "/e/") && fragment != null &&
            fragment.matches(Regex("[A-Za-z0-9_=-]+"))) { "Link Meshtastic inválido." }
        val set = ChannelSet.ADAPTER.decode(Base64.getUrlDecoder().decode(fragment))
        require(set.settings.size in 1..8 && set.settings.all(::valid) &&
            set.settings.map { it.name.lowercase(Locale.ROOT) }.toSet().size == set.settings.size) { "O link contém canais inválidos ou repetidos." }
        set.lora_config?.let(::validateLoRa)
        return set
    }

    fun encode(channels: Collection<Channel>, lora: Config.LoRaConfig): String {
        val selected = channels.sortedBy { it.index }.filter { it.role != Channel.Role.DISABLED }.mapNotNull { it.settings }
        require(selected.isNotEmpty()) { "Não há canais para compartilhar." }
        val set = ChannelSet.build {
            settings = selected
            lora_config = copyNetwork(lora, Config.LoRaConfig.build {})
        }
        return "https://meshtastic.org/e/#" + Base64.getUrlEncoder().withoutPadding().encodeToString(set.encode())
    }

    fun edit(set: ChannelSet, replacing: Boolean, installed: Map<Int, Channel>, lora: Config.LoRaConfig): RadioEdit {
        if (replacing) {
            val last = maxOf(installed.keys.maxOrNull() ?: 0, set.settings.lastIndex)
            val changes = (0..last).mapNotNull { slot ->
                val settings = set.settings.getOrNull(slot)
                val old = installed[slot]
                if (settings == null && (old == null || old.role == Channel.Role.DISABLED)) null
                else Channel.build {
                    index = slot
                    role = if (settings == null) Channel.Role.DISABLED else if (slot == 0) Channel.Role.PRIMARY else Channel.Role.SECONDARY
                    this.settings = settings
                }.takeUnless { it == old }
            }
            val imported = set.lora_config?.let { copyNetwork(it, lora) }
            return RadioEdit(lora = imported?.takeUnless { it == lora }, channels = changes)
        }
        require(set.lora_config?.let { airParameters(it) == airParameters(lora) } != false) {
            "O LoRa do link difere do rádio. Revise ou use Substituir."
        }
        val used = installed.values.filter { it.role != Channel.Role.DISABLED }.map { it.settings?.name.orEmpty().lowercase(Locale.ROOT) }.toSet()
        require(set.settings.all { it.name.isNotEmpty() && it.name.lowercase(Locale.ROOT) !in used }) {
            "O rádio já tem um canal com esse nome ou o link contém o canal padrão."
        }
        val slots = (1..7).filter { installed[it]?.role.let { role -> role == null || role == Channel.Role.DISABLED } }
        require(slots.size >= set.settings.size) { "O rádio não tem slots livres suficientes." }
        return RadioEdit(channels = slots.zip(set.settings).map { (slot, config) ->
            Channel.build { index = slot; role = Channel.Role.SECONDARY; settings = config }
        })
    }

    fun valid(settings: ChannelSettings): Boolean =
        settings.name.encodeToByteArray().size <= 11 && '\u0000' !in settings.name &&
            settings.psk.size in listOf(0, 1, 16, 32) && (settings.psk.size != 1 || (settings.psk[0].toInt() and 255) <= 10)

    fun validateLoRa(value: Config.LoRaConfig) {
        require(value.hop_limit in 0..7 && value.frequency_offset.isFinite() && value.override_frequency.isFinite()) {
            "Parâmetros LoRa inválidos ou incompatíveis."
        }
    }

    private fun copyNetwork(source: Config.LoRaConfig, current: Config.LoRaConfig): Config.LoRaConfig =
        current.newBuilder().apply {
            region = source.region; use_preset = source.use_preset; modem_preset = source.modem_preset
            bandwidth = source.bandwidth; spread_factor = source.spread_factor; coding_rate = source.coding_rate
            frequency_offset = source.frequency_offset; override_frequency = source.override_frequency
            channel_num = source.channel_num; hop_limit = source.hop_limit
        }.build()

    fun parameters(value: Config.LoRaConfig): Map<String, String> = airParameters(value) + ("Saltos" to value.hop_limit.toString())

    private fun airParameters(value: Config.LoRaConfig): Map<String, String> = buildMap {
        put("Região", value.region.name)
        put("Perfil", if (value.use_preset) value.modem_preset.name else "Personalizado")
        put("Ajuste de frequência", value.frequency_offset.toString())
        put("Frequência manual", value.override_frequency.toString())
        put("Slot de frequência", value.channel_num.toUInt().toString())
        if (!value.use_preset) {
            put("Largura de banda", value.bandwidth.toUInt().toString())
            put("Fator de espalhamento", value.spread_factor.toUInt().toString())
            put("Taxa de codificação", value.coding_rate.toUInt().toString())
        }
    }
}
