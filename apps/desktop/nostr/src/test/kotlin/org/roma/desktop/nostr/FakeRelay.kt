// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import com.bitchat.android.nostr.NostrEvent
import com.bitchat.android.nostr.NostrFilter
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** A tiny in-memory Nostr relay (NIP-01 REQ, EVENT, CLOSE) on a local port, for end-to-end tests. */
class FakeRelay : AutoCloseable {
    private class Client(val socket: WebSocket) {
        val subscriptions = ConcurrentHashMap<String, NostrFilter>()
    }

    private val server = MockWebServer()
    private val clients = CopyOnWriteArrayList<Client>()
    val events = CopyOnWriteArrayList<NostrEvent>()
    val requests = CopyOnWriteArrayList<String>()
    @Volatile var acceptConnections = true

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (acceptConnections) MockResponse.Builder().webSocketUpgrade(Listener()).build()
                else MockResponse.Builder().code(503).build()
        }
        server.start()
    }

    val url: String get() = "ws://${server.hostName}:${server.port}"

    val connections: Int get() = clients.size

    /** Drops every open connection, as a relay restart would. */
    fun disconnectAll() {
        clients.forEach { it.socket.close(1001, "restart") }
        clients.clear()
    }

    override fun close() {
        disconnectAll()
        server.close()
    }

    private inner class Listener : WebSocketListener() {
        private var client: Client? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            client = Client(webSocket).also(clients::add)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            requests += text
            val client = client ?: return
            val array = JsonParser.parseString(text).asJsonArray
            when (array[0].asString) {
                "EVENT" -> {
                    val event = NostrEvent.fromJsonString(array[1].toString())
                    if (event == null || !event.isValidSignature()) {
                        webSocket.send("""["OK","${event?.id ?: ""}",false,"invalid: bad signature"]""")
                        return
                    }
                    if (events.none { it.id == event.id }) {
                        events += event
                        clients.forEach { other ->
                            other.subscriptions.forEach { (id, filter) ->
                                if (filter.matches(event)) other.socket.send(eventMessage(id, event))
                            }
                        }
                    }
                    webSocket.send("""["OK","${event.id}",true,""]""")
                }
                "REQ" -> {
                    val id = array[1].asString
                    val filter = parseFilter(array[2].asJsonObject)
                    client.subscriptions[id] = filter
                    events.filter(filter::matches).takeLast(filter.limit ?: Int.MAX_VALUE)
                        .forEach { webSocket.send(eventMessage(id, it)) }
                    webSocket.send("""["EOSE","$id"]""")
                }
                "CLOSE" -> client.subscriptions.remove(array[1].asString)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            client?.let(clients::remove)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            client?.let(clients::remove)
        }
    }

    companion object {
        fun eventMessage(subscriptionId: String, event: NostrEvent): String {
            val array = JsonArray()
            array.add("EVENT")
            array.add(subscriptionId)
            array.add(JsonParser.parseString(event.toJsonString()))
            return array.toString()
        }

        fun parseFilter(json: JsonObject): NostrFilter {
            val builder = NostrFilter.Builder()
            json.getAsJsonArray("ids")?.let { a -> builder.ids(*a.map { it.asString }.toTypedArray()) }
            json.getAsJsonArray("authors")?.let { a -> builder.authors(*a.map { it.asString }.toTypedArray()) }
            json.getAsJsonArray("kinds")?.let { a -> builder.kinds(*a.map { it.asInt }.toIntArray()) }
            json.get("since")?.let { builder.since(it.asLong * 1000) }
            json.get("until")?.let { builder.until(it.asLong * 1000) }
            json.get("limit")?.let { builder.limit(it.asInt) }
            json.entrySet().filter { it.key.startsWith("#") }.forEach { (key, values) ->
                builder.tag(key.removePrefix("#"), *values.asJsonArray.map { it.asString }.toTypedArray())
            }
            return builder.build()
        }
    }
}
