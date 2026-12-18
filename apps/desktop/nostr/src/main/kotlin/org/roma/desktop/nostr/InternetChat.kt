// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The internet side of Conversas and Canais as the app uses it: one relay pool, the pinned relay list
 * and the sealed state file. Nothing connects until a channel is opened or a conversation exists.
 */
class InternetChat private constructor(
    val chat: GeohashChat,
    private val pool: RelayPool,
    private val scope: CoroutineScope,
    private val client: OkHttpClient,
) {
    /** Saves what is pending (for up to two seconds) and closes every relay connection. */
    fun close() {
        runBlocking { withTimeoutOrNull(2_000) { chat.flush() } }
        pool.close()
        scope.cancel()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    companion object {
        fun create(stateFile: File, sealer: Sealer): InternetChat {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            // Bitchat's websocket timeouts (10 s to connect, no read timeout), plus pings to notice dropped links.
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .pingInterval(30, TimeUnit.SECONDS)
                .build()
            val pool = RelayPool(client, scope)
            val directory = RelayDirectory.bundled()
            val chat = GeohashChat(pool, { directory.closest(it, 5) }, RelayDirectory.DEFAULT_RELAYS,
                SealedFile(stateFile, sealer, "nostr"), scope)
            chat.start()
            return InternetChat(chat, pool, scope, client)
        }
    }
}
