package com.saksham.cailin.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class EngineMode(val id: String, val label: String) {
    LOCAL("local", "local ai (offline)"),
    AUTO("auto", "auto (offline-first)"),
    CLOUD("cloud", "cloud gemini");

    companion object {
        fun fromId(raw: String?): EngineMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: LOCAL
    }
}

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

    private val _localAiEnabled = MutableStateFlow(prefs.getBoolean(KEY_LOCAL_AI_ENABLED, true))
    val localAiEnabled: StateFlow<Boolean> = _localAiEnabled.asStateFlow()

    private val _engineMode = MutableStateFlow(EngineMode.fromId(prefs.getString(KEY_ENGINE_MODE, EngineMode.LOCAL.id)))
    val engineMode: StateFlow<EngineMode> = _engineMode.asStateFlow()

    private val _voiceConversationMode = MutableStateFlow(prefs.getBoolean(KEY_VOICE_CONV_MODE, true))
    val voiceConversationMode: StateFlow<Boolean> = _voiceConversationMode.asStateFlow()

    private val _localContextSize = MutableStateFlow(readValidContextSize())
    val localContextSize: StateFlow<Int> = _localContextSize.asStateFlow()

    private val _localThreadCount = MutableStateFlow(readValidThreadCount())
    val localThreadCount: StateFlow<Int> = _localThreadCount.asStateFlow()

    private val _sttLanguage = MutableStateFlow(readValidSttLanguage())
    val sttLanguage: StateFlow<String> = _sttLanguage.asStateFlow()

    private fun readValidVoice(): String {
        val saved = prefs.getString(KEY_VOICE, SakshamConstants.DEFAULT_VOICE)
        return SakshamConstants.ALL_VOICES.firstOrNull {
            it.equals(saved, ignoreCase = true)
        } ?: SakshamConstants.DEFAULT_VOICE
    }

    private fun readValidContextSize(): Int {
        val saved = prefs.getInt(KEY_LOCAL_CTX, SakshamConstants.DEFAULT_LOCAL_CONTEXT_SIZE)
        return if (saved in SakshamConstants.SUPPORTED_CONTEXT_SIZES) saved else SakshamConstants.DEFAULT_LOCAL_CONTEXT_SIZE
    }

    private fun readValidThreadCount(): Int {
        val saved = prefs.getInt(KEY_LOCAL_THREADS, SakshamConstants.DEFAULT_LOCAL_THREADS)
        return if (saved in SakshamConstants.SUPPORTED_THREAD_COUNTS) saved else SakshamConstants.DEFAULT_LOCAL_THREADS
    }

    private fun readValidSttLanguage(): String {
        val saved = prefs.getString(KEY_STT_LANGUAGE, "auto") ?: "auto"
        return SakshamConstants.SUPPORTED_STT_LANGUAGES.firstOrNull {
            it.equals(saved, ignoreCase = true)
        } ?: "auto"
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

    fun setLocalAiEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCAL_AI_ENABLED, enabled).apply()
        _localAiEnabled.value = enabled
        if (enabled && _engineMode.value == EngineMode.CLOUD) {
            setEngineMode(EngineMode.AUTO)
        } else if (!enabled && _engineMode.value == EngineMode.LOCAL) {
            setEngineMode(EngineMode.CLOUD)
        }
    }

    fun setEngineMode(mode: EngineMode) {
        prefs.edit().putString(KEY_ENGINE_MODE, mode.id).apply()
        _engineMode.value = mode
        if (mode == EngineMode.LOCAL && !_localAiEnabled.value) {
            prefs.edit().putBoolean(KEY_LOCAL_AI_ENABLED, true).apply()
            _localAiEnabled.value = true
        }
    }

    fun setVoiceConversationMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_CONV_MODE, enabled).apply()
        _voiceConversationMode.value = enabled
    }

    fun setLocalContextSize(ctx: Int) {
        val valid = if (ctx in SakshamConstants.SUPPORTED_CONTEXT_SIZES) ctx else SakshamConstants.DEFAULT_LOCAL_CONTEXT_SIZE
        prefs.edit().putInt(KEY_LOCAL_CTX, valid).apply()
        _localContextSize.value = valid
    }

    fun setLocalThreadCount(threads: Int) {
        val valid = if (threads in SakshamConstants.SUPPORTED_THREAD_COUNTS) threads else SakshamConstants.DEFAULT_LOCAL_THREADS
        prefs.edit().putInt(KEY_LOCAL_THREADS, valid).apply()
        _localThreadCount.value = valid
    }

    fun setSttLanguage(lang: String) {
        val valid = SakshamConstants.SUPPORTED_STT_LANGUAGES.firstOrNull {
            it.equals(lang.trim(), ignoreCase = true)
        } ?: "auto"
        prefs.edit().putString(KEY_STT_LANGUAGE, valid).apply()
        _sttLanguage.value = valid
    }

    fun isDarkTheme(): Boolean = _darkTheme.value
    fun isWakeWordEnabled(): Boolean = _wakeWordEnabled.value
    fun isLocalAiEnabled(): Boolean = _localAiEnabled.value
    fun getEngineMode(): EngineMode = _engineMode.value
    fun isVoiceConversationMode(): Boolean = _voiceConversationMode.value
    fun getLocalContextSize(): Int = _localContextSize.value
    fun getLocalThreadCount(): Int = _localThreadCount.value
    fun getSttLanguage(): String = _sttLanguage.value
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
        const val KEY_LOCAL_AI_ENABLED = "local_ai_enabled"
        const val KEY_ENGINE_MODE = "engine_mode"
        const val KEY_VOICE_CONV_MODE = "voice_conversation_mode"
        const val KEY_LOCAL_CTX = "local_context_size"
        const val KEY_LOCAL_THREADS = "local_thread_count"
        const val KEY_STT_LANGUAGE = "stt_language"
    }
}
