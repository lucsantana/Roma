// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import com.bitchat.android.services.ConversationStorageCipher
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], manifest=Config.NONE)
class AudioArchiveTest {
    private lateinit var root: File
    private val cipher = TestCipher()
    @Before fun setup() { root=Files.createTempDirectory("roma-audio-test").toFile(); AudioArchive.resume() }
    @After fun cleanup() { root.deleteRecursively(); AudioArchive.resume() }
    private fun archive() = AudioArchive(root, {cipher}) {cipher.available}
    @Test fun sequenceRecoversUncertainPartAndRetainsOriginalNumbering() {
        val archive = archive()
        val epoch = archive.epoch
        archive.settings(epoch)
        val entry = AudioEntry(outgoing = true, encrypted = false, text = "1/2 sintético", state = "Transmitindo")
        archive.saveSequence(AudioSequence(listOf("1/2 sintético", "2/2 restante"), 1, null, entry), "open", epoch)
        val restored = requireNotNull(archive.sequence("open", epoch))
        assertEquals("2/2 restante", restored.parts[restored.next])
        assertNull(restored.inFlight)
        val page = archive.page("open", null, epoch)
        assertEquals(entry.id, page.single().id)
        assertEquals("Resultado desconhecido — envio interrompido", page.single().state)
        val second = AudioEntry(outgoing = true, encrypted = false, text = "2/2 restante", state = "Transmitindo")
        val reserved = restored.copy(next = 2, inFlight = second)
        archive.reserveSequence(restored, reserved, "open", epoch)
        assertThrows(IllegalStateException::class.java) { archive.reserveSequence(restored, reserved, "open", epoch) }
        archive.finishSequence(reserved, "open", second.copy(state = "Transmitida"), epoch)
        assertNull(archive.sequence("open", epoch))
        assertEquals(2, archive.page("open", null, epoch).size)
    }

    @Test fun idleDeadlineAndPairing() {
        val idle=AudioIdleDeadline(1000)
        assertFalse(idle.expired(60999)); assertTrue(idle.expired(61000))
        idle.recognized(60000); assertFalse(idle.expired(119999)); assertTrue(idle.expired(120000))
        val key=AudioEnvelope.newKey()
        assertEquals(key,AudioPairing.key(AudioPairing.PREFIX+key,true))
        assertEquals(key,AudioPairing.key(" $key\n"))
        listOf(key,"roma-audio-key:v2:$key",AudioPairing.PREFIX+"YWJj","https://example.com").forEach {
            assertThrows(IllegalArgumentException::class.java) {AudioPairing.key(it,true)}
        }
    }
    @Test fun pagingPersistenceRotationAndPanicBarrier() {
        val archive=archive(); val epoch=archive.epoch
        val settings=archive.settings(epoch)
        repeat(53) {i -> archive.save(AudioEntry(id="%013d-entry".format(i),outgoing=i%2==0,encrypted=true,text="segredo-$i",state="Recebida"),epoch=epoch)}
        val page=archive.page("secure",null,epoch)
        assertEquals(50,page.size); assertEquals(3,archive.page("secure",page.last().filename,epoch).size)
        assertTrue(archive.page("open",null,epoch).isEmpty())
        assertFalse(File(root,page[0].filename).readBytes().toString(Charsets.ISO_8859_1).contains("segredo"))
        val photo=AudioEntry(outgoing=false,encrypted=false,state="Recebida")
        val pixels=IntArray(320*240){0xff123456.toInt()}
        archive.save(photo,pixels,epoch); assertArrayEquals(pixels,archive.pixels(photo,epoch))
        archive.saveSettings(AudioSettings(AudioEnvelope.newKey(),true),epoch)
        val reopened=archive()
        assertNotEquals(settings.sharedKey,reopened.settings(reopened.epoch).sharedKey)
        assertEquals(50,reopened.page("secure",null,reopened.epoch).size)
        AudioArchive.block()
        assertThrows(java.util.concurrent.CancellationException::class.java) {archive.save(page[0],epoch=epoch)}
        assertTrue(archive.erase()); AudioArchive.resume()
        assertThrows(java.util.concurrent.CancellationException::class.java) {archive.save(page[0],epoch=epoch)}
        assertFalse(root.exists())
        val oldClear=archive.epoch
        AudioArchive.block()
        assertFalse(AudioArchive.resume(expectedEpoch=oldClear))
        assertThrows(java.util.concurrent.CancellationException::class.java) {archive.erase(expectedEpoch=oldClear)}
    }
    @Test fun tamperedOrMissingKeyNeverOverwritesExistingData() {
        val archive=archive(); val epoch=archive.epoch
        archive.settings(epoch)
        val entry=AudioEntry(outgoing=false,encrypted=false,text="aberta",state="Recebida")
        archive.save(entry,epoch=epoch)
        val path=File(root,entry.filename); val bytes=path.readBytes()
        bytes[bytes.lastIndex]=(bytes.last().toInt() xor 1).toByte(); path.writeBytes(bytes)
        assertThrows(Exception::class.java) {archive.page("open",null,epoch)}
        assertArrayEquals(bytes,path.readBytes())
        cipher.available=false
        assertThrows(Exception::class.java) {archive().settings(epoch)}
        assertArrayEquals(bytes,path.readBytes())
    }
    @Test fun failedAtomicWriteAndDeletion() {
        val archive=archive(); val epoch=archive.epoch
        archive.settings(epoch)
        val entry=AudioEntry(outgoing=false,encrypted=false,text="manter",state="Recebida")
        archive.save(entry,epoch=epoch)
        cipher.failWrite=true
        assertThrows(Exception::class.java) {archive.save(entry.copy(text="novo"),epoch=epoch)}
        cipher.failWrite=false
        assertEquals("manter",archive.page("open",null,epoch).single().text)
        archive.delete(entry,epoch); assertTrue(archive.page("open",null,epoch).isEmpty())
    }
    private class TestCipher: ConversationStorageCipher {
        var available=true
        var failWrite=false
        private val key=SecretKeySpec(ByteArray(32){it.toByte()},"AES")
        override fun encrypt(plaintext:ByteArray, associatedData:ByteArray):ByteArray {
            check(!failWrite) {"No space left on device"}
            val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key); c.updateAAD(associatedData)
            return c.iv+c.doFinal(plaintext)
        }
        override fun decrypt(envelope:ByteArray,associatedData:ByteArray):ByteArray {
            check(available)
            val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,envelope.copyOfRange(0,12))); c.updateAAD(associatedData)
            return c.doFinal(envelope.copyOfRange(12,envelope.size))
        }
        override fun destroyKey() {available=false}
    }
}
