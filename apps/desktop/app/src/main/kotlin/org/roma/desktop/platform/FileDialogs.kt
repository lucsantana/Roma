// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.platform

import androidx.compose.runtime.staticCompositionLocalOf
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** The main window, so native file dialogs open on top of it. */
val LocalAppWindow = staticCompositionLocalOf<Frame?> { null }

/** Native Windows/Linux open and save dialogs. */
object FileDialogs {
    fun openImage(parent: Frame?, title: String): File? {
        val dialog = FileDialog(parent, title, FileDialog.LOAD)
        dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "bmp", "gif") }
        if (RomaPaths.isWindows) dialog.file = "*.png;*.jpg;*.jpeg;*.bmp;*.gif"
        dialog.isVisible = true
        return dialog.files.firstOrNull()
    }

    fun savePng(parent: Frame?, title: String, suggested: String): File? {
        val dialog = FileDialog(parent, title, FileDialog.SAVE)
        dialog.file = suggested
        dialog.isVisible = true
        val file = dialog.files.firstOrNull() ?: return null
        return if (file.name.endsWith(".png", ignoreCase = true)) file else File(file.path + ".png")
    }
}
