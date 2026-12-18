// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import com.bitchat.android.model.NoisePayload
import com.bitchat.android.model.NoisePayloadType
import com.bitchat.android.model.PrivateMessagePacket
import com.bitchat.android.nostr.NostrEmbeddedBitChat
import com.bitchat.android.nostr.NostrKind
import com.bitchat.android.nostr.NostrProtocol
import com.bitchat.android.protocol.BitchatPacket
import com.bitchat.android.protocol.MessageType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Two desktop clients talking through a local fake relay, checked against the phones' wire format. */
class GeohashChatTest {
    @get:Rule val folder = TemporaryFolder()

    private val geohash = "6gyf4b"
    private lateinit var relay: FakeRelay
    private val client = OkHttpClient.Builder().pingInterval(0, TimeUnit.SECONDS).build()
    private val scopes = mutableListOf<CoroutineScope>()

    @Before fun setUp() { relay = FakeRelay() }

    @After fun tearDown() {
        scopes.forEach { it.cancel() }
        relay.close()
        client.dispatcher.executorService.shutdown()
    }

    private fun newChat(name: String, sealer: Sealer = MemorySealer()): Pair<GeohashChat, RelayPool> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also(scopes::add)
        val pool = RelayPool(client, scope)
        val store = SealedFile(File(folder.root, "$name/state"), sealer, "nostr")
        val chat = GeohashChat(pool, { listOf(relay.url) }, listOf(relay.url), store, scope)
        chat.start()
        return chat to pool
    }

    @Test
    fun channelMessagesUseTheBitchatFormat() {
        val (ana, _) = newChat("ana")
        val (bia, _) = newChat("bia")
        ana.setNickname("Ana")
        assertTrue(ana.join(geohash, "Pinheiros"))
        assertTrue(bia.join(geohash))
        eventually("both subscribed") { relay.requests.count { it.startsWith("[\"REQ\",\"geohash-$geohash\"") } >= 2 }

        ana.sendToChannel("  oi, pessoal  ")
        eventually("Bia sees Ana's message") { bia.channelMessages.value[geohash].orEmpty().any { it.content == "oi, pessoal" } }

        val event = relay.events.single { it.kind == NostrKind.EPHEMERAL_EVENT }
        val anaKey = ana.identityFor(geohash)!!.publicKeyHex
        assertEquals(anaKey, event.pubkey)
        assertTrue(event.tags.contains(listOf("g", geohash)))
        assertTrue(event.tags.contains(listOf("n", "Ana")))
        assertTrue("desktop has no GPS, so it is teleported, as on the phones", event.tags.contains(listOf("t", "teleport")))

        val seen = bia.channelMessages.value[geohash]!!.single()
        assertEquals("Ana", seen.nickname)
        assertEquals("Ana#${anaKey.takeLast(4)}", bia.displayName(anaKey))
        assertEquals(1, bia.activePeople(geohash))
        assertTrue("own message shown once", ana.channelMessages.value[geohash]!!.single().mine)
        assertTrue(relay.events.none { it.kind == NostrKind.GEOHASH_PRESENCE })
    }

    @Test
    fun directMessagesAreDeliveredAndRead() {
        val (ana, _) = newChat("ana")
        val (bia, _) = newChat("bia")
        ana.join(geohash)
        bia.join(geohash)
        val anaKey = ana.identityFor(geohash)!!.publicKeyHex
        eventually("Ana is listening for DMs") { relay.requests.any { it.startsWith("[\"REQ\",\"geo-dm-$geohash\"") && anaKey in it } }

        val toAna = bia.openConversation(anaKey, geohash)!!
        bia.sendDirect(toAna, "tudo bem?")
        eventually("Ana gets the DM") { ana.conversations.value.firstOrNull()?.messages?.any { it.content == "tudo bem?" } == true }

        val atAna = ana.conversations.value.single()
        assertEquals(bia.identityFor(geohash)!!.publicKeyHex, atAna.pubkey)
        assertEquals(geohash, atAna.geohash)
        assertEquals(1, atAna.unread)
        eventually("Bia sees delivered") { bia.conversations.value.single().messages.single().state == DeliveryState.DELIVERED }

        ana.view(atAna.key)
        assertEquals(0, ana.conversations.value.single().unread)
        eventually("Bia sees read") { bia.conversations.value.single().messages.single().state == DeliveryState.READ }

        ana.sendDirect(atAna.key, "tudo, e você?")
        eventually("Bia gets the answer") { bia.conversations.value.single().messages.any { it.content == "tudo, e você?" } }
    }

    @Test
    fun directMessageCarriesTheEmbeddedBitchatPacket() {
        val (ana, _) = newChat("ana")
        val (bia, _) = newChat("bia")
        ana.join(geohash)
        val anaIdentity = ana.identityFor(geohash)!!
        bia.sendDirect(bia.openConversation(anaIdentity.publicKeyHex, geohash)!!, "pacote")
        eventually("gift wrap on the relay") { relay.events.any { it.kind == NostrKind.GIFT_WRAP && it.tags.contains(listOf("p", anaIdentity.publicKeyHex)) } }

        val wrap = relay.events.first { it.kind == NostrKind.GIFT_WRAP && it.tags.contains(listOf("p", anaIdentity.publicKeyHex)) }
        val (content, sender, _) = NostrProtocol.decryptPrivateMessage(wrap, anaIdentity)!!
        assertEquals(bia.identityFor(geohash)!!.publicKeyHex, sender)
        assertTrue(content.startsWith("bitchat1:"))
        val packet = BitchatPacket.fromBinaryData(java.util.Base64.getUrlDecoder().decode(content.removePrefix("bitchat1:")))!!
        assertEquals(MessageType.NOISE_ENCRYPTED.value, packet.type)
        assertEquals("geohash DMs carry no recipient, as on the phones", null, packet.recipientID)
        val payload = NoisePayload.decode(packet.payload)!!
        assertEquals(NoisePayloadType.PRIVATE_MESSAGE, payload.type)
        assertEquals("pacote", PrivateMessagePacket.decode(payload.data)!!.content)
    }

    @Test
    fun acceptsADirectMessageBuiltTheWayThePhonesBuildIt() {
        val (ana, _) = newChat("ana")
        ana.join(geohash)
        val anaKey = ana.identityFor(geohash)!!.publicKeyHex
        eventually("Ana is listening for DMs") { relay.requests.any { it.startsWith("[\"REQ\",\"geo-dm-$geohash\"") } }

        // What Bitchat Android sends from a location channel (NostrTransport.sendPrivateMessageGeohash).
        val phone = GeohashIdentities(GeohashIdentities.newSeed()).forGeohash(geohash)
        val embedded = NostrEmbeddedBitChat.encodePMForNostrNoRecipient("olá do celular", "MSG-1", "0011223344556677")!!
        val wraps = NostrProtocol.createPrivateMessage(embedded, anaKey, phone)
        val pool = RelayPool(client, CoroutineScope(SupervisorJob() + Dispatchers.Default).also(scopes::add))
        wraps.forEach { pool.publish(it, listOf(relay.url)) }

        eventually("Ana shows the phone's message") { ana.conversations.value.singleOrNull()?.messages?.singleOrNull()?.content == "olá do celular" }
        assertEquals(GeohashChat.conversationKey(phone.publicKeyHex), ana.conversations.value.single().key)
        eventually("Ana acknowledges delivery to the phone") {
            relay.events.filter { it.kind == NostrKind.GIFT_WRAP && it.tags.contains(listOf("p", phone.publicKeyHex)) }.any { wrap ->
                val (content) = NostrProtocol.decryptPrivateMessage(wrap, phone) ?: return@any false
                val packet = BitchatPacket.fromBinaryData(java.util.Base64.getUrlDecoder().decode(content.removePrefix("bitchat1:")))
                val payload = packet?.let { NoisePayload.decode(it.payload) }
                payload?.type == NoisePayloadType.DELIVERED && String(payload.data) == "MSG-1"
            }
        }
    }

    @Test
    fun stateIsSealedAndSurvivesARestart() {
        val sealer = MemorySealer()
        val (ana, pool) = newChat("ana", sealer)
        ana.setNickname("Ana")
        ana.join(geohash, "Pinheiros")
        ana.openConversation("ab".repeat(32), geohash)
        val key = ana.identityFor(geohash)!!.publicKeyHex
        runBlocking { ana.flush() }
        pool.close()

        val (again, _) = newChat("ana", sealer)
        assertEquals("Ana", again.nickname.value)
        assertEquals(listOf(SavedChannel(geohash, "Pinheiros")), again.channels.value)
        assertEquals(geohash, again.selected.value)
        assertEquals(key, again.identityFor(geohash)!!.publicKeyHex)
        assertEquals(1, again.conversations.value.size)

        val (locked, _) = newChat("ana", MemorySealer())
        assertTrue("a file that cannot be opened is not overwritten", locked.locked.value)
        locked.eraseAll()
        assertTrue(!locked.locked.value && locked.channels.value.isEmpty() && locked.conversations.value.isEmpty())
        assertNotEquals(key, locked.identityFor(geohash)!!.publicKeyHex)
    }

    @Test
    fun reconnectsAndResubscribesAfterTheRelayDropsUs() {
        val (ana, pool) = newChat("ana")
        val (bia, _) = newChat("bia")
        ana.join(geohash)
        bia.join(geohash)
        eventually("connected") { pool.connectedCount == 1 && relay.connections == 2 }
        relay.disconnectAll()
        eventually("Ana reconnected", timeoutMs = 20_000) { pool.connectedCount == 1 && relay.connections == 2 }
        eventually("subscriptions sent again") { relay.requests.count { it.startsWith("[\"REQ\",\"geohash-$geohash\"") } >= 4 }
        bia.sendToChannel("voltou?")
        eventually("Ana still gets the channel") { ana.channelMessages.value[geohash].orEmpty().any { it.content == "voltou?" } }
    }
}
