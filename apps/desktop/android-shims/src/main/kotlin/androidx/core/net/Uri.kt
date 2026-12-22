// SPDX-License-Identifier: GPL-3.0-or-later
package androidx.core.net

import android.net.Uri

/** The androidx.core KTX helper `"...".toUri()`. */
fun String.toUri(): Uri = Uri.parse(this)
