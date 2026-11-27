package com.crisptype.android

import android.content.Context

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("crisptype_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value.trim()).apply()

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    companion object {
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_API_KEY = "api_key"
        const val DEFAULT_SERVER_URL = "https://8000-agq75oq6i7eazd5pahfhehvvj4.instabox.tech"
    }
}
