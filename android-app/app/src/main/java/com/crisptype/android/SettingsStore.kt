package com.crisptype.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class DictionaryItem(
    val id: String,
    val type: String, // "word" | "replacement"
    val trigger: String,
    val replacement: String = "",
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("crisptype_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value.trim()).apply()

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    var overlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()

    var darkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) = prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()

    var tipsDismissed: Boolean
        get() = prefs.getBoolean(KEY_TIPS_DISMISSED, false)
        set(value) = prefs.edit().putBoolean(KEY_TIPS_DISMISSED, value).apply()

    /** "direct" (auto-insert via Accessibility/IME with clipboard fallback) or "clipboard" (copy only). */
    var pasteMode: String
        get() = prefs.getString(KEY_PASTE_MODE, PASTE_MODE_DIRECT) ?: PASTE_MODE_DIRECT
        set(value) {
            val clean = if (value == PASTE_MODE_CLIPBOARD) PASTE_MODE_CLIPBOARD else PASTE_MODE_DIRECT
            prefs.edit().putString(KEY_PASTE_MODE, clean).apply()
        }

    var overlayX: Int
        get() = prefs.getInt(KEY_OVERLAY_X, UNSET_COORD)
        set(value) = prefs.edit().putInt(KEY_OVERLAY_X, value).apply()

    var overlayY: Int
        get() = prefs.getInt(KEY_OVERLAY_Y, UNSET_COORD)
        set(value) = prefs.edit().putInt(KEY_OVERLAY_Y, value).apply()

    var snoozeUntilMs: Long
        get() = prefs.getLong(KEY_SNOOZE_UNTIL_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_SNOOZE_UNTIL_MS, value).apply()

    fun getStyleForCategory(category: String): String {
        val key = "style_$category"
        val default = when (category) {
            "email" -> "formal"
            "work" -> "casual"
            "personal" -> "very_casual"
            else -> "standard"
        }
        return prefs.getString(key, default) ?: default
    }

    fun setStyleForCategory(category: String, preset: String) {
        prefs.edit().putString("style_$category", preset).apply()
    }

    fun getDictionary(): List<DictionaryItem> {
        val raw = prefs.getString(KEY_DICTIONARY, null) ?: return emptyList()
        val parsed = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val trigger = obj.optString("trigger", "").trim()
                    if (trigger.isNotEmpty()) {
                        add(
                            DictionaryItem(
                                id = obj.optString("id", "d-$i"),
                                type = obj.optString("type", "word"),
                                trigger = trigger,
                                replacement = obj.optString("replacement", ""),
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())

        // One-time cleanup: remove legacy hardcoded seed-1..seed-5 entries so UI only shows user-added entries.
        if (!prefs.getBoolean(KEY_DICT_SERVER_CLEANUP_V2, false)) {
            val userOnly = parsed.filterNot { it.id.startsWith("seed-") }
            if (userOnly.size != parsed.size) {
                saveDictionary(userOnly)
            }
            prefs.edit().putBoolean(KEY_DICT_SERVER_CLEANUP_V2, true).apply()
            return userOnly
        }
        return parsed
    }

    fun saveDictionary(items: List<DictionaryItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("type", item.type)
                    put("trigger", item.trigger)
                    if (item.replacement.isNotBlank()) {
                        put("replacement", item.replacement)
                    }
                }
            )
        }
        prefs.edit().putString(KEY_DICTIONARY, arr.toString()).apply()
    }

    companion object {
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_TIPS_DISMISSED = "tips_dismissed"
        private const val KEY_PASTE_MODE = "paste_mode"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
        private const val KEY_SNOOZE_UNTIL_MS = "snooze_until_ms"
        private const val KEY_DICTIONARY = "custom_dictionary"
        private const val KEY_DICT_SERVER_CLEANUP_V2 = "dict_server_cleanup_v2"
        const val UNSET_COORD = Int.MIN_VALUE
        const val PASTE_MODE_DIRECT = "direct"
        const val PASTE_MODE_CLIPBOARD = "clipboard"
        const val DEFAULT_SERVER_URL = "https://8000-agq75oq6i7eazd5pahfhehvvj4.instabox.tech"
    }
}
