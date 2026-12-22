// SPDX-License-Identifier: GPL-3.0-or-later
package androidx.core.content

import android.content.SharedPreferences

/** The androidx.core KTX helper: `prefs.edit { putString(...) }`. */
inline fun SharedPreferences.edit(commit: Boolean = false, action: SharedPreferences.Editor.() -> Unit) {
    val editor = edit()
    action(editor)
    if (commit) editor.commit() else editor.apply()
}
