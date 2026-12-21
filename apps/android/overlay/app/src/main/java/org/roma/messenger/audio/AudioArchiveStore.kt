// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.audio

import android.content.Context
import com.bitchat.android.services.AndroidConversationStorageCipher
import java.io.File

/** Android's audio archive: app storage excluded from backups, key in the Android Keystore. */
fun AudioArchive.Companion.open(context: Context) = AudioArchive(
    File(context.noBackupFilesDir, "roma-audio"),
    cipher = { AndroidConversationStorageCipher(AudioArchive.KEY_ALIAS) },
    keyAvailable = { java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(AudioArchive.KEY_ALIAS) },
)

fun AudioArchive.Companion.erase(context: Context): Boolean = open(context).erase()
