// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import org.roma.desktop.platform.DesktopStorageCipher
import org.roma.desktop.platform.RomaPaths
import java.io.File

private val desktopCipher by lazy { DesktopStorageCipher(AudioArchive.KEY_ALIAS) }

/** Desktop's audio archive (the shared AudioArchive.kt): Roma's data folder, key sealed by DesktopStorageCipher. */
fun AudioArchive.Companion.open() = AudioArchive(File(RomaPaths.data, "roma-audio"), { desktopCipher }) { desktopCipher.keyExists() }

fun AudioArchive.Companion.erase(): Boolean = open().erase()
