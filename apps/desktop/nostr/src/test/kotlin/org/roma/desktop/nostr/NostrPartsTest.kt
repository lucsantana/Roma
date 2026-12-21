// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.nostr

import com.bitchat.android.geohash.GeohashChannelLevel
import com.bitchat.android.nostr.NostrFilter
import com.bitchat.android.nostr.NostrRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NostrPartsTest {
    @Test
    fun messagesAreInsertedInTimeOrderLikeAStableSort() {
        data class M(val id: String, val time: Long)
        val list = listOf(M("a", 1), M("b", 3), M("c", 3), M("d", 5))
        for (item in listOf(M("x", 0), M("y", 3), M("z", 9), M("w", 4))) {
            assertEquals((list + item).sortedBy { it.time }, list.insertedByTime(item, M::time))
        }
        assertEquals(listOf(M("x", 2)), emptyList<M>().insertedByTime(M("x", 2), M::time))
    }

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun geohashIdentityMatchesBitchatDerivation() {
        // HMAC-SHA256(seed, geohash ‖ 00000000) computed independently; the first candidate is a valid key.
        val seed = ByteArray(32) { it.toByte() }
        assertEquals("73fb4d8682f36d3c71578a0e9e952aff2fce4f4e268e7b4c59bffe5b96eb0497",
            GeohashIdentities.derive(seed, "6gyf4b").privateKeyHex)
        assertEquals("27e3b77bb25fa71284d755e46442291f9e5b3ee8a338cdf86718c1b6a3094ea4",
            GeohashIdentities.derive(seed, "u4pruydq").privateKeyHex)
    }

    @Test
    fun geohashIdentitiesAreStableAndUnlinkable() {
        val seed = GeohashIdentities.newSeed()
        val identities = GeohashIdentities(seed)
        assertEquals(identities.forGeohash("6gyf4b").publicKeyHex, GeohashIdentities(seed.copyOf()).forGeohash("6gyf4b").publicKeyHex)
        assertNotEquals(identities.forGeohash("6gyf4b").publicKeyHex, identities.forGeohash("6gyf4c").publicKeyHex)
        assertNotEquals(identities.forGeohash("6gyf4b").publicKeyHex, GeohashIdentities(GeohashIdentities.newSeed()).forGeohash("6gyf4b").publicKeyHex)
    }

    @Test
    fun relayDirectoryParsesLikeUpstreamAndPicksTheNearest() {
        val csv = """
            Relay URL,Latitude,Longitude
            relay.saopaulo.example,-23.55,-46.63
            wss://relay.rio.example,-22.90,-43.17
            broken line
            wss://relay.lisbon.example,38.72,-9.14
            relay.nan.example,north,west
        """.trimIndent()
        val directory = RelayDirectory.parse(csv.byteInputStream())
        assertEquals(3, directory.size)
        // 6gyc is around São Paulo.
        assertEquals(listOf("wss://relay.saopaulo.example", "wss://relay.rio.example"), directory.closest("6gyc", 2))
        assertTrue(directory.closest("not a geohash!").isEmpty() || directory.closest("not a geohash!").size <= 3)
        assertTrue("the pinned list ships with the app", RelayDirectory.bundled().size > 50)
        assertEquals(5, RelayDirectory.bundled().closest("6gyf4b").size)
    }

    @Test
    fun relayPoolHelpers() {
        assertEquals(1_000L, RelayPool.backoffMs(1))
        assertEquals(2_000L, RelayPool.backoffMs(2))
        assertEquals(300_000L, RelayPool.backoffMs(50))
        assertEquals("wss://relay.damus.io", RelayPool.normalize(" relay.damus.io/ "))
        assertEquals("ws://127.0.0.1:7777", RelayPool.normalize("ws://127.0.0.1:7777"))
        val req = RelayPool.wire(NostrRequest.Subscribe("sub", listOf(NostrFilter.geohashMessages("6gyf4b", 0L, 200))))
        assertTrue(req, req.startsWith("[\"REQ\",\"sub\",{"))
        assertTrue(req, req.contains("\"#g\":[\"6gyf4b\"]"))
        assertEquals("[\"CLOSE\",\"sub\"]", RelayPool.wire(NostrRequest.Close("sub")))
    }

    @Test
    fun geohashRules() {
        assertTrue(GeohashChat.isValidGeohash("6gyf4b"))
        assertFalse("a, i, l and o are not geohash letters", GeohashChat.isValidGeohash("6gyf4a"))
        assertFalse("3 characters is no Bitchat level", GeohashChat.isValidGeohash("6gy"))
        assertFalse(GeohashChat.isValidGeohash("6GYF4B"))
        assertEquals(GeohashChannelLevel.NEIGHBORHOOD, GeohashChat.levelFor("6gyf4b"))
        assertEquals(GeohashChannelLevel.REGION, GeohashChat.levelFor("6g"))
        assertEquals("nostr_0123456789abcdef", GeohashChat.conversationKey("0123456789ABCDEF0123"))
    }

    @Test
    fun channelFromWhatTheUserTyped() {
        val level = GeohashChannelLevel.NEIGHBORHOOD
        assertEquals("6gyf4b", GeohashChat.channelFor(" #6GYF4B ", level))
        // Pinheiros, São Paulo; the reference value was computed independently.
        assertEquals("6gyccw", GeohashChat.channelFor("-23.5617, -46.6886", level))
        assertEquals("6gyccw", GeohashChat.channelFor("-23.5617 -46.6886", level))
        assertEquals("6gyccw", GeohashChat.channelFor("-23,5617; -46,6886", level))
        assertEquals("6gycc", GeohashChat.channelFor("-23.5617, -46.6886", GeohashChannelLevel.CITY))
        assertNull(GeohashChat.channelFor("Pinheiros", level))
        assertNull(GeohashChat.channelFor("95, 10", level))
        assertNull(GeohashChat.channelFor("", level))
    }

    @Test
    fun sealedFileRoundTripsAndForgets() {
        val sealer = MemorySealer()
        val file = File(folder.root, "nostr/state")
        val sealed = SealedFile(file, sealer, "nostr")
        assertNull(sealed.read())
        sealed.write("hello".toByteArray())
        assertArrayEquals("hello".toByteArray(), sealed.read())
        assertFalse("not stored in the clear", String(file.readBytes(), Charsets.ISO_8859_1).contains("hello"))
        try {
            SealedFile(file, sealer, "other").read()
            fail("another purpose must not open the file")
        } catch (expected: Exception) {
        }
        val copy = file.readBytes()
        sealed.destroy()
        assertFalse(file.exists())
        assertTrue(sealer.destroyed)
        file.writeBytes(copy)
        try {
            sealed.read()
            fail("a copy made before erasing must not open after the key is gone")
        } catch (expected: Exception) {
        }
    }

    @Test
    fun base64ShimMatchesAndroid() {
        val bytes = ByteArray(100) { (it * 7).toByte() }
        val url = android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        assertFalse(url.contains('+') || url.contains('/') || url.contains('=') || url.contains('\n'))
        assertArrayEquals(bytes, android.util.Base64.decode(url, android.util.Base64.URL_SAFE))
        val wrapped = android.util.Base64.encodeToString(bytes, android.util.Base64.DEFAULT)
        assertTrue("DEFAULT wraps at 76 characters and ends with a newline", wrapped.lines().first().length == 76 && wrapped.endsWith("\n"))
        assertArrayEquals(bytes, android.util.Base64.decode(wrapped, android.util.Base64.DEFAULT))
    }
}
