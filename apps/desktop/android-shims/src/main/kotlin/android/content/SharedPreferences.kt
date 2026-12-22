// SPDX-License-Identifier: GPL-3.0-or-later
package android.content

/** Desktop stand-in for android.content.SharedPreferences: the subset upstream Bitchat code calls. */
interface SharedPreferences {
    /** getAll() on Android; Kotlin code reads it as prefs.all. */
    val all: Map<String, *>
    fun getString(key: String, defValue: String?): String?
    fun getStringSet(key: String, defValues: Set<String>?): Set<String>?
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun contains(key: String): Boolean
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putStringSet(key: String, values: Set<String>?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun commit(): Boolean
        fun apply()
    }
}

/**
 * Thread-safe preferences kept in memory. [persist] receives a snapshot after every commit (or apply) and
 * returns false when it could not be written; the desktop app passes one that seals it to disk.
 */
class MemorySharedPreferences(
    initial: Map<String, Any> = emptyMap(),
    private val persist: (Map<String, Any>) -> Boolean = { true },
) : SharedPreferences {
    private val values = LinkedHashMap<String, Any>(initial)

    override val all: Map<String, *> @Synchronized get() = values.mapValues { (_, v) -> if (v is Set<*>) v.toSet() else v }
    @Synchronized override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    @Synchronized override fun getStringSet(key: String, defValues: Set<String>?) = (values[key] as? Set<String>)?.toSet() ?: defValues
    @Synchronized override fun getInt(key: String, defValue: Int) = values[key] as? Int ?: defValue
    @Synchronized override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
    @Synchronized override fun getFloat(key: String, defValue: Float) = values[key] as? Float ?: defValue
    @Synchronized override fun getBoolean(key: String, defValue: Boolean) = values[key] as? Boolean ?: defValue
    @Synchronized override fun contains(key: String) = key in values
    override fun edit(): SharedPreferences.Editor = PendingEdit()

    private inner class PendingEdit : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var clearFirst = false

        private fun set(key: String, value: Any?) = apply { changes[key] = value }
        override fun putString(key: String, value: String?) = set(key, value)
        override fun putStringSet(key: String, values: Set<String>?) = set(key, values?.toSet())
        override fun putInt(key: String, value: Int) = set(key, value)
        override fun putLong(key: String, value: Long) = set(key, value)
        override fun putFloat(key: String, value: Float) = set(key, value)
        override fun putBoolean(key: String, value: Boolean) = set(key, value)
        override fun remove(key: String) = set(key, null)
        override fun clear() = apply { clearFirst = true }

        override fun commit(): Boolean = synchronized(this@MemorySharedPreferences) {
            if (clearFirst) values.clear()
            for ((key, value) in changes) if (value == null) values.remove(key) else values[key] = value
            persist(LinkedHashMap(values))
        }

        override fun apply() { commit() }
    }
}

/** Where a [Context] keeps each named preferences file; the desktop app installs a sealed, file-backed one. */
fun interface PreferencesStore {
    fun open(name: String, encrypted: Boolean): SharedPreferences
}

/** Preferences that live only as long as the process: the default, and what tests use. */
class MemoryPreferencesStore : PreferencesStore {
    private val files = HashMap<String, SharedPreferences>()
    @Synchronized override fun open(name: String, encrypted: Boolean) = files.getOrPut(name) { MemorySharedPreferences() }
}
