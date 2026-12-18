// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import android.util.Log
import com.bitchat.android.nostr.NostrEvent
import com.bitchat.android.nostr.NostrEventDeduplicator
import com.bitchat.android.nostr.NostrFilter
import com.bitchat.android.nostr.NostrRequest
import com.bitchat.android.nostr.NostrResponse
import com.bitchat.android.util.AppConstants
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.math.min
import kotlin.math.pow

/**
 * Desktop port of the parts of Bitchat's NostrRelayManager that Roma uses, with OkHttp WebSockets
 * and no Tor (decision 2026-12-17):
 * - relays are connected on demand and reconnected forever with the same backoff (1 s doubling to 5 min);
 * - a subscription goes to the relays it names, or to every connected relay (and each one that connects
 *   later) when it names none, and is sent again after every reconnect;
 * - events are published to the named relays, or to every relay in use, and wait in a small outbox
 *   for a relay that is still connecting;
 * - incoming events are checked against their subscription's filter on the client and handed on once,
 *   whichever relay delivered them first.
 */
class RelayPool(private val client: OkHttpClient, private val scope: CoroutineScope) {
    enum class State { CONNECTING, CONNECTED, WAITING }
    data class RelayStatus(val url: String, val state: State, val error: String? = null)

    private class Subscription(val id: String, val filter: NostrFilter, val relays: Set<String>?, val handler: (NostrEvent) -> Unit)

    private val lock = Any()
    private val wanted = LinkedHashSet<String>()
    private val open = HashMap<String, WebSocket>()
    private val connecting = HashMap<String, WebSocket>()
    private val attempts = HashMap<String, Int>()
    private val retries = HashMap<String, Job>()
    private val subscriptions = LinkedHashMap<String, Subscription>()
    private val outbox = HashMap<String, ArrayDeque<String>>()
    private val deduplicator = NostrEventDeduplicator()
    private val _status = MutableStateFlow<Map<String, RelayStatus>>(emptyMap())
    val status: StateFlow<Map<String, RelayStatus>> = _status.asStateFlow()

    val connectedCount: Int get() = synchronized(lock) { open.size }

    fun connect(urls: Collection<String>) {
        val added = synchronized(lock) { urls.map(::normalize).filter { it.isNotEmpty() && wanted.add(it) } }
        added.forEach(::openSocket)
    }

    fun subscribe(id: String, filter: NostrFilter, relays: Collection<String>? = null, handler: (NostrEvent) -> Unit) {
        val targets = relays?.map(::normalize)?.toSet()
        targets?.let(::connect)
        val message = wire(NostrRequest.Subscribe(id, listOf(filter)))
        val sockets = synchronized(lock) {
            val previous = subscriptions.put(id, Subscription(id, filter, targets, handler))
            // Replacing a subscription on a relay it no longer targets: close it there.
            previous?.relays?.minus(targets ?: emptySet())?.mapNotNull { open[it] }
                ?.forEach { it.send(wire(NostrRequest.Close(id))) }
            open.filterKeys { targets == null || it in targets }.values.toList()
        }
        sockets.forEach { it.send(message) }
    }

    fun unsubscribe(id: String) {
        val sockets = synchronized(lock) {
            val removed = subscriptions.remove(id) ?: return
            open.filterKeys { removed.relays == null || it in removed.relays }.values.toList()
        }
        val message = wire(NostrRequest.Close(id))
        sockets.forEach { it.send(message) }
    }

    /** Publishes to [relays], or to every relay in use when null. Returns how many relays got it now. */
    fun publish(event: NostrEvent, relays: Collection<String>? = null): Int {
        relays?.let(::connect)
        val message = wire(NostrRequest.Event(event))
        val sent = synchronized(lock) {
            val targets = relays?.map(::normalize)?.toSet() ?: wanted.toSet()
            targets.mapNotNull { url ->
                val socket = open[url]
                if (socket == null) {
                    val queue = outbox.getOrPut(url) { ArrayDeque() }
                    if (queue.size >= OUTBOX_LIMIT) queue.removeFirst()
                    queue.addLast(message)
                }
                socket
            }
        }
        return sent.count { it.send(message) }
    }

