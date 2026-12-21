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
import org.meshtastic.proto.FromRadio
import java.util.UUID
import java.security.SecureRandom
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class MeshtasticViewModel(application: Application) : AndroidViewModel(application) {
    var radios by mutableStateOf(listOf<BluetoothDevice>()); private set
    private val prefs = application.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
    // Nodes, channels, history and radio settings follow the shared RadioProtocol (also desktop's RadioSession).
    private var radio by mutableStateOf(RadioState(radioName = prefs.getString("lastRadioName", "Meshtastic") ?: "Meshtastic"))
    val nodes: List<RadioNode> get() = radio.nodes
    val channels: Map<Int, String> get() = radio.channels
    val messages: List<RadioMessage> get() = radio.messages
    val radioName: String get() = radio.radioName
    val radioSettings: String get() = radio.radioSettings
    var state by mutableStateOf("Desconectado"); private set
    var ready by mutableStateOf(false); private set
    var scanning by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var requestedThread by mutableStateOf<String?>(null)
    private val main = Handler(Looper.getMainLooper())
    private val manager = application.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val random = SecureRandom()
    private var gatt: BluetoothGatt? = null
    private var input: BluetoothGattCharacteristic? = null
    private var output: BluetoothGattCharacteristic? = null
    private var configID = 0
    private var mtu = 23
    private var configSent = false
    private var reading = false
    private var writing = false
    private var archiveHealthy = true
    private var archiveKey: String? = null
    private var savedPointer: Pair<String, String>? = null
    private var savingSends = 0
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
        archiveKey = prefs.getString("lastArchive", null)
        if (!panicBlocked && archiveKey != null) load()
    }
    val threads: List<RadioThread> get() = RadioProtocol.threads(radio)
    fun title(thread: String): String = RadioProtocol.title(radio, thread)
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
        disconnect(); stopScan(); mtu = 23; error = null
        try {
            if (manager.adapter?.isEnabled != true) { error = "Ative o Bluetooth."; return }
            radio = RadioState(radioName = device.name ?: "Meshtastic")
            archiveKey = "messages.${device.address}"
            if (!load()) return
            state = "Conectando"
            gatt = device.connectGatt(getApplication(), false, callback, BluetoothDevice.TRANSPORT_LE)
            deadline("A conexão/configuração do rádio expirou.", 45)
        } catch (_: SecurityException) { fail("Permita o acesso Bluetooth ao ROMA.") }
    }
    fun disconnect() {
        stopScan(); cancelDeadline(); ready = false; configSent = false; reading = false; writing = false; writes.clear(); savingSends = 0
        radio = RadioProtocol.interrupted(radio); save()
        val old = gatt; gatt = null; input = null; output = null
        try { old?.disconnect(); old?.close() } catch (_: SecurityException) { }
        state = "Desconectado"
    }
    fun markRead(thread: String) { radio = RadioProtocol.markRead(radio, thread) ?: return; save() }
    fun send(text: String, thread: String, channel: Int) {
        when (val result = RadioProtocol.send(radio, text, thread, channel, ready, writes.size + savingSends, random, maxBytes = mtu - 3)) {
            is RadioProtocol.Send.Rejected -> error = result.error
            is RadioProtocol.Send.Ready -> {
                radio = result.state
                val key = archiveKey
                if (panicBlocked || !archiveHealthy || key == null) { radio = RadioProtocol.status(radio, result.packetID, RadioProtocol.UNSAVED); return }
                error = null; savingSends++
                val link = gatt
                // The message is in the sealed history before it reaches the radio; the write itself runs off the UI thread.
                history(getApplication()).second.saveThen(key, radio.messages) { written -> main.post {
                    if (gatt !== link || link == null) return@post
                    savingSends--
                    if (!written) radio = RadioProtocol.status(radio, result.packetID, RadioProtocol.UNSAVED)
                    else { writes.addLast(result.bytes to result.packetID); pump() }
                } }
            }
        }
    }
    private fun pump() {
        val current = gatt ?: return; val characteristic = output ?: return
        if (writing || reading || writes.isEmpty()) return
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
            if (id != null) { radio = RadioProtocol.status(radio, id, RadioProtocol.SENT); save() }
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
        val applied = RadioProtocol.apply(radio, frame, configID)
        radio = applied.state
        if (applied.configured) { ready = true; state = "Conectado a ${radio.radioName}"; cancelDeadline() }
        if (applied.historyChanged) save()
        if (applied.rebooted) fail("O rádio reiniciou. Conecte novamente.")
    }
    /** Queues a sealed write of this radio's history; bursts collapse into one write off the UI thread. */
    private fun save(): Boolean {
        if (panicBlocked || !archiveHealthy) return false
        val key = archiveKey ?: return true
        history(getApplication()).second.save(key, radio.messages)
        if (savedPointer != key to radio.radioName) {
            prefs.edit().putString("lastArchive", key).putString("lastRadioName", radio.radioName).apply()
            savedPointer = key to radio.radioName
        }
        return true
    }
    private fun historyFailed() {
        if (!archiveHealthy) return
        archiveHealthy = false; error = "Falha ao salvar o histórico. O rádio foi desconectado para evitar novas perdas."; disconnect()
    }
    /** Loads the sealed history; history kept in plain SharedPreferences by older versions is sealed and then removed. */
    private fun load(): Boolean {
        val key = archiveKey ?: return true
        return try {
            val (archive, writer) = history(getApplication())
            writer.drain()
            val legacy = prefs.getString(key, null)
            val loaded = if (legacy != null && !archive.exists(key)) {
                archive.decode(legacy).also { archive.save(key, it); prefs.edit().remove(key).commit() }
            } else archive.load(key)
            radio = radio.copy(messages = loaded); archiveHealthy = true; true
        } catch (_: Exception) { archiveHealthy = false; radio = radio.copy(messages = emptyList()); error = "Histórico ilegível. Os dados foram preservados; recupere ou apague o arquivo antes de conectar este rádio."; false }
    }
    override fun onCleared() { disconnect(); instances.removeAll { it.get() == null || it.get() === this }; super.onCleared() }
    companion object {
        private val instances = mutableListOf<java.lang.ref.WeakReference<MeshtasticViewModel>>()
        private var panicBlocked = false
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
        private val historyIO = Executors.newSingleThreadExecutor { Thread(it, "roma-radio-history").apply { isDaemon = true } }
        @Volatile private var historyStore: Pair<RadioArchive, RadioHistoryWriter>? = null
        /** Where history is sealed; tests replace it with an archive that needs no Android Keystore. */
        internal var archiveFactory: (Context) -> RadioArchive = { RadioArchive.open(it) }
            set(value) { synchronized(this) { historyStore?.second?.drain(); historyStore = null; field = value } }
        private fun history(context: Context): Pair<RadioArchive, RadioHistoryWriter> = historyStore ?: synchronized(this) {
            historyStore ?: archiveFactory(context.applicationContext ?: context).let { archive ->
                archive to RadioHistoryWriter(archive, historyIO) {
                    mainHandler.post { instances.mapNotNull { it.get() }.forEach { model -> model.historyFailed() } }
                }
            }.also { historyStore = it }
        }
        fun clearForPanic(context: Context): Boolean {
            panicBlocked = true
            instances.mapNotNull { it.get() }.forEach { model ->
                model.disconnect(); model.radio = RadioState(); model.archiveKey = null; model.savedPointer = null
            }
            val prefs = context.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("panicPending", true).commit()
            val archived = runCatching { history(context).second.erase() }.getOrDefault(false)
            val erased = prefs.edit().clear().commit()
            if (!erased || !archived) prefs.edit().putBoolean("panicPending", true).commit()
            return erased && archived
        }
        fun resumeAfterPanic() { panicBlocked = false }

        val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        private val FROM_RADIO = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        private val TO_RADIO = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        private val FROM_NUM = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
