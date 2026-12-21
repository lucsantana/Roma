// SPDX-License-Identifier: GPL-3.0-or-later
package com.bitchat.android.services

import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Desktop port of Bitchat Android's AppStateStore: the process-wide state that the unchanged mesh engine
 * (MeshCore, LiveVoiceManager, favorites) writes and the UI reads. Same members, rules and limits as
 * upstream for what the engine calls; the Android SQLite conversation repository is not ported, so
 * private conversations live in memory until desktop adds its own sealed history.
 */
object AppStateStore {
    const val MAX_PUBLIC_TIMELINE_MESSAGES = 1_000

    private val lock = Any()
    private val seenMessageIds = mutableSetOf<String>()
    private val seenPublicMessageKeys = mutableSetOf<String>()
    private val peerIdsByTransport = mutableMapOf<String, Set<String>>()
    private val directPeerIdsByTransport = mutableMapOf<String, Set<String>>()

    private val _directPeers = MutableStateFlow<Set<String>>(emptySet())
    val directPeers: StateFlow<Set<String>> = _directPeers.asStateFlow()

    private val _peers = MutableStateFlow<List<String>>(emptyList())
    val peers: StateFlow<List<String>> = _peers.asStateFlow()

    private val _publicMessages = MutableStateFlow<List<BitchatMessage>>(emptyList())
    val publicMessages: StateFlow<List<BitchatMessage>> = _publicMessages.asStateFlow()

    private val _privateMessages = MutableStateFlow<Map<String, List<BitchatMessage>>>(emptyMap())
    val privateMessages: StateFlow<Map<String, List<BitchatMessage>>> = _privateMessages.asStateFlow()

    private val _readPrivateMessageIDs = MutableStateFlow<Set<String>>(emptySet())
    val readPrivateMessageIDs: StateFlow<Set<String>> = _readPrivateMessageIDs.asStateFlow()

    private val _unreadPrivateMessageCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadPrivateMessageCounts: StateFlow<Map<String, Int>> = _unreadPrivateMessageCounts.asStateFlow()

    private val _nickname = MutableStateFlow("")
    val nickname: StateFlow<String> = _nickname.asStateFlow()

    private val _selectedPrivateChatPeer = MutableStateFlow<String?>(null)
    val selectedPrivateChatPeer: StateFlow<String?> = _selectedPrivateChatPeer.asStateFlow()

    fun setNickname(value: String) {
        _nickname.value = value
    }

    fun setSelectedPrivateChatPeer(peerID: String?) {
        _selectedPrivateChatPeer.value = peerID
    }

    fun setPeers(ids: List<String>) {
        synchronized(lock) { _peers.value = ids.distinct() }
    }

    fun setTransportPeers(transportId: String, ids: List<String>) {
        synchronized(lock) {
            peerIdsByTransport[transportId] = ids.toSet()
            _peers.value = peerIdsByTransport.values.asSequence().flatten().distinct().toList()
        }
    }

    fun clearTransportPeers(transportId: String) {
        synchronized(lock) {
            peerIdsByTransport.remove(transportId)
            _peers.value = peerIdsByTransport.values.asSequence().flatten().distinct().toList()
        }
    }

    /** Direct (single-hop) peers per transport; [getDirectPeers] is their union, gossiped by every transport. */
    fun setTransportDirectPeers(transportId: String, ids: Collection<String>) {
        synchronized(lock) {
            directPeerIdsByTransport[transportId] = ids.toSet()
            _directPeers.value = directPeerIdsByTransport.values.flatten().toSet()
        }
    }

    fun clearTransportDirectPeers(transportId: String) {
        synchronized(lock) {
            directPeerIdsByTransport.remove(transportId)
            _directPeers.value = directPeerIdsByTransport.values.flatten().toSet()
        }
    }

    fun getDirectPeers(): Set<String> = _directPeers.value

    fun addPublicMessage(msg: BitchatMessage) {
        synchronized(lock) {
            val key = publicMessageKey(msg)
            if (msg.id in seenMessageIds || key in seenPublicMessageKeys) return
            seenMessageIds.add(msg.id)
            seenPublicMessageKeys.add(key)
            appendToPublicTimeline(msg)
        }
    }

    /** Replace a live media row by ID, or append it if the row was not admitted yet. */
    fun upsertPublicMessage(msg: BitchatMessage) {
        synchronized(lock) {
            val index = _publicMessages.value.indexOfFirst { it.id == msg.id }
            if (index >= 0) {
                _publicMessages.value = _publicMessages.value.toMutableList().also { it[index] = msg }
            } else {
                seenMessageIds.add(msg.id)
                seenPublicMessageKeys.add(publicMessageKey(msg))
                appendToPublicTimeline(msg)
            }
        }
    }

    fun removePublicMessage(messageID: String) {
        synchronized(lock) {
            val existing = _publicMessages.value.firstOrNull { it.id == messageID } ?: return
            _publicMessages.value = _publicMessages.value.filterNot { it.id == messageID }
            seenMessageIds.remove(messageID)
            seenPublicMessageKeys.remove(publicMessageKey(existing))
        }
    }

