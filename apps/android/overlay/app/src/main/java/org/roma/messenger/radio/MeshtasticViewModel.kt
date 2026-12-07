// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ToRadio
import okio.ByteString.Companion.toByteString
import java.util.UUID
import org.roma.messenger.MessageParts
import java.security.SecureRandom

@SuppressLint("MissingPermission")
class MeshtasticViewModel(application: Application) : AndroidViewModel(application) {
    var radios by mutableStateOf(listOf<BluetoothDevice>()); private set
    var nodes by mutableStateOf(listOf<RadioNode>()); private set
    var channels by mutableStateOf(mapOf<Int, String>()); private set
    var messages by mutableStateOf(listOf<RadioMessage>()); private set
    var state by mutableStateOf("Desconectado"); private set
    var ready by mutableStateOf(false); private set
    var scanning by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var radioName by mutableStateOf("Meshtastic"); private set
    var requestedThread by mutableStateOf<String?>(null)
    var multiple by mutableStateOf(false); private set
    var activeBatch by mutableStateOf<String?>(null); private set
    private var awaitingQueue by mutableStateOf<Int?>(null)
    private var queueDeadline: Runnable? = null
    private val main = Handler(Looper.getMainLooper())
    private val manager = application.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val prefs = application.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
    private val random = SecureRandom()
    private var gatt: BluetoothGatt? = null
    private var input: BluetoothGattCharacteristic? = null
    private var output: BluetoothGattCharacteristic? = null
    private var configID = 0
    private var hopLimit = 3
    var radioSettings by mutableStateOf(""); private set
    var owner by mutableStateOf<User?>(null); private set
    var lora by mutableStateOf<Config.LoRaConfig?>(null); private set
    var editableChannels by mutableStateOf(mapOf<Int, Channel>()); private set
    var adminStatus by mutableStateOf<String?>(null); private set
    var adminBusy by mutableStateOf(false); private set
    var configRevision by mutableIntStateOf(0); private set
    private var managed = false
    private val adminFrames = ArrayDeque<Pair<ByteArray, Int>>()
    private var adminFlight: Int? = null
    private var adminDeadline: Runnable? = null
    private data class Review(val key: String, val node: Int, val edit: RadioEdit)
    private var review: Review? = null
    private var lastRadio: BluetoothDevice? = null
    private var myNode = 0
    val canEdit get() = ready && !managed && !adminBusy
    val needsReview get() = review?.key == archiveKey && review != null && !ready

    fun reconnectForReview() { if (needsReview) lastRadio?.let(::connect) }

    internal fun applyEdit(edit: RadioEdit, revision: Int) {
        val key = archiveKey
        if (!canEdit || revision != configRevision || activeBatch != null || writes.isNotEmpty() || key == null) {
            adminStatus = "Aguarde ou recarregue a configuração do rádio."; return
        }
        val commands = edit.commands()
        if (commands.isEmpty()) { adminStatus = "Nenhuma alteração."; return }
        val ids = messages.map { it.packetID }.toMutableSet()
        val frames = try {
            commands.map { command ->
                var id: Int
                do { id = random.nextInt() } while (id == 0 || !ids.add(id))
                val data = Data.build { portnum = PortNum.ADMIN_APP; payload = command.encode().toByteString() }
                val frame = ToRadio.build {
                    packet = MeshPacket.build {
                        to = myNode; this.id = id; decoded = data; want_ack = true; priority = MeshPacket.Priority.RELIABLE
                    }
                }.encode()
                require(frame.size <= mtu - 3) { "A conexão Bluetooth não comporta esta alteração." }
                frame to id
            }
        } catch (e: IllegalArgumentException) { adminStatus = e.message; return }
        adminBusy = true; error = null
        adminStatus = "Salvando configuração no rádio…"
        review = Review(key, myNode, edit)
        adminFrames.addAll(frames)
        pump()
    }

    private fun stopAdmin() {
        if (adminBusy) adminStatus = "Resultado parcial ou incerto. Reconecte o mesmo rádio para conferir."
        adminBusy = false; adminFrames.clear(); adminFlight = null
        adminDeadline?.let(main::removeCallbacks); adminDeadline = null
    }

    private fun adminWritten(id: Int) {
        adminDeadline?.let(main::removeCallbacks)
        adminDeadline = Runnable {
            if (adminFlight == id) disconnect()
        }.also { main.postDelayed(it, 10_000L) }
    }

