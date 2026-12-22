package com.saksham.cailin.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Non-secret user preferences backed by standard SharedPreferences.
 */
class SakshamPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _voice = MutableStateFlow(readValidVoice())
    val voice: StateFlow<String> = _voice.asStateFlow()

    private val _wakeWordEnabled = MutableStateFlow(prefs.getBoolean(KEY_WAKE_WORD, true))
    val wakeWordEnabled: StateFlow<Boolean> = _wakeWordEnabled.asStateFlow()

    private val _darkTheme = MutableStateFlow(prefs.getBoolean(KEY_DARK_THEME, true))
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _batteryPromptShown = MutableStateFlow(prefs.getBoolean(KEY_BATTERY_PROMPT, false))
    val batteryPromptShown: StateFlow<Boolean> = _batteryPromptShown.asStateFlow()

    private val _userName = MutableStateFlow(prefs.getString(KEY_USER_NAME, "").orEmpty())
    val userName: StateFlow<String> = _userName.asStateFlow()

    private val _language = MutableStateFlow(prefs.getString(KEY_LANGUAGE, "auto") ?: "auto")
    val language: StateFlow<String> = _language.asStateFlow()

    private fun readValidVoice(): String {
        val saved = prefs.getString(KEY_VOICE, SakshamConstants.DEFAULT_VOICE)
        return SakshamConstants.ALL_VOICES.firstOrNull {
            it.equals(saved, ignoreCase = true)
        } ?: SakshamConstants.DEFAULT_VOICE
    }

    fun setVoice(name: String): Boolean {
        val canonical = SakshamConstants.ALL_VOICES.firstOrNull {
            it.equals(name.trim(), ignoreCase = true)
        } ?: return false
        prefs.edit().putString(KEY_VOICE, canonical).apply()
        _voice.value = canonical
        return true
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD, enabled).apply()
        _wakeWordEnabled.value = enabled
    }

    fun setDarkTheme(isDark: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, isDark).apply()
        _darkTheme.value = isDark
    }

    fun markBatteryPromptShown() {
        prefs.edit().putBoolean(KEY_BATTERY_PROMPT, true).apply()
        _batteryPromptShown.value = true
    }

    fun isDarkTheme(): Boolean = _darkTheme.value
    fun isWakeWordEnabled(): Boolean = _wakeWordEnabled.value
    fun getVoice(): String = _voice.value
    fun getUserName(): String = _userName.value
    fun getLanguage(): String = _language.value

    private companion object {
        const val PREFS_NAME = "cailin_prefs"
        const val KEY_VOICE = "voice"
        const val KEY_WAKE_WORD = "wake_word_enabled"
        const val KEY_DARK_THEME = "dark_theme"
        const val KEY_BATTERY_PROMPT = "battery_prompt_shown"
        const val KEY_USER_NAME = "user_name"
        const val KEY_LANGUAGE = "language"
    }
}
