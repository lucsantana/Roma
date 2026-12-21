// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.radio

import com.bitchat.android.services.ConversationStorageCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.User
import org.roma.messenger.radio.RadioArchive
import java.io.DataInputStream
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.prefs.Preferences

/** Drives RadioSession against a fake Meshtastic radio on a local TCP socket: the real TcpLink and stream framing. */
class RadioSessionTest {
    private class XorCipher : ConversationStorageCipher {
        var destroyed = false
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray) = plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(envelope: ByteArray, associatedData: ByteArray) = encrypt(envelope, associatedData)
        override fun destroyKey() { destroyed = true }
    }

    private val me = 0x1234
    private val friend = 0x5678
    private lateinit var dir: File
    private lateinit var prefs: Preferences
    private val mainThread = Executors.newSingleThreadExecutor()
    private val main = mainThread.asCoroutineDispatcher()
    private val cipher = XorCipher()

    @Before fun setUp() {
        dir = Files.createTempDirectory("roma-radio").toFile()
        prefs = Preferences.userRoot().node("org/roma/desktop/radio-test-${System.nanoTime()}")
    }

    @After fun tearDown() {
        prefs.removeNode(); dir.deleteRecursively(); mainThread.shutdownNow()
    }

    private fun session() = RadioSession(RadioArchive(dir, cipher), prefs, CoroutineScope(SupervisorJob() + main))
    private fun <T> onMain(block: () -> T): T = runBlocking { withContext(main) { block() } }

    private fun eventually(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) { if (onMain(check)) return; Thread.sleep(20) }
        throw AssertionError("timeout waiting for $what")
    }

    private class FakeRadio {
        val server = ServerSocket(0)
        private lateinit var input: DataInputStream
        private lateinit var output: java.io.OutputStream

        fun accept() {
            val socket = server.accept()
            input = DataInputStream(socket.getInputStream()); output = socket.getOutputStream()
            val wake = ByteArray(32); input.readFully(wake)
            assertArrayEquals(StreamFramer.WAKE, wake)
        }

        fun read(): ToRadio {
            val header = ByteArray(4); input.readFully(header)
            assertEquals(0x94.toByte(), header[0]); assertEquals(0xC3.toByte(), header[1])
            val body = ByteArray(((header[2].toInt() and 0xff) shl 8) or (header[3].toInt() and 0xff)); input.readFully(body)
            return ToRadio.ADAPTER.decode(body)
        }

        fun send(frame: FromRadio) {
            output.write("debug log line\n".toByteArray() + StreamFramer.frame(frame.encode())); output.flush()
        }

        fun close() = server.close()
    }

    @Test fun handshakeTextAndAckOverTcp() {
        val radio = FakeRadio()
        val session = session()
        val server = Thread {
            radio.accept()
            val id = radio.read().want_config_id!!
            radio.send(FromRadio.build { my_info = MyNodeInfo.build { my_node_num = me } })
            radio.send(FromRadio.build { node_info = NodeInfo.build { num = me; user = User.build { long_name = "Base" } } })
            radio.send(FromRadio.build { node_info = NodeInfo.build { num = friend; user = User.build { long_name = "Ana" } } })
            radio.send(FromRadio.build { channel = Channel.build { index = 0; role = Channel.Role.PRIMARY; settings = ChannelSettings.build { name = "LongFast" } } })
            radio.send(FromRadio.build { config_complete_id = id })
            radio.send(FromRadio.build { packet = MeshPacket.build { from = friend; to = me; this.id = 77; decoded = Data.build { portnum = PortNum.TEXT_MESSAGE_APP; payload = "Olá 👋".encodeUtf8() } } })
            val sent = radio.read().packet!!
            assertEquals("bom dia", sent.decoded!!.payload.utf8())
            val ack = Routing.build { error_reason = Routing.Error.NONE }.encode().toByteString()
            radio.send(FromRadio.build { packet = MeshPacket.build { from = friend; to = me; decoded = Data.build { portnum = PortNum.ROUTING_APP; request_id = sent.id; payload = ack } } })
        }.apply { isDaemon = true; start() }

        onMain { session.connect(TcpLink("127.0.0.1", radio.server.localPort)) }
        eventually("ready") { session.ready }
        onMain {
            assertEquals("Conectado a Base", session.state)
            assertEquals(mapOf(0 to "LongFast"), session.channels)
            assertEquals(listOf("Ana"), session.nodes.map { it.name })
        }
        eventually("incoming text") { session.messages.any { !it.outgoing } }
        onMain {
            val incoming = session.messages.single()
            assertEquals("Olá 👋", incoming.text); assertEquals("n:$friend", incoming.thread); assertTrue(incoming.unread)
            assertEquals(1, session.unread); assertEquals("Ana", session.threads.single().name)
            session.markRead("n:$friend")
            session.send("bom dia", "n:$friend", 0)
        }
        eventually("ack") { session.messages.any { it.outgoing && it.status.startsWith("ACK") } }
        server.join(5000)
        onMain { session.disconnect() }
        session.flushHistory()
        radio.close()

        val history = RadioArchive(dir, cipher).load("tcp.127.0.0.1:${radio.server.localPort}")
        assertEquals(listOf("Olá 👋", "bom dia"), history.map { it.text })
        assertFalse(history.any { it.unread })
        assertTrue(dir.listFiles()!!.single().readBytes().none { it == 'O'.code.toByte() })
    }

    @Test fun closedSocketReportsAndRebootDisconnects() {
        val radio = FakeRadio()
        val session = session()
        Thread { radio.accept(); radio.read(); radio.send(FromRadio.build { rebooted = true }) }.apply { isDaemon = true; start() }
        onMain { session.connect(TcpLink("127.0.0.1", radio.server.localPort)) }
        eventually("reboot error") { session.error == "O rádio reiniciou. Conecte novamente." }
        onMain { assertEquals("Desconectado", session.state); assertFalse(session.ready) }
        radio.close()
    }

    @Test fun sendRequiresReadyRadioAndEraseClearsEverything() {
        val session = session()
        onMain {
            session.send("oi", "c:0", 0)
            assertEquals("Escolha um canal configurado no rádio.", session.error)
            session.applyFrame(FromRadio.build { packet = MeshPacket.build { from = friend; to = -1; this.id = 5; decoded = Data.build { portnum = PortNum.TEXT_MESSAGE_APP; payload = "canal".encodeUtf8() } } })
            assertEquals("c:0", session.messages.single().thread)
            assertTrue(session.erase())
            assertTrue(session.messages.isEmpty())
            assertTrue(cipher.destroyed)
        }
    }

    @Test fun unreadableHistoryIsKeptAndBlocksConnect() {
        val archive = RadioArchive(dir, cipher)
        archive.save("tcp.radio", emptyList())
        dir.listFiles()!!.single().writeBytes(byteArrayOf(1, 2, 3))
        val session = session()
        onMain {
            session.connect(object : RadioLink {
                override val label = "radio"; override val archiveKey = "tcp.radio"
                override fun open(onFrame: (ByteArray) -> Unit, onClose: () -> Unit) = error("must not open")
                override fun write(payload: ByteArray) = Unit
                override fun close() = Unit
            })
            assertTrue(session.error!!.startsWith("Histórico ilegível"))
            assertEquals(null, session.link)
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), dir.listFiles()!!.single().readBytes())
    }
}