    private fun adminResult(id: Int, accepted: Boolean) {
        if (adminFlight != id) return
        adminFlight = null; adminDeadline?.let(main::removeCallbacks); adminDeadline = null
        if (!accepted) { disconnect(); return }
        if (adminFrames.isEmpty()) reloadRadio()
    }

    private fun reloadRadio() {
        ready = false; configSent = false
        owner = null; lora = null; editableChannels = emptyMap(); channels = emptyMap(); managed = false
        do { configID = random.nextInt() } while (configID == 0)
        state = "Conferindo configuração"
        adminStatus = "Conferindo alterações no mesmo rádio…"
        writes.addLast(RadioCodec.config(configID) to null)
        deadline("Reconecte o mesmo rádio para conferir a configuração.", 30)
        pump()
    }
    private var mtu = 23
    private var configSent = false
    private var reading = false
    private var writing = false
    private var archiveHealthy = true
    private var archiveKey: String? = null
    private val drafts = mutableStateMapOf<String, String>()
    fun draft(thread: String) = drafts["${archiveKey.orEmpty()}:$thread"].orEmpty()
    fun setDraft(thread: String, value: String) { drafts["${archiveKey.orEmpty()}:$thread"] = value }
    private val writes = ArrayDeque<Pair<ByteArray, Int?>>()
    private var timeout: Runnable? = null
    private var scanTimeout: Runnable? = null
    init {
        instances.removeAll { it.get() == null }
        instances.add(java.lang.ref.WeakReference(this))
        if (prefs.getBoolean("panicPending", false)) {
            panicBlocked = !prefs.edit().clear().commit()
            if (panicBlocked) error = "Limpeza de dados pendente."
        }
        multiple = prefs.getBoolean("multiple", false)
        archiveKey = prefs.getString("lastArchive", null)
        radioName = prefs.getString("lastRadioName", "Meshtastic") ?: "Meshtastic"
        if (!panicBlocked && archiveKey != null) load()
    }
    val threads: List<RadioThread> get() = messages.groupBy { it.thread }.map { (id, values) ->
        RadioThread(id, title(id), values.last(), values.any { it.unread })
    }.sortedByDescending { it.last.time }
    fun title(thread: String): String {
        val number = thread.substringAfter(':').toIntOrNull() ?: 0
        return if (thread.startsWith("c:")) channels[number] ?: "Canal $number"
        else nodes.firstOrNull { it.number == number }?.name ?: "!%08x".format(number)
    }
    private fun fail(message: String) { error = message; disconnect() }
    private fun deadline(message: String, seconds: Int = 15) {
        timeout?.let(main::removeCallbacks)
        timeout = Runnable { fail(message) }.also { main.postDelayed(it, seconds * 1000L) }
    }
    private fun cancelDeadline() { timeout?.let(main::removeCallbacks); timeout = null }
    fun scan() {
        if (panicBlocked) { error = "Limpeza de dados pendente."; return }
        try {
            if (manager.adapter?.isEnabled != true) { error = "Ative o Bluetooth."; return }
            if (gatt != null) return
            stopScan(); radios = emptyList(); error = null; scanning = true; state = "Buscando rádios"
            val scanner = manager.adapter?.bluetoothLeScanner ?: run { scanning = false; state = "Desconectado"; error = "Bluetooth indisponível."; return }
            scanner.startScan(listOf(ScanFilter.Builder().setServiceUuid(android.os.ParcelUuid(SERVICE)).build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback)
            scanTimeout = Runnable { stopScan(); state = "Selecione um rádio" }.also { main.postDelayed(it, 15_000) }
        } catch (_: SecurityException) { scanning = false; state = "Desconectado"; error = "Permita Bluetooth/dispositivos próximos nas configurações do ROMA." }
    }
    private fun stopScan() {
        scanTimeout?.let(main::removeCallbacks); scanTimeout = null
        try { if (scanning) manager.adapter?.bluetoothLeScanner?.stopScan(scanCallback) } catch (_: SecurityException) { }
        scanning = false
    }
    fun connect(device: BluetoothDevice) {
        if (panicBlocked) { error = "Limpeza de dados pendente."; return }
        disconnect(); stopScan(); nodes = emptyList(); channels = emptyMap(); myNode = 0; mtu = 23; hopLimit = 3; radioSettings = ""; error = null
        try {
            if (manager.adapter?.isEnabled != true) { error = "Ative o Bluetooth."; return }
            lastRadio = device
            radioName = device.name ?: "Meshtastic"
            archiveKey = "messages.${device.address}"
            if (review?.key != archiveKey) { review = null; adminStatus = null }
            if (!load()) return
            state = "Conectando"
            gatt = device.connectGatt(getApplication(), false, callback, BluetoothDevice.TRANSPORT_LE)
            deadline("A conexão/configuração do rádio expirou.", 45)
        } catch (_: SecurityException) { fail("Permita o acesso Bluetooth ao ROMA.") }
    }
    fun disconnect() {
        stopAdmin(); owner = null; lora = null; editableChannels = emptyMap(); configRevision++
        pauseBatch()
        stopScan(); cancelDeadline(); ready = false; configSent = false; reading = false; writing = false; writes.clear()
        messages = messages.map { if (it.status == "Enviando ao rádio") it.copy(status = "Resultado desconhecido — reenvie manualmente se necessário") else it }; save()
        val old = gatt; gatt = null; input = null; output = null
        try { old?.disconnect(); old?.close() } catch (_: SecurityException) { }
        state = "Desconectado"
    }
    fun markRead(thread: String) { messages = messages.map { if (it.thread == thread) it.copy(unread = false) else it }; save() }
    fun updateMultiple(enabled: Boolean) {
        if (!panicBlocked) { multiple = enabled; prefs.edit().putBoolean("multiple", enabled).apply() }
    }

    private fun destination(thread: String): Int? =
        if (thread.startsWith("c:")) -1 else thread.substringAfter(':').toIntOrNull()?.takeIf { it != 0 && it != myNode }

    fun textLimit(thread: String, channel: Int): Int {
        val to = destination(thread) ?: return RadioCodec.TEXT_LIMIT
        if (!ready) return RadioCodec.TEXT_LIMIT
        var low = 0
        var high = RadioCodec.TEXT_LIMIT
        while (low < high) {
            val size = (low + high + 1) / 2
            val sample = RadioCodec.text("x".repeat(size), to, channel, -1, hopLimit)
            if (sample.size <= mtu - 3) low = size else high = size - 1
        }
        return low
    }

    private fun protection(channel: Int): String? {
        val settings = editableChannels[channel] ?: return null
        val network = lora ?: return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(settings.encode()); digest.update(network.encode())
        return java.util.Base64.getEncoder().encodeToString(digest.digest())
    }

    val canResumeBatch get() = ready && !adminBusy && activeBatch == null && awaitingQueue == null && !writing

    fun pendingBatch(thread: String): RadioMessage? =
        messages.firstOrNull { it.thread == thread && it.status == "Aguardando envio" && it.batch != null }

    fun send(text: String, thread: String, channel: Int): Boolean {
        if (adminBusy || activeBatch != null || awaitingQueue != null || writes.size >= 8) { error = "Aguarde o envio das mensagens pendentes."; return false }
        val to = destination(thread)
        if (!ready || channel !in channels || to == null) {
            error = "Conecte um rádio e escolha um destino e um canal."; return false
        }
        val parts = MessageParts.split(text, textLimit(thread, channel), multiple)
        if (text.isBlank() || parts == null) { error = "O texto excede o limite de envio."; return false }
        error = null
        val batch = if (parts.size > 1) UUID.randomUUID().toString() else null
        val protection = if (batch == null) null else protection(channel)
        if (batch != null && protection == null) { error = "Aguarde a leitura da configuração do canal."; return false }
        for (part in parts) {
            var id: Int
            do { id = random.nextInt() } while (id == 0 || messages.any { it.outgoing && it.from == myNode && it.packetID == id })
            messages = messages + RadioMessage(UUID.randomUUID().toString(), id, myNode, to, channel, part,
                System.currentTimeMillis(), true, "Aguardando envio", false, batch, protection)
        }
        if (batch != null) {
            if (!save()) return false
            activeBatch = batch
            pump()
            return true
        }
        return enqueue(messages.lastIndex)
    }

    fun resume(message: RadioMessage) {
        if (!canResumeBatch || message.from != myNode || message.channel !in channels ||
            message.status != "Aguardando envio" || message.batch == null) return
        if (message.protection == null || message.protection != protection(message.channel)) {
            error = "O canal ou o perfil LoRa mudou. Confira as configurações ou descarte as partes pendentes."; return
        }
        error = null
        activeBatch = message.batch
        pump()
    }

    fun stopSequence() { activeBatch = null }

    fun discardBatch(message: RadioMessage) {
        if (activeBatch != null || message.batch == null) return
        messages = messages.map {
            if (it.batch == message.batch && it.status == "Aguardando envio") it.copy(status = "Cancelada antes do envio") else it
        }
        save()
    }

    private fun pauseBatch() {
        activeBatch = null
        awaitingQueue = null
        queueDeadline?.let(main::removeCallbacks)
        queueDeadline = null
    }

    private fun enqueue(index: Int): Boolean {
        val message = messages[index]
        val data = RadioCodec.text(message.text, message.to, message.channel, message.packetID, hopLimit)
        if (data.size > mtu - 3) {
            error = "O limite Bluetooth deste rádio é insuficiente para a mensagem."
            if (message.batch == null) messages = messages.filterIndexed { i, _ -> i != index }
            pauseBatch()
            return false
        }
        messages = messages.mapIndexed { i, m -> if (i == index) m.copy(status = "Enviando ao rádio") else m }
        if (!save()) return false
        writes.addLast(data to message.packetID)
        pump()
        return true
    }

    private fun waitForQueue(id: Int) {
        awaitingQueue = id
        queueDeadline?.let(main::removeCallbacks)
        queueDeadline = Runnable {
            if (awaitingQueue == id) {
                pauseBatch()
                messages = messages.map { if (it.packetID == id && it.status == "Enviado ao rádio — sem confirmação de leitura")
                    it.copy(status = "Enviado ao rádio — resultado da fila desconhecido") else it }; save()
                error = "Sem resposta da fila do rádio. Confira o histórico antes de retomar."
            }
        }.also { main.postDelayed(it, 10_000L) }
    }
    private fun pump() {
        val current = gatt ?: return; val characteristic = output ?: return
        if (writing || reading) return
        if (writes.isEmpty() && ready && adminBusy && adminFlight == null && adminFrames.isNotEmpty()) {
            val next = adminFrames.removeFirst()
            adminFlight = next.second
            writes.addLast(next)
        }
        val batch = activeBatch
        if (writes.isEmpty() && ready && batch != null && awaitingQueue == null) {
            val index = messages.indexOfFirst { it.batch == batch && it.status == "Aguardando envio" }
            if (index >= 0) enqueue(index) else pauseBatch()
            return
        }
        if (writes.isEmpty()) return
        writing = true; characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; characteristic.value = writes.first().first
        try { if (!current.writeCharacteristic(characteristic)) { fail("Não foi possível escrever no rádio."); return } }
        catch (_: SecurityException) { fail("Permissão Bluetooth removida."); return }
        if (ready) deadline("Sem resposta Bluetooth do rádio.")
    }
    private fun drain() {
        val current = gatt ?: return; val characteristic = input ?: return
        if (!configSent || reading || writing) return
        reading = true
        try { if (!current.readCharacteristic(characteristic)) { fail("Não foi possível ler o rádio."); return } }
        catch (_: SecurityException) { fail("Permissão Bluetooth removida."); return }
        if (ready) deadline("A leitura Bluetooth expirou.")
    }
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) { main.post { if (scanning && radios.none { it.address == result.device.address }) radios = radios + result.device } }
        override fun onScanFailed(code: Int) { main.post { stopScan(); state = "Desconectado"; error = "Busca Bluetooth indisponível ($code). Tente novamente." } }
    }
    private val callback = object : BluetoothGattCallback() {
        private fun active(current: BluetoothGatt, action: () -> Unit) { main.post { if (gatt === current) try { action() } catch (_: SecurityException) { fail("Permissão Bluetooth removida.") } } }
        override fun onConnectionStateChange(current: BluetoothGatt, status: Int, newState: Int) = active(current) {
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) { fail("Rádio desconectado. Conecte novamente."); return@active }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                state = "Carregando configuração"
                if (!current.requestMtu(517) && !current.discoverServices()) fail("Falha ao descobrir serviços.")
            }
        }
        override fun onMtuChanged(current: BluetoothGatt, value: Int, status: Int) = active(current) {
            mtu = if (status == BluetoothGatt.GATT_SUCCESS) value else 23
            if (!current.discoverServices()) fail("Falha ao descobrir serviços.")
        }
        override fun onServicesDiscovered(current: BluetoothGatt, status: Int) = active(current) {
            val service = current.getService(SERVICE)
            input = service?.getCharacteristic(FROM_RADIO); output = service?.getCharacteristic(TO_RADIO)
            val notify = service?.getCharacteristic(FROM_NUM)
            val descriptor = notify?.getDescriptor(CCCD)
            if (status != BluetoothGatt.GATT_SUCCESS || input == null || output == null || notify == null || descriptor == null) { fail("API Meshtastic não encontrada."); return@active }
            if (!current.setCharacteristicNotification(notify, true)) { fail("Falha ao ativar notificações."); return@active }
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!current.writeDescriptor(descriptor)) fail("Falha ao assinar notificações.")
        }
        override fun onDescriptorWrite(current: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = active(current) {
            if (status != BluetoothGatt.GATT_SUCCESS) { fail("Falha nas notificações. Confira o pareamento/PIN do rádio."); return@active }
            do { configID = random.nextInt() } while (configID == 0)
            writes.addLast(RadioCodec.config(configID) to null); pump()
        }
        override fun onCharacteristicWrite(current: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = active(current) {
            if (characteristic.uuid != TO_RADIO || !writing || writes.isEmpty()) return@active
            val id = writes.removeFirst().second; writing = false
            if (status != BluetoothGatt.GATT_SUCCESS) { fail("O rádio recusou a escrita Bluetooth."); return@active }
            if (id == null) configSent = true
            if (id != null && adminFlight == id) adminWritten(id)
            if (id != null && id != adminFlight) {
                messages = messages.map { if (it.packetID == id && it.outgoing) it.copy(status = "Enviado ao rádio — sem confirmação de leitura") else it }
                save()
                if (messages.any { it.packetID == id && it.outgoing && it.batch != null }) waitForQueue(id)
            }
            drain()
        }
        override fun onCharacteristicChanged(current: BluetoothGatt, characteristic: BluetoothGattCharacteristic) = active(current) { if (characteristic.uuid == FROM_NUM) drain() }
        override fun onCharacteristicChanged(current: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) = active(current) { if (characteristic.uuid == FROM_NUM) drain() }
        override fun onCharacteristicRead(current: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            readResult(current, characteristic, characteristic.value?.clone() ?: byteArrayOf(), status)
        }
        override fun onCharacteristicRead(current: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            readResult(current, characteristic, value.clone(), status)
        }
        private fun readResult(current: BluetoothGatt, characteristic: BluetoothGattCharacteristic, bytes: ByteArray, status: Int) {
            active(current) {
                if (characteristic.uuid != FROM_RADIO) return@active
                reading = false
                if (status != BluetoothGatt.GATT_SUCCESS || bytes.size > 512) { fail("Erro na leitura do rádio."); return@active }
                if (bytes.isEmpty()) { if (ready) cancelDeadline(); pump(); return@active }
                try { applyFrame(FromRadio.ADAPTER.decode(bytes)) } catch (_: Exception) { fail("Pacote Meshtastic inválido."); return@active }
                drain()
            }
        }
    }
    internal fun applyFrame(frame: FromRadio) {
        frame.my_info?.let { myNode = it.my_node_num; nodes = nodes.filter { node -> node.number != myNode } }
        frame.node_info?.let { info ->
            if (info.num == myNode && myNode != 0) owner = info.user
            recordNode(info.num, info.user?.let { it.long_name.ifEmpty { it.short_name } }.orEmpty())
        }
        frame.channel?.takeIf { it.index in 0..7 }?.let { channel ->
            editableChannels = editableChannels + (channel.index to channel)
            channels = if (channel.role == Channel.Role.DISABLED) channels - channel.index else
                channels + (channel.index to (channel.settings?.name?.takeIf { it.isNotEmpty() } ?: "Canal ${channel.index}"))
        }
        if (!ready && frame.config_complete_id == configID && myNode != 0) {
            ready = true; state = "Conectado a $radioName"; cancelDeadline(); configRevision++; adminBusy = false
            review?.let { pending ->
                adminStatus = if (pending.key == archiveKey && pending.node == myNode) pending.edit.verification(owner, lora, editableChannels)
                    else "O identificador do rádio mudou. Confira os valores."
                review = null
            }
        }
        if (frame.rebooted == true) { fail("O rádio reiniciou. Conecte novamente."); return }
        frame.config?.security?.let { managed = it.is_managed }
        frame.config?.lora?.let { lora ->
            this.lora = lora
            hopLimit = lora.hop_limit.coerceIn(0, 7)
            radioSettings = "Região: ${lora.region} · Saltos: $hopLimit"
        }
        frame.queueStatus?.let { queue ->
            adminResult(queue.mesh_packet_id, queue.res == 0 || queue.res == 35)
            if (awaitingQueue == queue.mesh_packet_id) {
                awaitingQueue = null; queueDeadline?.let(main::removeCallbacks); queueDeadline = null
                if (queue.res != 0 && queue.res != 35) { pauseBatch(); error = "A fila do rádio recusou uma parte." }
            }
            if (queue.res != 0 && queue.res != 35) { messages = messages.map { if (it.outgoing && it.from == myNode && it.packetID == queue.mesh_packet_id) it.copy(status = "Rádio recusou a mensagem (fila ocupada)") else it }; save() }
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
                if (data.request_id == adminFlight && (packet.from == myNode || packet.from == 0)) {
                    adminResult(data.request_id, reason == Routing.Error.NONE)
                    return@let
                }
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
    // shortcut: whole JSON history is loaded; migrate to paged storage before large archives.
    private fun save(): Boolean {
        if (panicBlocked || !archiveHealthy) return false
        val key = archiveKey ?: return true
        val json = JSONArray()
        messages.forEach { m -> json.put(JSONObject().put("id", m.id).put("packet", m.packetID).put("from", m.from).put("to", m.to).put("channel", m.channel).put("text", m.text).put("time", m.time).put("outgoing", m.outgoing).put("status", m.status).put("unread", m.unread).put("batch", m.batch).put("protection", m.protection)) }
        val written = prefs.edit().putString(key, json.toString()).putString("lastArchive", key).putString("lastRadioName", radioName).commit()
        if (!written) { archiveHealthy = false; error = "Falha ao salvar o histórico. O rádio foi desconectado para evitar novas perdas."; disconnect() }
        return written
    }
    private fun load(): Boolean {
        return try {
            val a = JSONArray(prefs.getString(archiveKey, "[]"))
            messages = (0 until a.length()).map { i ->
                val o = a.getJSONObject(i); RadioMessage(o.getString("id"), o.getInt("packet"), o.getInt("from"), o.getInt("to"), o.getInt("channel"), o.getString("text"), o.getLong("time"), o.getBoolean("outgoing"), if (o.getString("status") == "Enviando ao rádio") "Resultado desconhecido" else o.getString("status"), o.getBoolean("unread"), o.optString("batch").ifEmpty { null }, o.optString("protection").ifEmpty { null })
            }
            archiveHealthy = true; true
        } catch (_: Exception) { archiveHealthy = false; messages = emptyList(); error = "Histórico ilegível. Os dados foram preservados; recupere ou apague o arquivo antes de conectar este rádio."; false }
    }
    override fun onCleared() { disconnect(); instances.removeAll { it.get() == null || it.get() === this }; super.onCleared() }
    companion object {
        private val instances = mutableListOf<java.lang.ref.WeakReference<MeshtasticViewModel>>()
        private var panicBlocked = false
        fun clearForPanic(context: Context): Boolean {
            panicBlocked = true
            instances.mapNotNull { it.get() }.forEach { model ->
                model.disconnect(); model.messages = emptyList(); model.nodes = emptyList(); model.channels = emptyMap()
                model.review = null; model.lastRadio = null; model.adminStatus = null
                model.drafts.clear(); model.archiveKey = null; model.radioName = "Meshtastic"; model.multiple = false
            }
            val prefs = context.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("panicPending", true).commit()
            val erased = prefs.edit().clear().commit()
            if (!erased) prefs.edit().putBoolean("panicPending", true).commit()
            return erased
        }
        fun resumeAfterPanic() { panicBlocked = false }

        val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        private val FROM_RADIO = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        private val TO_RADIO = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        private val FROM_NUM = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