    fun addPrivateMessage(peerID: String, msg: BitchatMessage, forceRead: Boolean = false): Boolean {
        synchronized(lock) {
            if (msg.id in seenMessageIds) return false
            seenMessageIds.add(msg.id)
            PrivateMessageArrivalOrder.record(msg.id)
            val conversationID = ContactDirectory.canonicalConversationId(peerID)
            val map = _privateMessages.value.toMutableMap()
            map[conversationID] = map[conversationID].orEmpty() + msg
            _privateMessages.value = ContactDirectory.canonicalizePrivateChats(map)
            val isRead = forceRead || msg.sender == "system" || msg.sender == _nickname.value ||
                _selectedPrivateChatPeer.value?.let(ContactDirectory::canonicalConversationId)
                    ?.equals(conversationID, ignoreCase = true) == true
            if (isRead) {
                _readPrivateMessageIDs.value = _readPrivateMessageIDs.value + msg.id
            } else {
                val counts = _unreadPrivateMessageCounts.value.toMutableMap()
                counts[conversationID] = (counts[conversationID] ?: 0) + 1
                _unreadPrivateMessageCounts.value = counts
            }
            return true
        }
    }

    /** Replace-or-append used by a live voice row as its partial file becomes final media. */
    fun upsertPrivateMessage(peerID: String, msg: BitchatMessage, forceRead: Boolean = false) {
        synchronized(lock) {
            val canonicalID = ContactDirectory.canonicalConversationId(peerID)
            val map = _privateMessages.value.toMutableMap()
            val key = map.keys.firstOrNull { ContactDirectory.canonicalConversationId(it).equals(canonicalID, ignoreCase = true) }
                ?: canonicalID
            val messages = map[key].orEmpty().toMutableList()
            val index = messages.indexOfFirst { it.id == msg.id }
            if (index >= 0) messages[index] = msg else { messages += msg; seenMessageIds.add(msg.id) }
            map[key] = messages
            _privateMessages.value = ContactDirectory.canonicalizePrivateChats(map)
            if (forceRead) _readPrivateMessageIDs.value = _readPrivateMessageIDs.value + msg.id
        }
    }

    /** Never downgrades a status (Read stays Read); Failed replaces anything short of Delivered. */
    fun updatePrivateMessageStatus(messageID: String, status: DeliveryStatus) {
        synchronized(lock) {
            var changed = false
            val map = _privateMessages.value.mapValues { (_, list) ->
                list.map { message ->
                    val current = message.deliveryStatus
                    val mayReplace = message.id == messageID && when {
                        status is DeliveryStatus.Failed -> current !is DeliveryStatus.Delivered && current !is DeliveryStatus.Read
                        current is DeliveryStatus.Failed -> true
                        else -> statusPriority(status) >= statusPriority(current)
                    }
                    if (mayReplace) { changed = true; message.copy(deliveryStatus = status) } else message
                }
            }
            if (changed) _privateMessages.value = map
        }
    }

    fun markPrivateMessageRead(messageID: String) {
        synchronized(lock) {
            if (messageID in _readPrivateMessageIDs.value) return
            _readPrivateMessageIDs.value = _readPrivateMessageIDs.value + messageID
            val conversationID = _privateMessages.value.entries
                .firstOrNull { (_, list) -> list.any { it.id == messageID } }?.key ?: return
            val counts = _unreadPrivateMessageCounts.value.toMutableMap()
            val remaining = ((counts[conversationID] ?: 0) - 1).coerceAtLeast(0)
            if (remaining == 0) counts.remove(conversationID) else counts[conversationID] = remaining
            _unreadPrivateMessageCounts.value = counts
        }
    }

    fun removePrivateMessage(messageID: String) {
        synchronized(lock) {
            if (_privateMessages.value.values.none { list -> list.any { it.id == messageID } }) return
            _privateMessages.value = _privateMessages.value
                .mapValues { (_, list) -> list.filterNot { it.id == messageID } }
                .filterValues { it.isNotEmpty() }
            _readPrivateMessageIDs.value = _readPrivateMessageIDs.value - messageID
        }
    }

    fun canonicalizePrivateChats() {
        synchronized(lock) { _privateMessages.value = ContactDirectory.canonicalizePrivateChats(_privateMessages.value) }
    }

    /** Panic erase and tests: forget every message and peer. */
    fun clear() {
        synchronized(lock) {
            seenMessageIds.clear(); seenPublicMessageKeys.clear(); peerIdsByTransport.clear(); directPeerIdsByTransport.clear()
            _peers.value = emptyList(); _directPeers.value = emptySet(); _publicMessages.value = emptyList()
            _privateMessages.value = emptyMap(); _readPrivateMessageIDs.value = emptySet(); _unreadPrivateMessageCounts.value = emptyMap()
            _selectedPrivateChatPeer.value = null
        }
    }

    private fun appendToPublicTimeline(message: BitchatMessage) {
        _publicMessages.value = (_publicMessages.value + message).takeLast(MAX_PUBLIC_TIMELINE_MESSAGES)
    }

    private fun publicMessageKey(msg: BitchatMessage): String =
        listOf(msg.senderPeerID ?: msg.sender, msg.timestamp.time.toString(), msg.type.name, msg.channel ?: "", msg.content)
            .joinToString("\u001F")

    private fun statusPriority(status: DeliveryStatus?): Int = when (status) {
        null -> 0
        is DeliveryStatus.Sending -> 1
        is DeliveryStatus.Sent -> 2
        is DeliveryStatus.PartiallyDelivered -> 3
        is DeliveryStatus.Delivered -> 4
        is DeliveryStatus.Read -> 5
        is DeliveryStatus.Failed -> 0
    }
}
