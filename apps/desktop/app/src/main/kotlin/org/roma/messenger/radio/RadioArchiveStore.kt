// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import org.roma.desktop.platform.DesktopStorageCipher
import org.roma.desktop.platform.RomaPaths
import java.io.File

/** Desktop's radio history (the shared RadioArchive.kt): Roma's data folder, key sealed by DesktopStorageCipher. */
fun RadioArchive.Companion.open() = RadioArchive(File(RomaPaths.data, "roma-radio"), DesktopStorageCipher(RadioArchive.KEY_ALIAS))
