// SPDX-License-Identifier: GPL-3.0-or-later
package androidx.test.core.app

import android.content.Context
import org.robolectric.RuntimeEnvironment

object ApplicationProvider {
    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun <T : Context> getApplicationContext(): T = RuntimeEnvironment.getApplication() as T
}
