// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import com.github.hypfvieh.bluetooth.DeviceManager
import com.github.hypfvieh.bluetooth.wrapper.BluetoothDevice
import com.github.hypfvieh.bluetooth.wrapper.BluetoothGattCharacteristic
import org.roma.desktop.platform.NativeLibraries
import org.roma.desktop.platform.RomaPaths
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A Meshtastic radio seen over Bluetooth LE. The computer is the central; this is not the Bitchat mesh. */
data class BleRadio(val id: String, val name: String) {
    val label: String get() = name.ifBlank { "Meshtastic" }
}

/** Platform Bluetooth: WinRT through JNI on Windows, BlueZ over D-Bus on Linux. */
interface BleBackend {
    fun scan(seconds: Int): List<BleRadio>
    /** True when the radio must be paired with its PIN before the Meshtastic service can be used. */
    fun needsPairing(radio: BleRadio): Boolean
    /** Pairs with the PIN; on Linux the system's own Bluetooth dialog asks for it. Returns an error message or null. */
    fun pair(radio: BleRadio, pin: String): String?
    fun connect(radio: BleRadio): BleConnection

    companion object {
        val current: BleBackend by lazy { if (RomaPaths.isWindows) WindowsBle else LinuxBle }
    }
}

interface BleConnection {
    fun write(bytes: ByteArray)
    /** One FromRadio packet, or an empty array when the radio has nothing queued. */
    fun read(): ByteArray
    val connected: Boolean
    fun close()
}

private object WinBle {
    init { NativeLibraries.load("roma_ble") }
    external fun lastError(): String
    external fun scan(seconds: Int): Array<String>?
    external fun paired(address: Long): Boolean
    external fun pair(address: Long, pin: String): Int
    external fun connect(address: Long): Long
    external fun connected(handle: Long): Boolean
    external fun write(handle: Long, data: ByteArray): Int
    external fun read(handle: Long): ByteArray?
    external fun close(handle: Long)
}

private object WindowsBle : BleBackend {
    override fun scan(seconds: Int): List<BleRadio> =
        (WinBle.scan(seconds) ?: throw IOException(WinBle.lastError().ifBlank { "Bluetooth indisponível." }))
            .map { line -> line.split('\t', limit = 2).let { BleRadio(it[0], it.getOrElse(1) { "" }) } }

    override fun needsPairing(radio: BleRadio) = !WinBle.paired(radio.id.toLong())

    override fun pair(radio: BleRadio, pin: String): String? = when (WinBle.pair(radio.id.toLong(), pin)) {
        0, 3 -> null  // Paired, AlreadyPaired
        8, 12, 19 -> "PIN recusado. Confira o PIN mostrado na tela do rádio."
        else -> "Não foi possível parear o rádio. ${WinBle.lastError()}".trim()
    }

    override fun connect(radio: BleRadio): BleConnection {
        val handle = WinBle.connect(radio.id.toLong())
        if (handle == 0L) throw IOException(WinBle.lastError().ifBlank { "Não foi possível conectar ao rádio." })
        return object : BleConnection {
            override fun write(bytes: ByteArray) {
                when (WinBle.write(handle, bytes)) {
                    0 -> Unit
                    3 -> throw IOException("Acesso negado pelo rádio. Pareie novamente com o PIN.")
                    else -> throw IOException("O rádio recusou a escrita Bluetooth.")
                }
            }
            override fun read(): ByteArray = WinBle.read(handle) ?: throw IOException(WinBle.lastError().ifBlank { "Erro na leitura do rádio." })
            override val connected: Boolean get() = WinBle.connected(handle)
            override fun close() = WinBle.close(handle)
        }
    }
}

private object LinuxBle : BleBackend {
    private const val SERVICE = "6ba1b218-15a8-461f-9fa8-5dcae273eafd"
    private const val FROM_RADIO = "2c55e69e-4993-11ed-b878-0242ac120002"
    private const val TO_RADIO = "f75c76d2-129e-4dad-a1dd-7866124401e7"
    private val manager: DeviceManager by lazy {
        try { DeviceManager.createInstance(false) } catch (e: Exception) { throw IOException("BlueZ indisponível. Instale e ative o serviço bluetooth.", e) }
    }

    private fun device(radio: BleRadio): BluetoothDevice =
        manager.getDevices(true).firstOrNull { it.address == radio.id } ?: throw IOException("Rádio não encontrado. Busque de novo.")

    override fun scan(seconds: Int): List<BleRadio> = manager.scanForBluetoothDevices(seconds * 1000)
        .filter { device -> device.uuids?.any { it.equals(SERVICE, ignoreCase = true) } == true }
        .map { BleRadio(it.address, it.name ?: it.alias ?: "") }

    override fun needsPairing(radio: BleRadio) = device(radio).isPaired != true

    override fun pair(radio: BleRadio, pin: String): String? =
        if (device(radio).pair()) null else "Não foi possível parear. Use as configurações de Bluetooth do sistema com o PIN do rádio."

    override fun connect(radio: BleRadio): BleConnection {
        val device = device(radio)
        if (device.isConnected != true && !device.connect()) throw IOException("Não foi possível conectar ao rádio.")
        val deadline = System.currentTimeMillis() + 15_000
        while (device.isServicesResolved != true) {
            if (System.currentTimeMillis() > deadline) throw IOException("O rádio não publicou seus serviços.")
            Thread.sleep(200)
        }
        device.refreshGattServices()
        val service = device.getGattServiceByUuid(SERVICE) ?: throw IOException("API Meshtastic não encontrada.")
        val from: BluetoothGattCharacteristic = service.getGattCharacteristicByUuid(FROM_RADIO) ?: throw IOException("Características Meshtastic não encontradas.")
        val to: BluetoothGattCharacteristic = service.getGattCharacteristicByUuid(TO_RADIO) ?: throw IOException("Características Meshtastic não encontradas.")
        return object : BleConnection {
            override fun write(bytes: ByteArray) = to.writeValue(bytes, emptyMap())
            override fun read(): ByteArray = from.readValue(emptyMap()) ?: ByteArray(0)
            override val connected: Boolean get() = device.isConnected == true
            override fun close() { runCatching { device.disconnect() } }
        }
    }
}

/**
 * Meshtastic over Bluetooth LE: write ToRadio, then read FromRadio until it is empty. The radio is polled
 * while idle, so no notification subscription is needed on either platform.
 */
class BleRadioLink(private val radio: BleRadio, private val backend: BleBackend = BleBackend.current) : RadioLink {
    override val label: String = radio.label
    override val archiveKey: String = "ble." + radio.id
    private val lock = Any()
    private val wake = Semaphore(0)
    @Volatile private var connection: BleConnection? = null
    @Volatile private var closed = false

    override fun open(onFrame: (ByteArray) -> Unit, onClose: () -> Unit) {
        val link = backend.connect(radio)
        connection = link
        thread(isDaemon = true, name = "roma-radio-ble") {
            try {
                while (!closed) {
                    while (!closed) {
                        val frame = synchronized(lock) { link.read() }
                        if (frame.isEmpty()) break
                        onFrame(frame)
                    }
                    wake.tryAcquire(400, TimeUnit.MILLISECONDS)
                    if (!closed && !link.connected) break
                }
            } catch (_: Exception) { }
            if (!closed) { closed = true; runCatching { link.close() }; onClose() }
        }
    }

    override fun write(payload: ByteArray) {
        val link = connection ?: throw IOException("Rádio desconectado.")
        synchronized(lock) { link.write(payload) }
        wake.release()
    }

    override fun close() { closed = true; wake.release(); connection?.let { runCatching { it.close() } } }
}
