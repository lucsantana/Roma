// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import android.util.Log
import com.bitchat.android.favorites.FavoriteControlMessage
import com.bitchat.android.geohash.Geohash
import com.bitchat.android.geohash.GeohashChannelLevel
import com.bitchat.android.model.NoisePayload
import com.bitchat.android.model.NoisePayloadType
import com.bitchat.android.model.PrivateMessagePacket
import com.bitchat.android.nostr.NostrEmbeddedBitChat
import com.bitchat.android.nostr.NostrEvent
import com.bitchat.android.nostr.NostrFilter
import com.bitchat.android.nostr.NostrIdentity
import com.bitchat.android.nostr.NostrKind
import com.bitchat.android.nostr.NostrProtocol
import com.bitchat.android.protocol.BitchatPacket
import com.bitchat.android.protocol.MessageType
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** A location channel the user joined. Desktop has no GPS, so every channel is chosen by hand (teleported). */
data class SavedChannel(val geohash: String, val place: String? = null) {
    val level: GeohashChannelLevel? get() = GeohashChat.levelFor(geohash)
}

data class ChannelMessage(
    val id: String,
    val geohash: String,
    val pubkey: String,
    val nickname: String,
    val content: String,
    val timestamp: Long,
    val mine: Boolean,
    val teleported: Boolean,
)

enum class DeliveryState { SENDING, SENT, DELIVERED, READ }

data class DirectMessage(
    val id: String,
    val content: String,
    val timestamp: Long,
    val mine: Boolean,
    val state: DeliveryState = DeliveryState.SENT,
    val readReceiptSent: Boolean = false,
)

/** A geohash DM: the peer's per-channel Nostr key and the channel it came from, as on the phones. */
data class Conversation(
    val key: String,
    val pubkey: String,
    val geohash: String,
    val nickname: String,
    val messages: List<DirectMessage> = emptyList(),
    val unread: Int = 0,
) {
    val lastActivity: Long get() = messages.lastOrNull()?.timestamp ?: 0L
}

/**
 * Conversas and Canais over the internet, interoperable with Bitchat Android and iOS location channels:
 * a port of GeohashMessageHandler, NostrDirectMessageHandler and the geohash parts of NostrTransport and
 * NostrBackgroundRuntime, without Android services, the mesh or favorites.
 *
 * - Channel messages are kind 20000 events with `g`, `n` and `t=teleport` tags, signed by the per-geohash
 *   identity and sent to the 5 relays nearest the geohash; the channel is read from the same relays
 *   (last hour, 200 events) together with presence (kind 20001) to count people.
 * - Geohash DMs are NIP-17 gift wraps to the peer's per-geohash key whose content is `bitchat1:` and a
 *   NOISE_ENCRYPTED BitchatPacket without recipient, carrying a PrivateMessagePacket; delivered and read
 *   acks use the same envelope. They are read on every connected relay (last 48 h) and published to all.
 * - Joined channels, nickname, the device seed and the DMs are kept in one sealed file. Channel messages
 *   are not stored, as on the phones (they are ephemeral events).
 */
