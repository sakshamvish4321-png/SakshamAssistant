package com.cailin.assistant.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Non-secret user preferences backed by standard SharedPreferences.
 */
class CailinPreferences(context: Context) {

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
        val saved = prefs.getString(KEY_VOICE, CailinConstants.DEFAULT_VOICE)
        return CailinConstants.ALL_VOICES.firstOrNull {
            it.equals(saved, ignoreCase = true)
        } ?: CailinConstants.DEFAULT_VOICE
    }

    fun setVoice(name: String): Boolean {
        val canonical = CailinConstants.ALL_VOICES.firstOrNull {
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

    fun setUserName(name: String) {
        val clean = name.trim().take(48)
        prefs.edit().putString(KEY_USER_NAME, clean).apply()
        _userName.value = clean
    }

    fun setLanguage(language: String) {
        val clean = language.trim().ifEmpty { "auto" }.take(32)
        prefs.edit().putString(KEY_LANGUAGE, clean).apply()
        _language.value = clean
    }

    fun resetAll() {
        prefs.edit().clear().apply()
        _voice.value = CailinConstants.DEFAULT_VOICE
        _wakeWordEnabled.value = true
        _darkTheme.value = true
        _batteryPromptShown.value = false
        _userName.value = ""
        _language.value = "auto"
    }

    fun markBatteryPromptShown() {
        prefs.edit().putBoolean(KEY_BATTERY_PROMPT, true).apply()
        _batteryPromptShown.value = true
    }

    fun isVoiceConversationMode(): Boolean = prefs.getBoolean(KEY_VOICE_CONV_MODE, true)
    fun setVoiceConversationMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_CONV_MODE, enabled).apply()
    }
    fun getLocalContextSize(): Int = prefs.getInt(KEY_LOCAL_CTX, CailinConstants.DEFAULT_LOCAL_CONTEXT_SIZE)
    fun getLocalThreadCount(): Int = prefs.getInt(KEY_LOCAL_THREADS, CailinConstants.DEFAULT_LOCAL_THREADS)
    fun getSttLanguage(): String = prefs.getString(KEY_STT_LANG, "auto") ?: "auto"
    fun setSttLanguage(lang: String) {
        prefs.edit().putString(KEY_STT_LANG, lang.trim().ifEmpty { "auto" }).apply()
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
        const val KEY_VOICE_CONV_MODE = "voice_conv_mode"
        const val KEY_LOCAL_CTX = "local_context_size"
        const val KEY_LOCAL_THREADS = "local_thread_count"
        const val KEY_STT_LANG = "stt_language"
    }
}
