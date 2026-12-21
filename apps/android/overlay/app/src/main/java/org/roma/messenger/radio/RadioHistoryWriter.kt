// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Saves radio history off the UI thread. A burst of changes (a node list, ACKs, a busy channel) collapses into
 * one write of the newest history per radio, instead of sealing and rewriting the whole file for each change.
 * All writes, [saveThen] and [erase] run in order on [io], a single-thread executor the writer owns.
 */
class RadioHistoryWriter(
    private val archive: RadioArchive,
    private val io: ExecutorService,
    private val onFailure: (Exception) -> Unit,
) {
    private val pending = ConcurrentHashMap<String, List<RadioMessage>>()
    private val scheduled = AtomicBoolean(false)
    private val written = ConcurrentHashMap<String, Boolean>()

    fun save(key: String, messages: List<RadioMessage>) {
        pending[key] = messages
        if (scheduled.compareAndSet(false, true)) io.execute(::flush)
    }

    /**
     * Saves on [io] and then reports, still on [io], whether this radio's newest history was written: a send must
     * be in the history before it reaches the radio.
     */
    fun saveThen(key: String, messages: List<RadioMessage>, then: (Boolean) -> Unit) {
        pending[key] = messages
        io.execute { flush(); then(written[key] ?: false) }
    }

    /** Waits for queued writes; for closing and tests. */
    fun drain() { io.submit(::flush).get() }

    /** Drops queued writes and erases every radio's history, in order after any write already running. */
    fun erase(): Boolean {
        pending.clear()
        return io.submit<Boolean> { pending.clear(); written.clear(); archive.erase() }.get()
    }

    private fun flush() {
        scheduled.set(false)
        for (key in pending.keys.toList()) {
            val messages = pending.remove(key) ?: continue
            written[key] = try { archive.save(key, messages); true } catch (e: Exception) { onFailure(e); false }
        }
    }
}
