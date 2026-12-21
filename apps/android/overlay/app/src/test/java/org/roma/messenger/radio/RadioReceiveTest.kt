// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.meshtastic.proto.*

@RunWith(RobolectricTestRunner::class)
class RadioReceiveTest {
    private lateinit var historyDir: java.io.File
    @org.junit.Before fun useTestArchive() { historyDir = RadioTestArchive.install() }
    @org.junit.After fun dropTestArchive() { historyDir.deleteRecursively() }
    @Test fun historyRetainsMoreThanFiveHundredMessagesAcrossSaves() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val prefs = app.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
        val key = "messages.synthetic-retention"
        try {
            val json = org.json.JSONArray()
            for (id in 1..501) json.put(org.json.JSONObject().put("id", "synthetic-$id").put("packet", id).put("from", 2).put("to", 1).put("channel", 0).put("text", "Synthetic message $id").put("time", id).put("outgoing", false).put("status", "Received").put("unread", true))
            prefs.edit().clear().putString("lastArchive", key).putString(key, json.toString()).commit()
            val model = MeshtasticViewModel(app)
            assertEquals(501, model.messages.size)
            model.markRead("n:2")
            val reloaded = MeshtasticViewModel(app)
            assertEquals(501, reloaded.messages.size)
            assertEquals("Synthetic message 1", reloaded.messages.first().text)
            assertEquals("Synthetic message 501", reloaded.messages.last().text)
            assertTrue(reloaded.messages.none { it.unread })
        } finally {
            MeshtasticViewModel.clearForPanic(app); MeshtasticViewModel.resumeAfterPanic()
            prefs.edit().clear().commit()
        }
    }
    @Test fun plainHistoryFromOlderVersionsIsSealedThenRemoved() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val prefs = app.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
        val key = "messages.synthetic-migration"
        try {
            prefs.edit().clear().putString("lastArchive", key).putString(key, """[{"id":"a","packet":4,"from":2,"to":-1,"channel":0,"text":"Synthetic plain","time":1,"outgoing":false,"status":"x","unread":true}]""").commit()
            val model = MeshtasticViewModel(app)
            assertEquals("Synthetic plain", model.messages.single().text)
            assertNull(prefs.getString(key, null))
            val sealed = historyDir.listFiles()!!.single().readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(sealed.contains("Synthetic plain"))
            assertEquals("Synthetic plain", MeshtasticViewModel(app).messages.single().text)
        } finally {
            MeshtasticViewModel.clearForPanic(app); MeshtasticViewModel.resumeAfterPanic()
            prefs.edit().clear().commit()
        }
    }
    @Test fun corruptHistoryCannotBeSilentlyOverwritten() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val prefs = app.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
        val key = "messages.synthetic-corrupt"
        val raw = "invalid synthetic JSON"
        try {
            prefs.edit().clear().putString("lastArchive", key).putString(key, raw).commit()
            val model = MeshtasticViewModel(app)
            assertNotNull(model.error)
            model.markRead("n:2")
            model.disconnect()
            assertEquals(raw, prefs.getString(key, null))
        } finally {
            MeshtasticViewModel.clearForPanic(app); MeshtasticViewModel.resumeAfterPanic()
            prefs.edit().clear().commit()
        }
    }
    @Test fun routingStatusMustMatchTheLocalSenderAndRemoteDestination() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val prefs = app.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
        try {
            prefs.edit().clear().putString("lastArchive", "messages.synthetic-ack").putString("messages.synthetic-ack", """[{"id":"1:42","packet":42,"from":1,"to":2,"channel":0,"text":"synthetic","time":1,"outgoing":true,"status":"pending","unread":false}]""").commit()
            val model = MeshtasticViewModel(app)
            model.applyFrame(FromRadio.build { my_info = MyNodeInfo.build { my_node_num = 1 } })
            fun ack(sender: Int) = FromRadio.build { packet = MeshPacket.build {
                from = sender; to = 1
                decoded = Data.build { portnum = PortNum.ROUTING_APP; request_id = 42; payload = Routing.build { error_reason = Routing.Error.NONE }.encode().toByteString() }
            } }
            model.applyFrame(ack(3))
            assertEquals("pending", model.messages.single().status)
            model.applyFrame(ack(2))
            assertTrue(model.messages.single().status.startsWith("ACK Meshtastic"))
        } finally {
            MeshtasticViewModel.clearForPanic(app); MeshtasticViewModel.resumeAfterPanic()
            prefs.edit().clear().commit()
        }
    }
    @Test fun liveNodeInfoAndDuplicateTextUpdateTheSameConversation() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val model = MeshtasticViewModel(app)
        try {
            model.applyFrame(FromRadio.build { my_info = MyNodeInfo.build { my_node_num = 1 } })
            val node = User.build { long_name = "Synthetic peer" }.encode().toByteString()
            model.applyFrame(FromRadio.build { packet = MeshPacket.build { from = 2; to = -1; decoded = Data.build { portnum = PortNum.NODEINFO_APP; payload = node } } })
            assertEquals("Synthetic peer", model.nodes.single().name)
            val text = FromRadio.build { packet = MeshPacket.build { from = 2; to = 1; id = 9; pki_encrypted = true; decoded = Data.build { portnum = PortNum.TEXT_MESSAGE_APP; payload = "Olá".encodeUtf8() } } }
            model.applyFrame(text); model.applyFrame(text)
            assertEquals(1, model.messages.size)
            assertEquals("Olá", model.messages.single().text)
            assertTrue(model.messages.single().unread)
            assertEquals("Rádio indica PKI Meshtastic", model.messages.single().status)
            model.markRead("n:2")
            assertFalse(model.messages.single().unread)
        } finally {
            MeshtasticViewModel.clearForPanic(app)
            MeshtasticViewModel.resumeAfterPanic()
            app.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
