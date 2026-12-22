// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import com.bitchat.android.services.ConversationStorageCipher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The shared sealed radio history and its writer, independent of Android or desktop storage. */
// Robolectric only provides org.json on Android; desktop drops the runner because it has the real library.
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], manifest=Config.NONE)
class RadioHistoryTest {
    private class CountingCipher : ConversationStorageCipher {
        val encrypted = AtomicInteger()
        var destroyed = false
        var failing = false
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
            check(!failing) { "disk full" }
            encrypted.incrementAndGet(); return plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        }
        override fun decrypt(envelope: ByteArray, associatedData: ByteArray) = envelope.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun destroyKey() { destroyed = true }
    }

    private val dir = Files.createTempDirectory("roma-radio-history").toFile()
    private val cipher = CountingCipher()
    private val archive = RadioArchive(dir, cipher)
    private val io = Executors.newSingleThreadExecutor()

    @After fun tearDown() { io.shutdownNow(); dir.deleteRecursively() }

    private fun message(i: Int, status: String = "Recebido") = RadioMessage("m$i", i, 2, 1, 0, "texto $i", i.toLong(), false, status, true)

    @Test fun historyIsSealedAndSendingBecomesUnknownOnLoad() {
        archive.save("usb", listOf(message(1), message(2, RadioProtocol.SENDING)))
        assertTrue(dir.listFiles()!!.single().readBytes().none { it == 't'.code.toByte() })
        val loaded = archive.load("usb")
        assertEquals("Resultado desconhecido", loaded.last().status)
        assertEquals(emptyList<RadioMessage>(), archive.load("other"))
    }

    @Test fun legacyPlainJsonDecodes() {
        val json = """[{"id":"a","packet":4,"from":2,"to":-1,"channel":0,"text":"oi","time":1,"outgoing":false,"status":"x","unread":true}]"""
        assertEquals("c:0", archive.decode(json).single().thread)
        assertEquals(archive.decode(archive.encode(listOf(message(3)))), listOf(message(3)))
    }

    @Test fun burstsCollapseIntoOneWriteOfTheNewestHistory() {
        val gate = CountDownLatch(1)
        io.execute { gate.await() }
        val failures = AtomicInteger()
        val writer = RadioHistoryWriter(archive, io) { failures.incrementAndGet() }
        val history = (1..200).map { message(it) }
        for (n in 1..200) writer.save("usb", history.take(n))
        gate.countDown()
        writer.drain()
        assertEquals(1, cipher.encrypted.get())
        assertEquals(200, archive.load("usb").size)
        assertEquals(0, failures.get())
    }

    @Test fun saveThenReportsTheWriteAndEraseDropsQueuedWrites() {
        val failures = AtomicInteger()
        val writer = RadioHistoryWriter(archive, io) { failures.incrementAndGet() }
        val done = CountDownLatch(1)
        var written = false
        writer.saveThen("tcp", listOf(message(1))) { written = it; done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS)); assertTrue(written)
        cipher.failing = true
        val failed = CountDownLatch(1)
        writer.saveThen("tcp", listOf(message(1), message(2))) { written = it; failed.countDown() }
        assertTrue(failed.await(5, TimeUnit.SECONDS)); assertFalse(written)
        assertEquals(1, failures.get())
        assertEquals(1, archive.load("tcp").size)
        cipher.failing = false
        val gate = CountDownLatch(1)
        io.execute { gate.await(5, TimeUnit.SECONDS) }
        writer.save("tcp", listOf(message(9)))
        gate.countDown()
        assertTrue(writer.erase())
        assertTrue(cipher.destroyed)
        writer.drain()
        assertFalse(dir.exists() && dir.listFiles()!!.isNotEmpty())
    }
}
