// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import org.meshtastic.proto.Channel
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Random
import java.util.UUID

/** What a connected Meshtastic radio told Roma, plus the conversation history for that radio. */
data class RadioState(
    val nodes: List<RadioNode> = emptyList(),
    val channels: Map<Int, String> = emptyMap(),
    val messages: List<RadioMessage> = emptyList(),
    val myNode: Int = 0,
    val hopLimit: Int = 3,
    val radioSettings: String = "",
    val radioName: String = "Meshtastic",
)

/**
 * Meshtastic client rules shared unchanged by Android and desktop (scripts/prepare.py copies this file):
 * handshake completion, node and channel discovery, incoming text, ACK and queue statuses, sending limits.
 * Pure functions over [RadioState]; each platform owns the link (Bluetooth GATT, USB, TCP), timers and storage.
 */
object RadioProtocol {
    const val PENDING_LIMIT = 8
    const val SENDING = "Enviando ao rádio"
    const val SENT = "Enviado ao rádio — sem confirmação de leitura"
    const val UNKNOWN = "Resultado desconhecido — reenvie manualmente se necessário"
    const val UNSAVED = "Não salvo — não enviado"
    private const val MAX_NODES = 1000
    private const val MAX_PAYLOAD = 233
    private const val DUPLICATE_WINDOW = 500

    /**
     * The state after one frame. [configured]: the handshake for [configID] just completed. [rebooted]: the radio
     * restarted, so the link must be dropped. [historyChanged]: messages (or the radio's name) changed and are saved.
     */
    data class Applied(val state: RadioState, val configured: Boolean, val rebooted: Boolean, val historyChanged: Boolean)

    sealed interface Send {
        /** Write [bytes] to the radio; [state] already holds the message as [SENDING] and should be saved first. */
        data class Ready(val state: RadioState, val bytes: ByteArray, val packetID: Int) : Send
        data class Rejected(val error: String) : Send
    }

