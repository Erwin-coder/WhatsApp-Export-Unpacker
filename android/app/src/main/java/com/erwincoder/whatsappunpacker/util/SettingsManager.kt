package com.erwincoder.whatsappunpacker.util

import android.content.Context

class SettingsManager(context: Context) {

    private val prefs = context.getSharedPreferences("whatsapp_unpacker_prefs", Context.MODE_PRIVATE)

    var openAiApiKey: String
        get() = prefs.getString(KEY_OPENAI_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OPENAI_API_KEY, value.trim()).apply()

    var libraryEnabled: Boolean
        get() = prefs.getBoolean(KEY_LIBRARY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_LIBRARY_ENABLED, value).apply()

    companion object {
        private const val KEY_OPENAI_API_KEY = "openai_api_key"
        private const val KEY_LIBRARY_ENABLED = "library_enabled"
    }
}
