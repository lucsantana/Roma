// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.platform

import java.io.File

/** Per-user data folder: %LOCALAPPDATA%\ROMA on Windows, $XDG_DATA_HOME/roma on Linux. Never roamed or synced. */
object RomaPaths {
    val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    val data: File by lazy {
        System.getProperty("roma.data.dir")?.let { return@lazy File(it) }
        if (isWindows) {
            File(System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Local"), "ROMA")
        } else {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") }
            File(xdg ?: (System.getProperty("user.home") + "/.local/share"), "roma")
        }
    }
}
