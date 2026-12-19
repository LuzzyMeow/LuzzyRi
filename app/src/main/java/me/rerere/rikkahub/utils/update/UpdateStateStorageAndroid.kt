package me.rerere.rikkahub.utils.update

import android.content.SharedPreferences

class SharedPreferencesUpdateKeyValueStore(
    private val preferences: SharedPreferences,
) : UpdateKeyValueStore {
    override fun get(key: String): String? = preferences.getString(key, null)

    override fun put(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }
}
