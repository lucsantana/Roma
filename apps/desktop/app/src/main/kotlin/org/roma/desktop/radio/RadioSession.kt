// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.roma.messenger.radio.RadioCodec
import org.roma.messenger.radio.RadioMessage
import org.roma.messenger.radio.RadioNode
import org.roma.messenger.radio.RadioThread
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.prefs.Preferences

/**
 * Desktop port of Android's MeshtasticViewModel protocol logic: the same handshake, frame handling, statuses
 * and history rules, over any RadioLink (USB serial, Bluetooth LE or TCP) instead of Android GATT.
 */
class RadioSession internal constructor(
    private val archive: RadioArchive = RadioArchive(),
    private val prefs: Preferences = Preferences.userRoot().node("org/roma/desktop/radio"),
    private val main: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    var nodes by mutableStateOf(listOf<RadioNode>()); private set
    var channels by mutableStateOf(mapOf<Int, String>()); private set
    var messages by mutableStateOf(listOf<RadioMessage>()); private set
    var state by mutableStateOf("Desconectado"); private set
    var ready by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var radioName by mutableStateOf(prefs.get("lastRadioName", "Meshtastic")); private set
    var radioSettings by mutableStateOf(""); private set
    var requestedThread by mutableStateOf<String?>(null)
    var link: RadioLink? = null; private set

    private val random = SecureRandom()
    private val io = Executors.newSingleThreadExecutor { Thread(it, "roma-radio-io").apply { isDaemon = true } }.asCoroutineDispatcher()
    private var configID = 0
    private var hopLimit = 3
    private var myNode = 0
    private var archiveHealthy = true
    private var archiveKey: String? = prefs.get("lastArchive", null)
    private var pending = 0
    private var timeout: Job? = null
    private var generation = 0

    init { if (archiveKey != null) load() }

    val threads: List<RadioThread> get() = messages.groupBy { it.thread }.map { (id, values) ->
        RadioThread(id, title(id), values.last(), values.any { it.unread })
    }.sortedByDescending { it.last.time }

    val unread: Int get() = threads.count { it.unread }

    fun title(thread: String): String {
        val number = thread.substringAfter(':').toIntOrNull() ?: 0
        return if (thread.startsWith("c:")) channels[number] ?: "Canal $number"
        else nodes.firstOrNull { it.number == number }?.name ?: "!%08x".format(number)
    }

    private fun fail(message: String) { error = message; disconnect() }

    private fun deadline(message: String, seconds: Int = 15) {
        timeout?.cancel()
        val token = generation
        timeout = main.launch { delay(seconds * 1000L); if (token == generation) fail(message) }
    }

    private fun cancelDeadline() { timeout?.cancel(); timeout = null }

    /** Opens the link off the UI thread, then asks the radio for its configuration. */
    fun connect(newLink: RadioLink) {
        disconnect()
        nodes = emptyList(); channels = emptyMap(); myNode = 0; hopLimit = 3; radioSettings = ""; error = null
        radioName = newLink.label
        archiveKey = newLink.archiveKey
        if (!load()) return
        val token = ++generation
        link = newLink; busy = true; state = "Conectando"
        deadline("A conexão/configuração do rádio expirou.", 45)
        main.launch {
            try {
                withContext(io) {
                    newLink.open(
                        onFrame = { bytes -> main.launch { if (token == generation) receive(bytes) } },
                        onClose = { main.launch { if (token == generation) fail(closedMessage(newLink)) } },
                    )
                }
                if (token != generation) { withContext(io) { newLink.close() }; return@launch }
                state = "Carregando configuração"
                do { configID = random.nextInt() } while (configID == 0)
                write(RadioCodec.config(configID), null)
            } catch (e: Exception) {
                if (token == generation) fail(e.message ?: "Não foi possível conectar ao rádio.")
            }
        }
    }

    private fun closedMessage(link: RadioLink) = when (link) {
        is SerialLink -> "Rádio USB desconectado."
        is BleRadioLink -> "Rádio Bluetooth desconectado. Conecte novamente."
        else -> "Conexão de rede com o rádio encerrada."
    }

    fun disconnect() {
        generation++
        cancelDeadline(); ready = false; busy = false; pending = 0
        messages = messages.map { if (it.status == "Enviando ao rádio") it.copy(status = "Resultado desconhecido — reenvie manualmente se necessário") else it }
        save()
        link?.let { old -> main.launch(io) { runCatching { old.close() } } }
        link = null
        state = "Desconectado"
    }

    fun markRead(thread: String) {
        if (messages.none { it.thread == thread && it.unread }) return
        messages = messages.map { if (it.thread == thread) it.copy(unread = false) else it }; save()
    }

    fun send(text: String, thread: String, channel: Int) {
        if (pending >= 8) { error = "Aguarde o envio das mensagens pendentes."; return }
        if (channel !in channels) { error = "Escolha um canal configurado no rádio."; return }
        if (!ready) { error = "Conecte um rádio e aguarde a configuração."; return }
        val to = if (thread.startsWith("c:")) -1 else thread.substringAfter(':').toIntOrNull()
        if (to == null || to == 0 || to == myNode) { error = "Destino inválido."; return }
        try {
            var id: Int; do { id = random.nextInt() } while (id == 0 || messages.any { it.outgoing && it.from == myNode && it.packetID == id })
            val bytes = RadioCodec.text(text, to, channel, id, hopLimit)
            messages = messages + RadioMessage(UUID.randomUUID().toString(), id, myNode, to, channel, text, System.currentTimeMillis(), true, "Enviando ao rádio", false)
            if (!save()) { messages = messages.map { if (it.packetID == id && it.outgoing) it.copy(status = "Não salvo — não enviado") else it }; return }
            error = null
            write(bytes, id)
        } catch (_: IllegalArgumentException) { error = "Use texto de até 200 bytes UTF‑8 e um canal configurado." }
    }

    private fun write(bytes: ByteArray, id: Int?) {
        val current = link ?: return
        val token = generation
        pending++
        main.launch {
            val failure = withContext(io) { runCatching { current.write(bytes) }.exceptionOrNull() }
            if (token != generation) return@launch
            pending--
            if (failure != null) { fail(failure.message ?: "Não foi possível escrever no rádio."); return@launch }
            if (id != null) { messages = messages.map { if (it.packetID == id && it.outgoing) it.copy(status = "Enviado ao rádio — sem confirmação de leitura") else it }; save() }
        }
    }

    private fun receive(bytes: ByteArray) {
        try { applyFrame(FromRadio.ADAPTER.decode(bytes)) } catch (_: Exception) { error = "Pacote Meshtastic inválido ignorado." }
    }

    internal fun applyFrame(frame: FromRadio) {
        frame.my_info?.let { myNode = it.my_node_num; nodes = nodes.filter { node -> node.number != myNode } }
        frame.node_info?.let { info ->
            val name = info.user?.long_name?.ifEmpty { info.user?.short_name ?: "" }.orEmpty()
            if (info.num == myNode && myNode != 0 && name.isNotEmpty()) radioName = name.take(80) else recordNode(info.num, name)
        }
        frame.channel?.let { c -> if (c.index in 0..7 && c.role != org.meshtastic.proto.Channel.Role.DISABLED) channels = channels + (c.index to (c.settings?.name?.take(40)?.ifEmpty { "Canal ${c.index}" } ?: "Canal ${c.index}")) }
        if (frame.config_complete_id == configID && myNode != 0) { ready = true; busy = false; state = "Conectado a $radioName"; cancelDeadline(); save() }
        if (frame.rebooted == true) { fail("O rádio reiniciou. Conecte novamente."); return }
        frame.config?.lora?.let { lora ->
            hopLimit = lora.hop_limit.coerceIn(0, 7)
            radioSettings = "Região: ${lora.region} · Saltos: $hopLimit"
        }
        frame.queueStatus?.let { queue ->
            if (queue.res != 0) { messages = messages.map { if (it.outgoing && it.from == myNode && it.packetID == queue.mesh_packet_id) it.copy(status = "Rádio recusou a mensagem (fila ocupada)") else it }; save() }
        }
        frame.packet?.let { packet ->
            val data = packet.decoded ?: return@let
            if (data.portnum == PortNum.NODEINFO_APP && data.payload.size <= 233) {
                val user = try { org.meshtastic.proto.User.ADAPTER.decode(data.payload) } catch (_: Exception) { return@let }
                recordNode(packet.from, user.long_name.ifEmpty { user.short_name }); return@let
            }
            if (data.portnum == PortNum.ROUTING_APP && data.request_id != 0) {
                val routing = try { Routing.ADAPTER.decode(data.payload) } catch (_: Exception) { return@let }
                val reason = routing.error_reason ?: return@let
                messages = messages.map { if (it.outgoing && it.from == myNode && it.packetID == data.request_id && (packet.from == myNode || packet.from == it.to)) it.copy(status = if (reason == Routing.Error.NONE) "ACK Meshtastic recebido — não é leitura" else "Falha na rede: $reason") else it }; save()
            } else if (data.portnum == PortNum.TEXT_MESSAGE_APP && data.payload.size <= 233 && packet.from != myNode && (packet.to == -1 || packet.to == myNode)) {
                val text = try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data.payload.toByteArray())).toString() } catch (_: java.nio.charset.CharacterCodingException) { return@let }
                if (text.isNotEmpty() && messages.takeLast(500).none { it.from == packet.from && it.packetID == packet.id && it.text == text }) {
                    if (nodes.none { it.number == packet.from }) recordNode(packet.from, "")
                    messages = messages + RadioMessage(UUID.randomUUID().toString(), packet.id, packet.from, packet.to, packet.channel, text, System.currentTimeMillis(), false, if (packet.pki_encrypted) "Rádio indica PKI Meshtastic" else "Recebido sem PKI; proteção depende do canal", true); save()
                }
            }
        }
    }

    private fun recordNode(number: Int, name: String) {
        if (number == 0 || number == myNode) return
        val label = name.take(80).ifEmpty { "!%08x".format(number) }
        if (nodes.any { it.number == number }) nodes = nodes.map { if (it.number == number) RadioNode(number, label) else it }
        else if (nodes.size < 1000) nodes = nodes + RadioNode(number, label)
    }

    private fun save(): Boolean {
        if (!archiveHealthy) return false
        val key = archiveKey ?: return true
        return try {
            archive.save(key, messages)
            prefs.put("lastArchive", key); prefs.put("lastRadioName", radioName)
            true
        } catch (e: Exception) {
            archiveHealthy = false; error = "Falha ao salvar o histórico. O rádio foi desconectado para evitar novas perdas."; disconnect(); false
        }
    }

    private fun load(): Boolean {
        val key = archiveKey ?: return true
        return try { messages = archive.load(key); archiveHealthy = true; true }
        catch (_: Exception) {
            archiveHealthy = false; messages = emptyList()
            error = "Histórico ilegível. Os dados foram preservados; apague o histórico do rádio em Ajustes antes de conectar este rádio."; false
        }
    }

    /** Ajustes › Rádio › apagar: disconnects and removes every radio's history. */
    fun erase(): Boolean {
        disconnect()
        messages = emptyList(); nodes = emptyList(); channels = emptyMap(); archiveKey = null; radioName = "Meshtastic"
        runCatching { prefs.clear() }
        val erased = archive.erase()
        archiveHealthy = true
        if (!erased) error = "Limpeza do histórico do rádio incompleta. Tente novamente."
        return erased
    }
}
