package dev.zapette.data

import android.content.Context
import android.content.SharedPreferences

class SharedPreferencesStore(context: Context) : KeyValueStore {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("zapette", Context.MODE_PRIVATE)

    override fun getString(key: String): String? = sp.getString(key, null)
    override fun getLong(key: String, default: Long): Long = sp.getLong(key, default)
    override fun getStringSet(key: String): Set<String>? = sp.getStringSet(key, null)
    override fun putString(key: String, value: String) = sp.edit().putString(key, value).apply()
    override fun putLong(key: String, value: Long) = sp.edit().putLong(key, value).apply()
    override fun putStringSet(key: String, value: Set<String>) = sp.edit().putStringSet(key, value).apply()
    override fun remove(vararg keys: String) = sp.edit().apply { keys.forEach(::remove) }.apply()
}

fun Prefs(context: Context): Prefs = Prefs(SharedPreferencesStore(context))
