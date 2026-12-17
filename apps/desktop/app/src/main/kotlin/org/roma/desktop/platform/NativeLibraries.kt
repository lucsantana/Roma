// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.platform

import java.io.File

/**
 * Loads Roma's native libraries from the app resources folder that the installer ships
 * (compose.application.resources.dir), or from roma.native.dir in tests.
 */
object NativeLibraries {
    fun load(name: String) {
        val folders = listOfNotNull(System.getProperty("roma.native.dir"), System.getProperty("compose.application.resources.dir"))
        val file = folders.map { File(it, System.mapLibraryName(name)) }.firstOrNull { it.isFile }
            ?: throw UnsatisfiedLinkError("$name not found in $folders")
        System.load(file.absolutePath)
    }
}
