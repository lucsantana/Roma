// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadioPanicTest {
    private lateinit var historyDir: java.io.File
    @org.junit.Before fun useTestArchive() { historyDir = RadioTestArchive.install() }
    @org.junit.After fun dropTestArchive() { historyDir.deleteRecursively() }
    @Test fun panicClearsEveryLiveViewModel() {
        val context: android.app.Application = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
        val message = org.json.JSONObject().put("id", "synthetic:1").put("packet", 1).put("from", 10).put("to", -1).put("channel", 0).put("text", "synthetic").put("time", 1L).put("outgoing", false).put("status", "synthetic").put("unread", true)
        try {
            prefs.edit().clear().putString("lastArchive", "messages.synthetic").putString("messages.synthetic", org.json.JSONArray().put(message).toString()).commit()
            val first = MeshtasticViewModel(context)
            val second = MeshtasticViewModel(context)
            assertEquals(1, first.messages.size)
            assertEquals(1, second.messages.size)
            assertTrue(MeshtasticViewModel.clearForPanic(context))
            assertTrue(first.messages.isEmpty())
            assertTrue(second.messages.isEmpty())
        } finally {
            prefs.edit().clear().commit(); MeshtasticViewModel.resumeAfterPanic()
        }
    }
    @Test fun failedStorageCommitDoesNotReportSuccessfulPanic() {
        val context = org.mockito.Mockito.mock(Context::class.java)
        val prefs = org.mockito.Mockito.mock(android.content.SharedPreferences::class.java)
        val editor = org.mockito.Mockito.mock(android.content.SharedPreferences.Editor::class.java)
        org.mockito.Mockito.`when`(context.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)).thenReturn(prefs)
        org.mockito.Mockito.`when`(prefs.edit()).thenReturn(editor)
        org.mockito.Mockito.`when`(editor.putBoolean("panicPending", true)).thenReturn(editor)
        org.mockito.Mockito.`when`(editor.clear()).thenReturn(editor)
        org.mockito.Mockito.`when`(editor.commit()).thenReturn(false)
        try { assertFalse(MeshtasticViewModel.clearForPanic(context)) }
        finally { MeshtasticViewModel.resumeAfterPanic() }
    }
    @Test fun panicClearsEveryRadioArchiveAndKeepsOtherPreferences() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val radio = context.getSharedPreferences("roma_meshtastic", Context.MODE_PRIVATE)
        val unrelated = context.getSharedPreferences("roma_test_unrelated", Context.MODE_PRIVATE)
        try {
            radio.edit().putString("messages.synthetic-one", "[]").putString("messages.synthetic-two", "[]").putString("lastArchive", "synthetic").commit()
            unrelated.edit().putBoolean("dark", true).commit()
            assertTrue(MeshtasticViewModel.clearForPanic(context))
            assertTrue(radio.all.isEmpty())
            assertTrue(unrelated.getBoolean("dark", false))
        } finally {
            radio.edit().clear().commit(); unrelated.edit().clear().commit()
            MeshtasticViewModel.resumeAfterPanic()
        }
    }
}
