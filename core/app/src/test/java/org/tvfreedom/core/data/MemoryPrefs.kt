package org.tvfreedom.core.data

import android.content.SharedPreferences

/** The app's private store, in memory. Written at once, whichever way it is asked. */
internal class MemoryPrefs(vararg start: Pair<String, Any>) : SharedPreferences {
    val map = HashMap<String, Any?>(start.toMap())
    private val listeners = ArrayList<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll() = map
    override fun getString(key: String, def: String?) = map[key] as String? ?: def
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, def: Set<String>?) = map[key] as Set<String>? ?: def
    override fun getInt(key: String, def: Int) = map[key] as Int? ?: def
    override fun getLong(key: String, def: Long) = map[key] as Long? ?: def
    override fun getFloat(key: String, def: Float) = map[key] as Float? ?: def
    override fun getBoolean(key: String, def: Boolean) = map[key] as Boolean? ?: def
    override fun contains(key: String) = key in map
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners += l }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners -= l }

    override fun edit() = object : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private fun set(key: String, value: Any?) = apply { changes[key] = value }
        override fun putString(key: String, value: String?) = set(key, value)
        override fun putStringSet(key: String, value: Set<String>?) = set(key, value)
        override fun putInt(key: String, value: Int) = set(key, value)
        override fun putLong(key: String, value: Long) = set(key, value)
        override fun putFloat(key: String, value: Float) = set(key, value)
        override fun putBoolean(key: String, value: Boolean) = set(key, value)
        override fun remove(key: String) = set(key, null)
        override fun clear() = apply { map.keys.forEach { changes[it] = null } }
        override fun commit(): Boolean {
            for ((k, v) in changes) {
                if (v == null) map -= k else map[k] = v
                listeners.toList().forEach { it.onSharedPreferenceChanged(this@MemoryPrefs, k) }
            }
            return true
        }
        override fun apply() { commit() }
    }
}