class GeohashChat(
    private val pool: RelayPool,
    private val relaysFor: (String) -> List<String>,
    private val defaultRelays: List<String>,
    private val store: SealedFile,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Stored(
        val seed: String? = null,
        val nickname: String? = null,
        val channels: List<SavedChannel>? = null,
        val selected: String? = null,
        val conversations: List<Conversation>? = null,
    )

    private val gson = Gson()
    private val mutex = Mutex()
    private val saveMutex = Mutex()
    private val pendingSaves = HashSet<Job>()
    private val saveQueued = AtomicBoolean(false)
    private val random = SecureRandom()
    /** Like the mesh peer ID the phones put in the embedded packet's sender field; new every run. */
    private val senderPeerID = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    private var identities: GeohashIdentities? = null
    private var seedHex: String? = null
    private val subscribedDms = HashSet<String>()

    private val _locked = MutableStateFlow(false)
    /** True when the saved file exists but cannot be opened (lost key, damage); only [eraseAll] unlocks. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private val _nickname = MutableStateFlow("")
    val nickname: StateFlow<String> = _nickname.asStateFlow()
    private val _channels = MutableStateFlow<List<SavedChannel>>(emptyList())
    val channels: StateFlow<List<SavedChannel>> = _channels.asStateFlow()
    private val _selected = MutableStateFlow<String?>(null)
    val selected: StateFlow<String?> = _selected.asStateFlow()
    private val _channelMessages = MutableStateFlow<Map<String, List<ChannelMessage>>>(emptyMap())
    val channelMessages: StateFlow<Map<String, List<ChannelMessage>>> = _channelMessages.asStateFlow()
    private val _people = MutableStateFlow<Map<String, Map<String, Long>>>(emptyMap())
    /** Per geohash: pubkey to last seen (ms), from chat and presence events. */
    val people: StateFlow<Map<String, Map<String, Long>>> = _people.asStateFlow()
    private val _nicknames = MutableStateFlow<Map<String, String>>(emptyMap())
    val nicknames: StateFlow<Map<String, String>> = _nicknames.asStateFlow()
    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    private val _viewing = MutableStateFlow<String?>(null)
    /** The conversation on screen; its incoming messages are acknowledged as read. */
    val viewing: StateFlow<String?> = _viewing.asStateFlow()

    val relayStatus get() = pool.status

    /** Loads the sealed state and, if anything was joined or talked to, goes online. */
    fun start() {
        val stored = try {
            store.read()?.let { gson.fromJson(String(it, Charsets.UTF_8), Stored::class.java) } ?: Stored()
        } catch (e: Exception) {
            Log.w(TAG, "Saved conversations cannot be opened")
            _locked.value = true
            return
        }
        val seed = stored.seed?.let(::hexToBytes)?.takeIf { it.size == 32 } ?: GeohashIdentities.newSeed()
        seedHex = seed.joinToString("") { "%02x".format(it) }
        identities = GeohashIdentities(seed)
        _nickname.value = stored.nickname?.takeIf { it.isNotBlank() } ?: "anon${1000 + random.nextInt(9000)}"
        _channels.value = stored.channels.orEmpty().filter { isValidGeohash(it.geohash) }
        _conversations.value = stored.conversations.orEmpty()
        if (stored.seed == null) save()
        _conversations.value.map { it.geohash }.distinct().forEach(::subscribeDms)
        stored.selected?.takeIf { geohash -> _channels.value.any { it.geohash == geohash } }?.let(::select)
    }

    fun identityFor(geohash: String): NostrIdentity? = identities?.forGeohash(geohash)

    fun setNickname(value: String) {
        val clean = value.trim().take(MAX_NICKNAME)
        if (clean.isEmpty() || _locked.value) return
        _nickname.value = clean
        save()
    }

    /** Joins (or re-opens) a channel and makes it the selected one. */
    fun join(geohash: String, place: String? = null): Boolean {
        val clean = geohash.trim().lowercase(Locale.ROOT)
        if (!isValidGeohash(clean) || _locked.value) return false
        val existing = _channels.value.firstOrNull { it.geohash == clean }
        if (existing == null || (place != null && existing.place == null)) {
            _channels.value = listOf(SavedChannel(clean, place ?: existing?.place)) + _channels.value.filter { it.geohash != clean }
        }
        select(clean)
        return true
    }

    fun leave(geohash: String) {
        _channels.value = _channels.value.filter { it.geohash != geohash }
        if (_selected.value == geohash) select(null) else save()
    }

    fun select(geohash: String?) {
        if (_locked.value) return
        val previous = _selected.value
        if (previous != null && previous != geohash) {
            pool.unsubscribe("geohash-$previous")
            pool.unsubscribe("presence-$previous")
        }
        _selected.value = geohash
        save()
        if (geohash == null) return
        val identity = identityFor(geohash) ?: return
        val relays = relaysFor(geohash).ifEmpty { defaultRelays }
        val hourAgo = now() - 3_600_000L
        pool.subscribe("geohash-$geohash", NostrFilter.geohashMessages(geohash, hourAgo, 200), relays) { onChannelEvent(it, geohash) }
        pool.subscribe("presence-$geohash", NostrFilter.geohashPresence(geohash, hourAgo, 200), relays) { onChannelEvent(it, geohash) }
        subscribeDms(geohash)
        Log.d(TAG, "Joined a channel as ${identity.publicKeyHex.take(8)}")
    }

    fun sendToChannel(text: String) {
        val geohash = _selected.value ?: return
        val content = text.trim()
        if (content.isEmpty() || _locked.value) return
        val identity = identityFor(geohash) ?: return
        val nickname = _nickname.value
        scope.launch {
            val event = NostrProtocol.createEphemeralGeohashEvent(content, geohash, identity, nickname, teleported = true)
            addChannelMessage(ChannelMessage(event.id, geohash, identity.publicKeyHex, nickname, content, now(), mine = true, teleported = true))
            pool.publish(event, relaysFor(geohash).ifEmpty { defaultRelays })
        }
    }

    /** Opens (creating if needed) the DM with a channel participant and returns its key. */
    fun openConversation(pubkey: String, geohash: String): String? {
        if (_locked.value || !isValidGeohash(geohash)) return null
        val lower = pubkey.lowercase(Locale.ROOT)
        val key = conversationKey(lower)
        synchronized(this) {
            if (_conversations.value.none { it.key == key }) {
                _conversations.value = listOf(Conversation(key, lower, geohash, _nicknames.value[lower] ?: "anon")) + _conversations.value
            }
        }
        save()
        subscribeDms(geohash)
        return key
    }

    /** Marks [key] as the conversation on screen (null when none) and acknowledges what it shows as read. */
    fun view(key: String?) {
        _viewing.value = key
        if (key == null) return
        updateConversation(key) { it.copy(unread = 0) }
        sendReadReceipts(key)
    }

    fun sendDirect(key: String, text: String) {
        val content = text.trim()
        val conversation = _conversations.value.firstOrNull { it.key == key } ?: return
        if (content.isEmpty() || _locked.value) return
        val identity = identityFor(conversation.geohash) ?: return
        val messageId = UUID.randomUUID().toString().uppercase(Locale.ROOT)
        updateConversation(key) { it.copy(messages = (it.messages + DirectMessage(messageId, content, now(), mine = true, state = DeliveryState.SENDING)).takeLast(MAX_DMS)) }
        scope.launch {
            val embedded = NostrEmbeddedBitChat.encodePMForNostrNoRecipient(content, messageId, senderPeerID) ?: return@launch
            NostrProtocol.createPrivateMessage(embedded, conversation.pubkey, identity).forEach { pool.publish(it, null) }
            setState(key, messageId, DeliveryState.SENT)
        }
    }

    fun deleteConversation(key: String) {
        synchronized(this) { _conversations.value = _conversations.value.filter { it.key != key } }
        if (_viewing.value == key) _viewing.value = null
        save()
    }

    /** Forgets every channel and DM and the device seed (new identities everywhere), and closes the relays. */
    fun eraseAll() {
        pool.close()
        runCatching { store.destroy() }.onFailure { Log.w(TAG, "Could not delete saved conversations: ${it.message}") }
        subscribedDms.clear()
        _channels.value = emptyList(); _selected.value = null; _conversations.value = emptyList()
        _channelMessages.value = emptyMap(); _people.value = emptyMap(); _nicknames.value = emptyMap(); _viewing.value = null
        _locked.value = false
        identities = null; seedHex = null
        start()
    }

    fun displayName(pubkey: String): String {
        val lower = pubkey.lowercase(Locale.ROOT)
        return "${_nicknames.value[lower] ?: "anon"}#${lower.takeLast(4)}"
    }

    /** People seen in the last 5 minutes, as Bitchat counts them. */
    fun activePeople(geohash: String): Int {
        val cutoff = now() - 5 * 60_000L
        return _people.value[geohash].orEmpty().count { it.value >= cutoff }
    }

    // MARK: - Incoming

    private fun onChannelEvent(event: NostrEvent, subscribedGeohash: String) {
        if (event.kind != NostrKind.EPHEMERAL_EVENT && event.kind != NostrKind.GEOHASH_PRESENCE) return
        val tagGeo = event.tags.firstOrNull { it.size >= 2 && it[0] == "g" }?.getOrNull(1)
        if (tagGeo == null || !tagGeo.equals(subscribedGeohash, true)) return
        if (!event.isValidSignature()) return
        val pubkey = event.pubkey.lowercase(Locale.ROOT)
        val seen = (event.createdAt * 1000L).coerceAtMost(now())
        synchronized(this) {
            val known = _people.value[subscribedGeohash].orEmpty()
            if (seen > (known[pubkey] ?: Long.MIN_VALUE)) _people.value = _people.value + (subscribedGeohash to (known + (pubkey to seen)))
        }
        event.tags.find { it.size >= 2 && it[0] == "n" }?.let { tag ->
            synchronized(this) { _nicknames.value = _nicknames.value + (pubkey to tag[1].take(MAX_NICKNAME)) }
            refreshNickname(pubkey, tag[1].take(MAX_NICKNAME))
        }
        if (event.kind == NostrKind.GEOHASH_PRESENCE) return
        if (identityFor(subscribedGeohash)?.publicKeyHex.equals(pubkey, true)) return
        val teleported = event.tags.any { it.size >= 2 && it[0] == "t" && it[1] == "teleport" }
        if (teleported && event.content.trim().isEmpty()) return
        addChannelMessage(ChannelMessage(event.id, subscribedGeohash, pubkey, _nicknames.value[pubkey] ?: "anon",
            event.content, event.createdAt * 1000L, mine = false, teleported = teleported))
    }

    private fun addChannelMessage(message: ChannelMessage) {
        synchronized(this) {
            val list = _channelMessages.value[message.geohash].orEmpty()
            if (list.any { it.id == message.id }) return
            _channelMessages.value = _channelMessages.value +
                (message.geohash to list.insertedByTime(message, ChannelMessage::timestamp).takeLast(MAX_CHANNEL_MESSAGES))
        }
    }

    private fun subscribeDms(geohash: String) {
        val identity = identityFor(geohash) ?: return
        if (!subscribedDms.add(geohash)) return
        pool.connect(defaultRelays)
        pool.subscribe("geo-dm-$geohash", NostrFilter.giftWrapsFor(identity.publicKeyHex, now() - 172_800_000L), null) {
            scope.launch { mutex.withLock { onGiftWrap(it, geohash, identity) } }
        }
    }

    private fun onGiftWrap(giftWrap: NostrEvent, geohash: String, identity: NostrIdentity) {
        if (now() / 1000 - giftWrap.createdAt > 173_700) return // 48 h + 15 min, as upstream
        val (content, rawSender, rumorTimestamp) = NostrProtocol.decryptPrivateMessage(giftWrap, identity) ?: return
        if (!content.startsWith("bitchat1:")) return
        val packet = base64UrlDecode(content.removePrefix("bitchat1:"))?.let(BitchatPacket::fromBinaryData) ?: return
        if (packet.type != MessageType.NOISE_ENCRYPTED.value) return
        val payload = NoisePayload.decode(packet.payload) ?: return
        val sender = rawSender.lowercase(Locale.ROOT)
        val key = conversationKey(sender)
        val timestamp = rumorTimestamp * 1000L
        when (payload.type) {
            NoisePayloadType.PRIVATE_MESSAGE -> {
                val pm = PrivateMessagePacket.decode(payload.data) ?: return
                // Favorites need the mesh's Noise keys; desktop has no mesh yet, so they are not shown as text.
                if (FavoriteControlMessage.parse(pm.content) != null) return
                if (_conversations.value.any { c -> c.key == key && c.messages.any { it.id == pm.messageID } }) return
                synchronized(this) {
                    if (_conversations.value.none { it.key == key }) {
                        _conversations.value = listOf(Conversation(key, sender, geohash, _nicknames.value[sender] ?: "anon")) + _conversations.value
                    }
                }
                val viewing = _viewing.value == key
                updateConversation(key) { c ->
                    c.copy(messages = c.messages.insertedByTime(DirectMessage(pm.messageID, pm.content, timestamp, mine = false,
                        state = DeliveryState.DELIVERED), DirectMessage::timestamp).takeLast(MAX_DMS), unread = if (viewing) 0 else c.unread + 1)
                }
                sendAck(NoisePayloadType.DELIVERED, pm.messageID, sender, identity)
                if (viewing) sendReadReceipts(key)
            }
            NoisePayloadType.DELIVERED -> setState(key, String(payload.data, Charsets.UTF_8), DeliveryState.DELIVERED)
            NoisePayloadType.READ_RECEIPT -> setState(key, String(payload.data, Charsets.UTF_8), DeliveryState.READ)
            else -> Unit // Files, verification and peer state need the mesh; they come with phase 4.
        }
    }

    private fun sendReadReceipts(key: String) {
        val conversation = _conversations.value.firstOrNull { it.key == key } ?: return
        val pending = conversation.messages.filter { !it.mine && !it.readReceiptSent }.map { it.id }.toSet()
        if (pending.isEmpty()) return
        val identity = identityFor(conversation.geohash) ?: return
        updateConversation(key) { c -> c.copy(messages = c.messages.map { if (it.id in pending) it.copy(readReceiptSent = true) else it }) }
        scope.launch {
            pending.forEach { id ->
                sendAck(NoisePayloadType.READ_RECEIPT, id, conversation.pubkey, identity)
                delay(READ_ACK_INTERVAL_MS) // ~3 per second, like the phones, to stay under relay rate limits
            }
        }
    }

    private fun sendAck(type: NoisePayloadType, messageId: String, recipient: String, identity: NostrIdentity) {
        scope.launch(Dispatchers.Default) {
            val embedded = NostrEmbeddedBitChat.encodeAckForNostrNoRecipient(type, messageId, senderPeerID) ?: return@launch
            NostrProtocol.createPrivateMessage(embedded, recipient, identity).forEach { pool.publish(it, null) }
        }
    }

    private fun setState(key: String, messageId: String, state: DeliveryState) = updateConversation(key) { c ->
        c.copy(messages = c.messages.map { if (it.id == messageId && it.mine && it.state < state) it.copy(state = state) else it })
    }

    private fun refreshNickname(pubkey: String, nickname: String) {
        if (_conversations.value.any { it.pubkey == pubkey && it.nickname != nickname }) {
            _conversations.value = _conversations.value.map { if (it.pubkey == pubkey) it.copy(nickname = nickname) else it }
            save()
        }
    }

    private fun updateConversation(key: String, change: (Conversation) -> Conversation) {
        synchronized(this) {
            val before = _conversations.value
            val after = before.map { if (it.key == key) change(it) else it }
            if (after == before) return
            _conversations.value = after.sortedByDescending { it.lastActivity }
        }
        save()
    }

    /**
     * Saves in the background. While a save is queued, further changes ride on it: it waits [SAVE_COALESCE_MS], then
     * seals the state as it is then, so a burst (the last 48 hours of DMs from several relays) is one write.
     */
    private fun save() {
        if (_locked.value || seedHex == null) return
        if (!saveQueued.compareAndSet(false, true)) return
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            delay(SAVE_COALESCE_MS)
            saveMutex.withLock {
                // Changes from here on queue another save; this one writes everything up to now.
                saveQueued.set(false)
                if (_locked.value || seedHex == null) return@withLock
                val stored = Stored(seedHex, _nickname.value, _channels.value, _selected.value, _conversations.value)
                runCatching { store.write(gson.toJson(stored).toByteArray(Charsets.UTF_8)) }
                    .onFailure { Log.w(TAG, "Could not save conversations: ${it.message}") }
            }
        }
        synchronized(pendingSaves) { pendingSaves.add(job) }
        job.invokeOnCompletion { synchronized(pendingSaves) { pendingSaves.remove(job) } }
        job.start()
    }

    /** Waits for pending saves; for tests and for closing the app. */
    suspend fun flush() {
        while (true) {
            val jobs = synchronized(pendingSaves) { pendingSaves.toList() }
            if (jobs.isEmpty()) return
            jobs.joinAll()
        }
    }

    companion object {
        private const val TAG = "GeohashChat"
        private const val MAX_CHANNEL_MESSAGES = 300
        private const val SAVE_COALESCE_MS = 250L
        private const val MAX_DMS = 1000
        private const val MAX_NICKNAME = 32
        private const val READ_ACK_INTERVAL_MS = 350L
        private val GEOHASH = Regex("^[0123456789bcdefghjkmnpqrstuvwxyz]+$")

        fun levelFor(geohash: String): GeohashChannelLevel? = GeohashChannelLevel.entries.firstOrNull { it.precision == geohash.length }

        fun isValidGeohash(geohash: String): Boolean = GEOHASH.matches(geohash) && levelFor(geohash) != null

        /**
         * The channel for what the user typed: a geohash as the phones show it ("#6gyf4b" or "6gyf4b"),
         * or coordinates cut to [level]: "-23.56, -46.69", "-23.56 -46.69" or "-23,56; -46,69".
         * Null when it is neither.
         */
        fun channelFor(input: String, level: GeohashChannelLevel): String? {
            val text = input.trim()
            val geohash = text.removePrefix("#").lowercase(Locale.ROOT)
            if (isValidGeohash(geohash)) return geohash
            val parts = if (';' in text) text.split(';').map { it.trim().replace(',', '.') }
                        else text.split(Regex("[,\\s]+")).filter { it.isNotEmpty() }
            if (parts.size != 2) return null
            val lat = parts[0].toDoubleOrNull() ?: return null
            val lon = parts[1].toDoubleOrNull() ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return Geohash.encode(lat, lon, level.precision)
        }

        /** Same conversation key as Bitchat Android for a geohash DM peer. */
        fun conversationKey(pubkey: String): String = "nostr_${pubkey.lowercase(Locale.ROOT).take(16)}"

        private fun base64UrlDecode(input: String): ByteArray? = try {
            java.util.Base64.getUrlDecoder().decode(input.trimEnd('=').let { it + "=".repeat((4 - it.length % 4) % 4) })
        } catch (e: IllegalArgumentException) { null }

        private fun hexToBytes(hex: String): ByteArray? =
            if (hex.length % 2 != 0) null else runCatching { hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
    }
}

/** Inserts into a list already in time order (most items arrive in order), instead of sorting the whole list again. */
internal fun <T> List<T>.insertedByTime(item: T, time: (T) -> Long): List<T> {
    var index = size
    while (index > 0 && time(this[index - 1]) > time(item)) index--
    return ArrayList<T>(size + 1).also { it.addAll(subList(0, index)); it.add(item); it.addAll(subList(index, size)) }
}
