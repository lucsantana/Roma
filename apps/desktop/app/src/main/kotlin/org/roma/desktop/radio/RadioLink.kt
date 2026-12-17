// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import com.fazecast.jSerialComm.SerialPort
import com.fazecast.jSerialComm.SerialPortDataListener
import com.fazecast.jSerialComm.SerialPortEvent
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/** A byte stream to a Meshtastic radio. Frames and the close event arrive on a background thread. */
interface RadioLink {
    val label: String
    /** Stable per-radio key for its history: the USB port name or the TCP host. */
    val archiveKey: String
    fun open(onFrame: (ByteArray) -> Unit, onClose: () -> Unit)
    fun write(payload: ByteArray)
    fun close()
}

/** USB serial at 115200 8N1 (CP210x, CH34x, FTDI and native USB boards appear as COM ports on Windows). */
class SerialLink(private val port: SerialPort) : RadioLink {
    override val label: String = port.descriptivePortName.ifBlank { port.systemPortName }
    override val archiveKey: String = "usb." + port.systemPortName
    private val framer = StreamFramer()
    @Volatile private var closed = false

    override fun open(onFrame: (ByteArray) -> Unit, onClose: () -> Unit) {
        port.setComPortParameters(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        port.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
        port.setComPortTimeouts(SerialPort.TIMEOUT_WRITE_BLOCKING, 0, 2000)
        if (!port.openPort()) throw IOException("Não foi possível abrir ${port.systemPortName}. Feche outros programas que usam o rádio (como o Meshtastic web) e tente de novo.")
        port.flushIOBuffers()
        port.addDataListener(object : SerialPortDataListener {
            override fun getListeningEvents() = SerialPort.LISTENING_EVENT_DATA_AVAILABLE or SerialPort.LISTENING_EVENT_PORT_DISCONNECTED
            override fun serialEvent(event: SerialPortEvent) {
                if (event.eventType == SerialPort.LISTENING_EVENT_PORT_DISCONNECTED) { if (!closed) { closed = true; port.closePort(); onClose() }; return }
                val available = port.bytesAvailable()
                if (available <= 0) return
                val bytes = ByteArray(available)
                val n = port.readBytes(bytes, bytes.size)
                if (n > 0) framer.push(bytes, n).forEach(onFrame)
            }
        })
        rawWrite(StreamFramer.WAKE)
    }

    private fun rawWrite(bytes: ByteArray) {
        if (closed || port.writeBytes(bytes, bytes.size) != bytes.size) throw IOException("Falha ao escrever na porta USB.")
    }

    override fun write(payload: ByteArray) = rawWrite(StreamFramer.frame(payload))

    override fun close() { closed = true; port.removeDataListener(); port.closePort() }

    companion object {
        /** Serial ports present now, USB adapters first. */
        fun ports(): List<SerialPort> = SerialPort.getCommPorts().sortedWith(
            compareByDescending<SerialPort> { it.vendorID > 0 }.thenBy { it.systemPortName })
    }
}

/** Meshtastic radios on Wi-Fi or Ethernet expose the same stream API on TCP port 4403. */
class TcpLink(private val host: String, private val tcpPort: Int = 4403) : RadioLink {
    override val label: String = if (tcpPort == 4403) host else "$host:$tcpPort"
    override val archiveKey: String = "tcp.$label"
    private val socket = Socket()
    @Volatile private var closed = false

    override fun open(onFrame: (ByteArray) -> Unit, onClose: () -> Unit) {
        socket.connect(InetSocketAddress(host, tcpPort), 8000)
        socket.tcpNoDelay = true
        val input = socket.getInputStream()
        thread(isDaemon = true, name = "roma-radio-tcp") {
            val framer = StreamFramer()
            val buffer = ByteArray(2048)
            try {
                while (!closed) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    framer.push(buffer, n).forEach(onFrame)
                }
            } catch (_: IOException) { }
            if (!closed) { closed = true; runCatching { socket.close() }; onClose() }
        }
        write(StreamFramer.WAKE, raw = true)
    }

    private fun write(bytes: ByteArray, raw: Boolean) {
        if (closed) throw IOException("Rádio desconectado.")
        socket.getOutputStream().apply { write(if (raw) bytes else StreamFramer.frame(bytes)); flush() }
    }

    override fun write(payload: ByteArray) = write(payload, raw = false)

    override fun close() { closed = true; runCatching { socket.close() } }
}