    fun apply(state: RadioState, frame: FromRadio, configID: Int, now: Long = System.currentTimeMillis()): Applied {
        var s = state
        var configured = false
        var historyChanged = false
        frame.my_info?.let { info -> s = s.copy(myNode = info.my_node_num, nodes = s.nodes.filter { it.number != info.my_node_num }) }
        frame.node_info?.let { info ->
            val name = info.user?.long_name?.ifEmpty { info.user?.short_name ?: "" }.orEmpty()
            if (info.num == s.myNode && s.myNode != 0 && name.isNotEmpty()) { s = s.copy(radioName = name.take(80)); historyChanged = true }
            else s = recordNode(s, info.num, name)
        }
        frame.channel?.let { c ->
            if (c.index in 0..7 && c.role != Channel.Role.DISABLED) {
                s = s.copy(channels = s.channels + (c.index to (c.settings?.name?.take(40)?.ifEmpty { "Canal ${c.index}" } ?: "Canal ${c.index}")))
            }
        }
        if (frame.config_complete_id == configID && s.myNode != 0) { configured = true; historyChanged = true }
        if (frame.rebooted == true) return Applied(s, configured, rebooted = true, historyChanged = historyChanged)
        frame.config?.lora?.let { lora ->
            val hops = lora.hop_limit.coerceIn(0, 7)
            s = s.copy(hopLimit = hops, radioSettings = "Região: ${lora.region} · Saltos: $hops")
        }
        frame.queueStatus?.let { queue ->
            if (queue.res != 0) {
                s = s.copy(messages = s.messages.map {
                    if (it.outgoing && it.from == s.myNode && it.packetID == queue.mesh_packet_id) it.copy(status = "Rádio recusou a mensagem (fila ocupada)") else it
                })
                historyChanged = true
            }
        }
        frame.packet?.let packet@{ packet ->
            val data = packet.decoded ?: return@packet
            if (data.portnum == PortNum.NODEINFO_APP && data.payload.size <= MAX_PAYLOAD) {
                val user = try { User.ADAPTER.decode(data.payload) } catch (_: Exception) { return@packet }
                s = recordNode(s, packet.from, user.long_name.ifEmpty { user.short_name })
            } else if (data.portnum == PortNum.ROUTING_APP && data.request_id != 0) {
                val reason = (try { Routing.ADAPTER.decode(data.payload) } catch (_: Exception) { return@packet }).error_reason ?: return@packet
                s = s.copy(messages = s.messages.map {
                    if (it.outgoing && it.from == s.myNode && it.packetID == data.request_id && (packet.from == s.myNode || packet.from == it.to))
                        it.copy(status = if (reason == Routing.Error.NONE) "ACK Meshtastic recebido — não é leitura" else "Falha na rede: $reason")
                    else it
                })
                historyChanged = true
            } else if (data.portnum == PortNum.TEXT_MESSAGE_APP && data.payload.size <= MAX_PAYLOAD && packet.from != s.myNode &&
                (packet.to == -1 || packet.to == s.myNode)) {
                val text = try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data.payload.toByteArray())).toString() }
                    catch (_: CharacterCodingException) { return@packet }
                if (text.isNotEmpty() && s.messages.takeLast(DUPLICATE_WINDOW).none { it.from == packet.from && it.packetID == packet.id && it.text == text }) {
                    if (s.nodes.none { it.number == packet.from }) s = recordNode(s, packet.from, "")
                    s = s.copy(messages = s.messages + RadioMessage(UUID.randomUUID().toString(), packet.id, packet.from, packet.to, packet.channel,
                        text, now, false, if (packet.pki_encrypted) "Rádio indica PKI Meshtastic" else "Recebido sem PKI; proteção depende do canal", true))
                    historyChanged = true
                }
            }
        }
        return Applied(s, configured, rebooted = false, historyChanged = historyChanged)
    }

    /** Validates and builds an outgoing text; [maxBytes] is the link's frame limit (Bluetooth MTU − 3 on Android). */
    fun send(state: RadioState, text: String, thread: String, channel: Int, ready: Boolean, pending: Int, random: Random,
             maxBytes: Int = Int.MAX_VALUE, now: Long = System.currentTimeMillis()): Send {
        if (pending >= PENDING_LIMIT) return Send.Rejected("Aguarde o envio das mensagens pendentes.")
        if (channel !in state.channels) return Send.Rejected("Escolha um canal configurado no rádio.")
        if (!ready) return Send.Rejected("Conecte um rádio e aguarde a configuração.")
        val to = if (thread.startsWith("c:")) -1 else thread.substringAfter(':').toIntOrNull()
        if (to == null || to == 0 || to == state.myNode) return Send.Rejected("Destino inválido.")
        var id: Int
        do { id = random.nextInt() } while (id == 0 || state.messages.any { it.outgoing && it.from == state.myNode && it.packetID == id })
        val bytes = try { RadioCodec.text(text, to, channel, id, state.hopLimit) }
            catch (_: IllegalArgumentException) { return Send.Rejected("Use texto de até 200 bytes UTF‑8 e um canal configurado.") }
        if (bytes.size > maxBytes) return Send.Rejected("O limite Bluetooth é insuficiente para esta mensagem.")
        val message = RadioMessage(UUID.randomUUID().toString(), id, state.myNode, to, channel, text, now, true, SENDING, false)
        return Send.Ready(state.copy(messages = state.messages + message), bytes, id)
    }

    fun status(state: RadioState, packetID: Int, status: String) =
        state.copy(messages = state.messages.map { if (it.outgoing && it.packetID == packetID) it.copy(status = status) else it })

    /** The link dropped: anything still being sent has an unknown outcome. */
    fun interrupted(state: RadioState) =
        state.copy(messages = state.messages.map { if (it.status == SENDING) it.copy(status = UNKNOWN) else it })

    /** Null when nothing in [thread] was unread, so callers skip a save. */
    fun markRead(state: RadioState, thread: String): RadioState? =
        if (state.messages.none { it.thread == thread && it.unread }) null
        else state.copy(messages = state.messages.map { if (it.thread == thread) it.copy(unread = false) else it })

    /** A message saved while it was being sent cannot have been confirmed. */
    fun restored(message: RadioMessage) = if (message.status == SENDING) message.copy(status = "Resultado desconhecido") else message

    fun threads(state: RadioState): List<RadioThread> = state.messages.groupBy { it.thread }.map { (id, values) ->
        RadioThread(id, title(state, id), values.last(), values.any { it.unread })
    }.sortedByDescending { it.last.time }

    fun title(state: RadioState, thread: String): String {
        val number = thread.substringAfter(':').toIntOrNull() ?: 0
        return if (thread.startsWith("c:")) state.channels[number] ?: "Canal $number"
        else state.nodes.firstOrNull { it.number == number }?.name ?: "!%08x".format(number)
    }

    private fun recordNode(state: RadioState, number: Int, name: String): RadioState {
        if (number == 0 || number == state.myNode) return state
        val label = name.take(80).ifEmpty { "!%08x".format(number) }
        return when {
            state.nodes.any { it.number == number } -> state.copy(nodes = state.nodes.map { if (it.number == number) RadioNode(number, label) else it })
            state.nodes.size < MAX_NODES -> state.copy(nodes = state.nodes + RadioNode(number, label))
            else -> state
        }
    }
}
