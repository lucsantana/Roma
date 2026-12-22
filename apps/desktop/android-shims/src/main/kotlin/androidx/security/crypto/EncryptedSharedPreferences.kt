// SPDX-License-Identifier: GPL-3.0-or-later
package androidx.security.crypto

import android.content.Context
import android.content.SharedPreferences

/**
 * Desktop stand-in for Jetpack Security's encrypted preferences. The encryption itself is the job of the
 * context's PreferencesStore: on desktop the app installs one that seals each file with AES-256-GCM.
 */
object EncryptedSharedPreferences {
    enum class PrefKeyEncryptionScheme { AES256_SIV }
    enum class PrefValueEncryptionScheme { AES256_GCM }

    @JvmStatic
    fun create(context: Context, fileName: String, masterKey: MasterKey,
               keyScheme: PrefKeyEncryptionScheme, valueScheme: PrefValueEncryptionScheme): SharedPreferences =
        context.preferences.open(fileName, encrypted = true)
}

class MasterKey private constructor(val alias: String) {
    enum class KeyScheme { AES256_GCM }

    class Builder(private val context: Context, private val alias: String = DEFAULT_MASTER_KEY_ALIAS) {
        fun setKeyScheme(scheme: KeyScheme) = this
        fun build() = MasterKey(alias)
    }

    companion object {
        const val DEFAULT_MASTER_KEY_ALIAS = "_androidx_security_master_key_"
    }
}
