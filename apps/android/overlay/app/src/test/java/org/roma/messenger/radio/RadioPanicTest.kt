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
