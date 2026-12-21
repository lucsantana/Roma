// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import android.content.Context
import com.bitchat.android.services.AndroidConversationStorageCipher
import java.io.File

/** Android's radio history (the shared RadioArchive.kt): storage excluded from backups, key in the Android Keystore. */
fun RadioArchive.Companion.open(context: Context) =
    RadioArchive(File(context.noBackupFilesDir, "roma-radio"), AndroidConversationStorageCipher(RadioArchive.KEY_ALIAS))
