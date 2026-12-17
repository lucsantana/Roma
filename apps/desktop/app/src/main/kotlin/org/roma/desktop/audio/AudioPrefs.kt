// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.audio

import java.util.prefs.Preferences

/** Per-computer, non-secret audio choices. The shared key and VOX stay in the encrypted archive, as on Android. */
object AudioPrefs {
    private val node: Preferences = Preferences.userRoot().node("org/roma/desktop/audio")

    var input: String?
        get() = node.get("input", null)
        set(value) { if (value == null) node.remove("input") else node.put("input", value) }

    var output: String?
        get() = node.get("output", null)
        set(value) { if (value == null) node.remove("output") else node.put("output", value) }
}
