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

    private val _startOnBoot = MutableStateFlow(prefs.getBoolean(KEY_START_ON_BOOT, true))
    val startOnBoot: StateFlow<Boolean> = _startOnBoot.asStateFlow()

    private val _continuousListening = MutableStateFlow(prefs.getBoolean(KEY_VOICE_CONV_MODE, true))
    val continuousListening: StateFlow<Boolean> = _continuousListening.asStateFlow()

    private val _voiceSpeed = MutableStateFlow(prefs.getFloat(KEY_VOICE_SPEED, 1.0f))
    val voiceSpeed: StateFlow<Float> = _voiceSpeed.asStateFlow()

    private val _voicePitch = MutableStateFlow(prefs.getFloat(KEY_VOICE_PITCH, 1.04f))
    val voicePitch: StateFlow<Float> = _voicePitch.asStateFlow()

    private val _sakuraEnabled = MutableStateFlow(prefs.getBoolean(KEY_SAKURA_ENABLED, true))
    val sakuraEnabled: StateFlow<Boolean> = _sakuraEnabled.asStateFlow()

    private val _sakuraPerformanceMode = MutableStateFlow(prefs.getString(KEY_SAKURA_PERF, "high") ?: "high")
    val sakuraPerformanceMode: StateFlow<String> = _sakuraPerformanceMode.asStateFlow()

    private val _reducedMotion = MutableStateFlow(prefs.getBoolean(KEY_REDUCED_MOTION, false))
    val reducedMotion: StateFlow<Boolean> = _reducedMotion.asStateFlow()

    private val _wakeScreenOnHeyCailin = MutableStateFlow(prefs.getBoolean(KEY_WAKE_SCREEN_ON_HEY, true))
    val wakeScreenOnHeyCailin: StateFlow<Boolean> = _wakeScreenOnHeyCailin.asStateFlow()

    private val _autoDismissSwipeLock = MutableStateFlow(prefs.getBoolean(KEY_AUTO_DISMISS_SWIPE, true))
    val autoDismissSwipeLock: StateFlow<Boolean> = _autoDismissSwipeLock.asStateFlow()

    private val _lockscreenQuickAssist = MutableStateFlow(prefs.getBoolean(KEY_LOCKSCREEN_QUICK_ASSIST, true))
    val lockscreenQuickAssist: StateFlow<Boolean> = _lockscreenQuickAssist.asStateFlow()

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

    fun isVoiceConversationMode(): Boolean = _continuousListening.value
    fun setVoiceConversationMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_CONV_MODE, enabled).apply()
        _continuousListening.value = enabled
    }
    fun getSttLanguage(): String = prefs.getString(KEY_STT_LANG, "auto") ?: "auto"
    fun setSttLanguage(lang: String) {
        prefs.edit().putString(KEY_STT_LANG, lang.trim().ifEmpty { "auto" }).apply()
    }

    fun isStartOnBootEnabled(): Boolean = _startOnBoot.value
    fun setStartOnBootEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_START_ON_BOOT, enabled).apply()
        _startOnBoot.value = enabled
    }

    fun getVoiceSpeed(): Float = _voiceSpeed.value
    fun setVoiceSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.70f, 1.40f)
        prefs.edit().putFloat(KEY_VOICE_SPEED, clamped).apply()
        _voiceSpeed.value = clamped
    }

    fun getVoicePitch(): Float = _voicePitch.value
    fun setVoicePitch(pitch: Float) {
        val clamped = pitch.coerceIn(0.80f, 1.25f)
        prefs.edit().putFloat(KEY_VOICE_PITCH, clamped).apply()
        _voicePitch.value = clamped
    }

    fun isSakuraEnabled(): Boolean = _sakuraEnabled.value
    fun setSakuraEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SAKURA_ENABLED, enabled).apply()
        _sakuraEnabled.value = enabled
    }

    fun getSakuraPerformanceMode(): String = _sakuraPerformanceMode.value
    fun setSakuraPerformanceMode(mode: String) {
        val clean = mode.trim().lowercase().takeIf { it in setOf("high", "balanced", "low") } ?: "high"
        prefs.edit().putString(KEY_SAKURA_PERF, clean).apply()
        _sakuraPerformanceMode.value = clean
    }

    fun isReducedMotion(): Boolean = _reducedMotion.value
    fun setReducedMotion(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REDUCED_MOTION, enabled).apply()
        _reducedMotion.value = enabled
    }

    fun isWakeScreenOnHeyCailin(): Boolean = _wakeScreenOnHeyCailin.value
    fun setWakeScreenOnHeyCailin(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_SCREEN_ON_HEY, enabled).apply()
        _wakeScreenOnHeyCailin.value = enabled
    }

    fun isAutoDismissSwipeLock(): Boolean = _autoDismissSwipeLock.value
    fun setAutoDismissSwipeLock(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DISMISS_SWIPE, enabled).apply()
        _autoDismissSwipeLock.value = enabled
    }

    fun isLockscreenQuickAssist(): Boolean = _lockscreenQuickAssist.value
    fun setLockscreenQuickAssist(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCKSCREEN_QUICK_ASSIST, enabled).apply()
        _lockscreenQuickAssist.value = enabled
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
        const val KEY_STT_LANG = "stt_language"
        const val KEY_START_ON_BOOT = "start_on_boot"
        const val KEY_VOICE_SPEED = "voice_speed"
        const val KEY_VOICE_PITCH = "voice_pitch"
        const val KEY_SAKURA_ENABLED = "sakura_enabled"
        const val KEY_SAKURA_PERF = "sakura_perf_mode"
        const val KEY_REDUCED_MOTION = "reduced_motion"
        const val KEY_WAKE_SCREEN_ON_HEY = "wake_screen_on_hey_cailin"
        const val KEY_AUTO_DISMISS_SWIPE = "auto_dismiss_swipe_lock"
        const val KEY_LOCKSCREEN_QUICK_ASSIST = "lockscreen_quick_assist"
    }
}
