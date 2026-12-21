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
import org.roma.messenger.radio.RadioArchive
import org.roma.messenger.radio.RadioCodec
import org.roma.messenger.radio.RadioHistoryWriter
import org.roma.messenger.radio.RadioMessage
import org.roma.messenger.radio.RadioNode
import org.roma.messenger.radio.RadioProtocol
import org.roma.messenger.radio.RadioState
import org.roma.messenger.radio.RadioThread
import org.roma.messenger.radio.open
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.prefs.Preferences

/**
 * Desktop host for the shared Meshtastic rules (RadioProtocol, also used by Android's MeshtasticViewModel) over any
 * RadioLink (USB serial, Bluetooth LE or TCP). History is sealed per radio and written off the UI thread.
 */
class RadioSession internal constructor(
    private val archive: RadioArchive = RadioArchive.open(),
    private val prefs: Preferences = Preferences.userRoot().node("org/roma/desktop/radio"),
    private val main: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private var radio by mutableStateOf(RadioState(radioName = prefs.get("lastRadioName", "Meshtastic")))
    val nodes: List<RadioNode> get() = radio.nodes
    val channels: Map<Int, String> get() = radio.channels
    val messages: List<RadioMessage> get() = radio.messages
    val radioName: String get() = radio.radioName
    val radioSettings: String get() = radio.radioSettings
    var state by mutableStateOf("Desconectado"); private set
    var ready by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var requestedThread by mutableStateOf<String?>(null)
    var link: RadioLink? = null; private set

    private val random = SecureRandom()
    private val io = Executors.newSingleThreadExecutor { Thread(it, "roma-radio-io").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val history = RadioHistoryWriter(archive,
        Executors.newSingleThreadExecutor { Thread(it, "roma-radio-history").apply { isDaemon = true } }) { main.launch { historyFailed() } }
    private var configID = 0
    private var archiveHealthy = true
    private var archiveKey: String? = prefs.get("lastArchive", null)
    private var savedPointer: Pair<String, String>? = null
    private var pending = 0
    private var timeout: Job? = null
    private var generation = 0

    init { if (archiveKey != null) load() }

    val threads: List<RadioThread> get() = RadioProtocol.threads(radio)

    val unread: Int get() = threads.count { it.unread }

    fun title(thread: String): String = RadioProtocol.title(radio, thread)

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
        radio = RadioState(radioName = newLink.label); error = null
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
        radio = RadioProtocol.interrupted(radio)
        save()
        link?.let { old -> main.launch(io) { runCatching { old.close() } } }
        link = null
        state = "Desconectado"
    }

    /** Waits until queued history is on disk; called when the window closes. */
    fun flushHistory() = history.drain()

    fun markRead(thread: String) {
        radio = RadioProtocol.markRead(radio, thread) ?: return
        save()
    }

    fun send(text: String, thread: String, channel: Int) {
        when (val result = RadioProtocol.send(radio, text, thread, channel, ready, pending, random)) {
            is RadioProtocol.Send.Rejected -> error = result.error
            is RadioProtocol.Send.Ready -> {
                radio = result.state
                val key = archiveKey
                if (!archiveHealthy || key == null) { radio = RadioProtocol.status(radio, result.packetID, RadioProtocol.UNSAVED); return }
                error = null
                pending++
                val token = generation
                // The message is in the sealed history before it reaches the radio.
                history.saveThen(key, radio.messages) { written ->
                    main.launch {
                        if (token != generation) return@launch
                        pending--
                        if (!written) radio = RadioProtocol.status(radio, result.packetID, RadioProtocol.UNSAVED)
                        else write(result.bytes, result.packetID)
                    }
                }
            }
        }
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
            if (id != null) { radio = RadioProtocol.status(radio, id, RadioProtocol.SENT); save() }
        }
    }

    private fun receive(bytes: ByteArray) {
        try { applyFrame(FromRadio.ADAPTER.decode(bytes)) } catch (_: Exception) { error = "Pacote Meshtastic inválido ignorado." }
    }

    internal fun applyFrame(frame: FromRadio) {
        val applied = RadioProtocol.apply(radio, frame, configID)
        radio = applied.state
        if (applied.configured) { ready = true; busy = false; state = "Conectado a ${radio.radioName}"; cancelDeadline() }
        if (applied.historyChanged) save()
        if (applied.rebooted) fail("O rádio reiniciou. Conecte novamente.")
    }

    private fun save(): Boolean {
        if (!archiveHealthy) return false
        val key = archiveKey ?: return true
        history.save(key, radio.messages)
        if (savedPointer != key to radio.radioName) {
            runCatching { prefs.put("lastArchive", key); prefs.put("lastRadioName", radio.radioName) }
            savedPointer = key to radio.radioName
        }
        return true
    }

    private fun historyFailed() {
        if (!archiveHealthy) return
        archiveHealthy = false
        error = "Falha ao salvar o histórico. O rádio foi desconectado para evitar novas perdas."
        disconnect()
    }

    private fun load(): Boolean {
        val key = archiveKey ?: return true
        return try {
            history.drain()
            radio = radio.copy(messages = archive.load(key)); archiveHealthy = true; true
        } catch (_: Exception) {
            archiveHealthy = false; radio = radio.copy(messages = emptyList())
            error = "Histórico ilegível. Os dados foram preservados; apague o histórico do rádio em Ajustes antes de conectar este rádio."; false
        }
    }

    /** Ajustes › Rádio › apagar: disconnects and removes every radio's history. */
    fun erase(): Boolean {
        disconnect()
        radio = RadioState(); archiveKey = null; savedPointer = null
        runCatching { prefs.clear() }
        val erased = history.erase()
        archiveHealthy = true
        if (!erased) error = "Limpeza do histórico do rádio incompleta. Tente novamente."
        return erased
    }
}
