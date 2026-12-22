// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.core

import android.content.Context
import com.bitchat.android.crypto.EncryptionService
import com.bitchat.android.mesh.MeshCore
import com.bitchat.android.mesh.MeshDelegate
import com.bitchat.android.mesh.MeshTransport
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.RoutedPacket
import com.bitchat.android.protocol.BitchatPacket
import com.bitchat.android.sync.GossipSyncManager
import com.bitchat.android.util.toHexString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Phase 4 groundwork: two unchanged Bitchat MeshCore engines on the desktop JVM, joined by an in-memory
 * MeshTransport that carries real wire bytes. Desktop's Bluetooth transport (WinRT, BlueZ) will implement
 * the same MeshTransport interface, so everything above the radio is already exercised here.
 */
class MeshCoreLoopbackTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class Node(name: String, scope: CoroutineScope) : MeshDelegate {
        val context = Context(dataDir = Files.createTempDirectory("roma-mesh-$name").toFile())
        val encryption = EncryptionService(context)
        val peerID = encryption.getIdentityFingerprint().take(16)
        val received = CopyOnWriteArrayList<BitchatMessage>()
        val deliveryAcks = CopyOnWriteArrayList<String>()
        var peers: List<String> = emptyList()
        val link = LoopbackTransport("loopback-$name")
        val core = MeshCore(
            context = context, scope = scope, transport = link, encryptionService = encryption, myPeerID = peerID,
            maxTtl = 7u, sharedGossipManager = null,
            gossipConfigProvider = object : GossipSyncManager.ConfigProvider {
                override fun seenCapacity() = 500
                override fun gcsMaxBytes() = 400
                override fun gcsTargetFpr() = 0.01
            },
            hooks = MeshCore.Hooks(announcementNicknameProvider = { name }),
        ).also { it.delegate = this }

        override fun didReceiveMessage(message: BitchatMessage) { received += message }
        override fun didUpdatePeerList(peers: List<String>) { this.peers = peers }
        override fun didReceiveChannelLeave(channel: String, fromPeer: String) {}
        override fun didReceiveDeliveryAck(messageID: String, recipientPeerID: String) { deliveryAcks += messageID }
        override fun didReceiveReadReceipt(messageID: String, recipientPeerID: String) {}
        override fun decryptChannelMessage(encryptedContent: ByteArray, channel: String): String? = null
        override fun getNickname(): String? = null
        override fun isFavorite(peerID: String) = false
    }

    /** Serializes every packet to the Bitchat wire format and hands it to the other node, as a radio link would. */
    private class LoopbackTransport(override val id: String) : MeshTransport {
        lateinit var self: Node
        lateinit var other: Node
        val sent = CopyOnWriteArrayList<BitchatPacket>()

        private fun deliver(packet: BitchatPacket): Boolean {
            sent += packet
            val bytes = packet.toBinaryData() ?: return false
            val wire = BitchatPacket.fromBinaryData(bytes) ?: return false
            other.core.processIncoming(wire, wire.senderID.toHexString(), relayAddress = "link-${self.peerID}")
            return true
        }

        override fun broadcastPacket(routed: RoutedPacket) = deliver(routed.packet)
        override fun sendPacketToPeer(peerID: String, packet: BitchatPacket) = peerID == other.peerID && deliver(packet)
    }

    private val alice = Node("alice", scope)
    private val bob = Node("bob", scope)

    init {
        alice.link.self = alice; alice.link.other = bob
        bob.link.self = bob; bob.link.other = alice
    }

    @After
    fun tearDown() {
        alice.core.shutdown(); bob.core.shutdown()
        scope.cancel()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("Timed out waiting for $what")
            Thread.sleep(20)
        }
    }

    private fun meet() {
        alice.core.startCore(); bob.core.startCore()
        alice.core.sendBroadcastAnnounce(); bob.core.sendBroadcastAnnounce()
        waitFor("both peers to know each other") { bob.peerID in alice.peers && alice.peerID in bob.peers }
    }

    @Test
    fun announcesMakeEachNodeAPeerWithItsNickname() {
        meet()
        assertEquals("bob", alice.core.getPeerNickname(bob.peerID))
        assertEquals("alice", bob.core.getPeerNickname(alice.peerID))
    }

    @Test
    fun publicMeshMessageArrivesSignedAndUnchanged() {
        meet()
        alice.core.sendMessage("olá da área de trabalho")
        waitFor("bob to receive the #mesh message") { bob.received.any { it.content == "olá da área de trabalho" } }
        val message = bob.received.single { it.content == "olá da área de trabalho" }
        assertEquals(alice.peerID, message.senderPeerID)
        assertTrue(!message.isPrivate)
    }

    @Test
    fun privateMessageUsesNoiseAndIsAcknowledged() {
        meet()
        // Without a session the engine starts the Noise XX handshake; the app layer resends once it is up.
        alice.core.sendPrivateMessage("segredo", bob.peerID, "bob", messageID = "m1")
        waitFor("a Noise session") { alice.encryption.hasEstablishedSession(bob.peerID) && bob.encryption.hasEstablishedSession(alice.peerID) }
        alice.core.sendPrivateMessage("segredo", bob.peerID, "bob", messageID = "m1")
        waitFor("bob to receive the private message") { bob.received.any { it.isPrivate && it.content == "segredo" } }
        waitFor("alice to get the delivery ack") { "m1" in alice.deliveryAcks }
        // The private content never crossed the link in the clear.
        assertTrue(alice.link.sent.none { String(it.payload, Charsets.ISO_8859_1).contains("segredo") })
    }
}
