// SPDX-License-Identifier: GPL-3.0-or-later
package android.content

import java.io.File

/**
 * Desktop stand-in for android.content.Context. Upstream Bitchat code uses a context only to reach
 * preferences and app folders, so that is all this provides; [preferences] decides where they are kept.
 */
open class Context(
    val preferences: PreferencesStore = MemoryPreferencesStore(),
    private val dataDir: File = File(System.getProperty("java.io.tmpdir"), "roma-context"),
) {
    open val applicationContext: Context get() = this

    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences.open(name, encrypted = false)

    // Properties, as Kotlin code reads them on Android (context.filesDir is the Java getter there).
    open val filesDir: File get() = File(dataDir, "files").apply { mkdirs() }
    open val cacheDir: File get() = File(dataDir, "cache").apply { mkdirs() }
    open val noBackupFilesDir: File get() = File(dataDir, "no_backup").apply { mkdirs() }
    open val packageName: String get() = "org.roma.desktop"

    companion object {
        const val MODE_PRIVATE = 0
    }
}
