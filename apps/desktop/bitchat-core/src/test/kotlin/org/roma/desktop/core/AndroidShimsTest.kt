// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.core

import android.content.MemorySharedPreferences
import android.net.Uri
import com.bitchat.android.services.VerificationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Android stand-ins behave as Android does where upstream code depends on it. */
class AndroidShimsTest {
    @Test
    fun preferencesApplyEditsAtomicallyAndReportFailedWrites() {
        var snapshots = 0
        val prefs = MemorySharedPreferences(persist = { snapshots++; it["fail"] != true })
        val edit = prefs.edit().putString("a", "1").putStringSet("s", setOf("x"))
        assertFalse(prefs.contains("a"))
        assertTrue(edit.commit())
        assertEquals("1", prefs.getString("a", null))
        assertEquals(setOf("x"), prefs.getStringSet("s", null))
        assertFalse(prefs.edit().putBoolean("fail", true).commit())
        prefs.edit().clear().putInt("n", 3).apply()
        assertEquals(mapOf("n" to 3), prefs.all)
        assertEquals(3, snapshots)
    }

    @Test
    fun uriEncodingMatchesAndroid() {
        assertEquals("a%20b%26c%3Dd%2B%C3%A9", Uri.encode("a b&c=d+é"))
        assertEquals("_-!.~'()*", Uri.encode("_-!.~'()*"))
        val uri = Uri.Builder().scheme("bitchat").authority("verify").appendQueryParameter("nick", "Zé & Ana+1/?").build()
        assertEquals("bitchat://verify?nick=Z%C3%A9%20%26%20Ana%2B1%2F%3F", uri.toString())
        assertEquals("bitchat", uri.scheme)
        assertEquals("verify", uri.host)
        assertEquals("Zé & Ana+1/?", uri.getQueryParameter("nick"))
        assertEquals("a b", Uri.parse("x://y?q=a+b").getQueryParameter("q"))
        assertNull(uri.getQueryParameter("missing"))
    }

    @Test
    fun verificationLinksRoundTripThroughUpstreamCode() {
        val qr = VerificationService.VerificationQR(1, "ab".repeat(32), "cd".repeat(32), "npub1xyz", "Zé & Ana", 1_700_000_000L,
            "bm9uY2U=", "ef".repeat(64))
        assertEquals(qr, VerificationService.VerificationQR.fromUrlString(qr.toUrlString()))
    }
}