    fun close() {
        val sockets = synchronized(lock) {
            wanted.clear(); subscriptions.clear(); outbox.clear(); attempts.clear()
            retries.values.forEach { it.cancel() }; retries.clear()
            (open.values + connecting.values).also { open.clear(); connecting.clear() }
        }
        sockets.forEach { it.close(1000, null) }
        _status.value = emptyMap()
    }

    private fun openSocket(url: String) {
        val request = try { Request.Builder().url(url).build() } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Skipping invalid relay address")
            synchronized(lock) { wanted.remove(url) }
            return
        }
        synchronized(lock) {
            if (url !in wanted || url in open || url in connecting) return
            setStatus(url, State.CONNECTING)
            connecting[url] = client.newWebSocket(request, Listener(url))
        }
    }

    private inner class Listener(private val url: String) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val (requests, queued) = synchronized(lock) {
                if (connecting[url] !== webSocket || url !in wanted) { webSocket.close(1000, null); return }
                connecting.remove(url)
                open[url] = webSocket
                attempts.remove(url)
                setStatus(url, State.CONNECTED)
                subscriptions.values.filter { it.relays == null || url in it.relays }
                    .map { wire(NostrRequest.Subscribe(it.id, listOf(it.filter))) } to
                    (outbox.remove(url)?.toList() ?: emptyList())
            }
            requests.forEach { webSocket.send(it) }
            queued.forEach { webSocket.send(it) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, "closed ($code)")

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            lost(webSocket, t.message ?: t.javaClass.simpleName)

        private fun lost(webSocket: WebSocket, error: String) {
            val attempt = synchronized(lock) {
                val current = open[url] === webSocket || connecting[url] === webSocket
                if (!current) return
                open.remove(url); connecting.remove(url)
                if (url !in wanted) return
                val next = min((attempts[url] ?: 0) + 1, AppConstants.Nostr.MAX_RECONNECT_ATTEMPTS)
                attempts[url] = next
                setStatus(url, State.WAITING, error)
                next
            }
            val wait = backoffMs(attempt)
            val job = scope.launch {
                delay(wait)
                synchronized(lock) { retries.remove(url) }
                openSocket(url)
            }
            synchronized(lock) { retries.put(url, job)?.cancel() }
        }
    }

    private fun handle(text: String) {
        val response = try {
            val json = JsonParser.parseString(text)
            if (!json.isJsonArray) return
            NostrResponse.fromJsonArray(json.asJsonArray)
        } catch (e: Exception) {
            return
        }
        when (response) {
            is NostrResponse.Event -> {
                val subscription = synchronized(lock) { subscriptions[response.subscriptionId] } ?: return
                // Client-side filter enforcement, as upstream: a relay may send more than was asked for.
                if (!runCatching { subscription.filter.matches(response.event) }.getOrDefault(true)) return
                deduplicator.processEvent(response.event) { event -> scope.launch { subscription.handler(event) } }
            }
            is NostrResponse.Ok -> if (!response.accepted) Log.w(TAG, "Relay rejected an event: ${response.message ?: "no reason"}")
            else -> Unit
        }
    }

    private fun setStatus(url: String, state: State, error: String? = null) {
        _status.value = _status.value + (url to RelayStatus(url, state, error))
    }

    companion object {
        private const val TAG = "RelayPool"
        private const val OUTBOX_LIMIT = 100

        fun backoffMs(attempt: Int): Long {
            val exponential = AppConstants.Nostr.INITIAL_BACKOFF_INTERVAL_MS *
                AppConstants.Nostr.BACKOFF_MULTIPLIER.pow(attempt.coerceAtLeast(1) - 1.0)
            return min(exponential, AppConstants.Nostr.MAX_BACKOFF_INTERVAL_MS.toDouble()).toLong()
        }

        private val gson by lazy { NostrRequest.createGson() }

        /** Serialized as upstream does (declared type, so the REQ/EVENT/CLOSE array serializer applies). */
        fun wire(request: NostrRequest): String = gson.toJson(request, NostrRequest::class.java)

        fun normalize(url: String): String = url.trim().trimEnd('/').let { if (it.isEmpty() || "://" in it) it else "wss://$it" }
    }
}
