// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.QueueStatus
import org.meshtastic.proto.Routing
import org.meshtastic.proto.ToRadio
import org.meshtastic.proto.User
import java.util.Random

/** The Meshtastic rules Android and desktop share; each platform's host tests add the link and storage. */
class RadioProtocolTest {
    private val me = 1
    private val friend = 2

    private fun apply(state: RadioState, frame: FromRadio, configID: Int = 7) = RadioProtocol.apply(state, frame, configID, now = 100)
    private fun text(from: Int, to: Int, id: Int, body: String, pki: Boolean = false) = FromRadio.build {
        packet = MeshPacket.build { this.from = from; this.to = to; this.id = id; pki_encrypted = pki
            decoded = Data.build { portnum = PortNum.TEXT_MESSAGE_APP; payload = body.encodeUtf8() } }
    }
    private fun configured(): RadioState {
        var s = apply(RadioState(), FromRadio.build { my_info = MyNodeInfo.build { my_node_num = me } }).state
        s = apply(s, FromRadio.build { channel = Channel.build { index = 0; role = Channel.Role.PRIMARY; settings = ChannelSettings.build { name = "LongFast" } } }).state
        return apply(s, FromRadio.build { node_info = NodeInfo.build { num = friend; user = User.build { long_name = "Ana" } } }).state
    }

    @Test fun handshakeCompletesOnlyForOurConfigIdAfterMyInfo() {
        assertFalse(apply(RadioState(), FromRadio.build { config_complete_id = 7 }).configured)
        val s = configured()
        assertFalse(apply(s, FromRadio.build { config_complete_id = 8 }).configured)
        val done = apply(s, FromRadio.build { config_complete_id = 7 })
        assertTrue(done.configured && done.historyChanged)
        assertEquals(mapOf(0 to "LongFast"), s.channels)
        assertEquals("Ana", RadioProtocol.title(s, "n:$friend"))
        assertEquals("!00000009", RadioProtocol.title(s, "n:9"))
    }

    @Test fun ownNodeNamesTheRadioAndIsNeverAPeer() {
        val s = apply(configured(), FromRadio.build { node_info = NodeInfo.build { num = me; user = User.build { long_name = "Base" } } })
        assertEquals("Base", s.state.radioName)
        assertTrue(s.state.nodes.none { it.number == me })
    }

    @Test fun incomingTextIsKeptOnceWithItsProtection() {
        var s = configured()
        val first = apply(s, text(friend, me, 9, "Olá", pki = true))
        assertTrue(first.historyChanged)
        s = first.state
        assertFalse(apply(s, text(friend, me, 9, "Olá", pki = true)).historyChanged)
        val message = s.messages.single()
        assertEquals("n:$friend", message.thread); assertTrue(message.unread); assertEquals("Rádio indica PKI Meshtastic", message.status)
        assertEquals("c:0", apply(s, text(3, -1, 10, "canal")).state.messages.last().thread)
        assertTrue(apply(s, text(friend, 99, 11, "para outro")).state.messages.size == 1)
        val invalid = FromRadio.build { packet = MeshPacket.build { from = friend; to = me; id = 12
            decoded = Data.build { portnum = PortNum.TEXT_MESSAGE_APP; payload = byteArrayOf(0xC3.toByte()).toByteString() } } }
        assertFalse(apply(s, invalid).historyChanged)
        val read = RadioProtocol.markRead(s, "n:$friend")!!
        assertFalse(read.messages.single().unread)
        assertNull(RadioProtocol.markRead(read, "n:$friend"))
    }

    @Test fun sendValidatesThenAcksMatchOnlyTheDestination() {
        val s = configured()
        assertEquals(RadioProtocol.Send.Rejected("Escolha um canal configurado no rádio."), RadioProtocol.send(s, "oi", "c:3", 3, true, 0, Random(1)))
        assertEquals(RadioProtocol.Send.Rejected("Conecte um rádio e aguarde a configuração."), RadioProtocol.send(s, "oi", "c:0", 0, false, 0, Random(1)))
        assertEquals(RadioProtocol.Send.Rejected("Aguarde o envio das mensagens pendentes."), RadioProtocol.send(s, "oi", "c:0", 0, true, 8, Random(1)))
        assertEquals(RadioProtocol.Send.Rejected("Destino inválido."), RadioProtocol.send(s, "oi", "n:$me", 0, true, 0, Random(1)))
        assertEquals(RadioProtocol.Send.Rejected("O limite Bluetooth é insuficiente para esta mensagem."),
            RadioProtocol.send(s, "oi", "n:$friend", 0, true, 0, Random(1), maxBytes = 10))
        val ready = RadioProtocol.send(s, "bom dia", "n:$friend", 0, true, 0, Random(1), now = 5) as RadioProtocol.Send.Ready
        val sent = ToRadio.ADAPTER.decode(ready.bytes).packet!!
        assertEquals(friend, sent.to); assertEquals(ready.packetID, sent.id); assertEquals("bom dia", sent.decoded!!.payload.utf8())
        var state = RadioProtocol.status(ready.state, ready.packetID, RadioProtocol.SENT)
        fun ack(from: Int) = FromRadio.build { packet = MeshPacket.build { this.from = from; to = me
            decoded = Data.build { portnum = PortNum.ROUTING_APP; request_id = ready.packetID; payload = Routing.build { error_reason = Routing.Error.NONE }.encode().toByteString() } } }
        state = apply(state, ack(3)).state
        assertEquals(RadioProtocol.SENT, state.messages.single().status)
        state = apply(state, ack(friend)).state
        assertTrue(state.messages.single().status.startsWith("ACK Meshtastic"))
        val busy = apply(ready.state, FromRadio.build { queueStatus = QueueStatus.build { res = 1; mesh_packet_id = ready.packetID } }).state
        assertEquals("Rádio recusou a mensagem (fila ocupada)", busy.messages.single().status)
        assertEquals(RadioProtocol.UNKNOWN, RadioProtocol.interrupted(ready.state).messages.single().status)
    }

    @Test fun loraSettingsAndRebootStopFurtherProcessing() {
        val s = apply(configured(), FromRadio.build { config = Config.build { lora = Config.LoRaConfig.build { hop_limit = 9; region = Config.LoRaConfig.RegionCode.BR_902 } } }).state
        assertEquals(7, s.hopLimit)
        assertTrue(s.radioSettings.startsWith("Região: BR_902"))
        val reboot = apply(s, FromRadio.build { rebooted = true })
        assertTrue(reboot.rebooted)
    }
}
