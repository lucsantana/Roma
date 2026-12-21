// SPDX-License-Identifier: GPL-3.0-or-later
package org.robolectric

import android.content.Context
import java.nio.file.Files

/** A fresh in-memory Context per call, like Robolectric's per-test application. */
object RuntimeEnvironment {
    @JvmStatic
    fun getApplication(): Context = Context(dataDir = Files.createTempDirectory("roma-test-context").toFile())
}
