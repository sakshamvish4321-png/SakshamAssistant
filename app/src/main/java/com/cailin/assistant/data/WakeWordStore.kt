package com.cailin.assistant.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class WakeListeningMode(val label: String, val yieldMs: Long) {
    ALWAYS_ON("always-on", 0L),
    LOW_POWER("low-power", 20L),
    TAP_ONLY("tap-only", -1L)
}

data class WakeWordEntry(
    val id: String = UUID.randomUUID().toString().take(8),
    val phrase: String,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val language: String = "auto"
)

data class WakeWordConfig(
    val entries: List<WakeWordEntry> = defaultEntries(),
    val sensitivity: Float = 0.78f,
    val language: String = "auto",
    val listeningMode: WakeListeningMode = WakeListeningMode.ALWAYS_ON,
    val playActivationSound: Boolean = true,
    val autoRestartAfterWake: Boolean = true
) {
    companion object {
        fun defaultEntries(): List<WakeWordEntry> = listOf(
            WakeWordEntry(id = "ww_hey", phrase = "hey cailin", enabled = true, isDefault = true),
            WakeWordEntry(id = "ww_ok", phrase = "ok cailin", enabled = false, isDefault = false),
            WakeWordEntry(id = "ww_hi", phrase = "hi cailin", enabled = false, isDefault = false),
            WakeWordEntry(id = "ww_hello", phrase = "hello cailin", enabled = false, isDefault = false)
        )
    }
}

/**
 * Encrypted persistent store for multiple & custom wake words, sensitivity,
 * language selection, listening mode, activation sound, and auto-restart preference.
 */
class WakeWordStore(private val vault: EncryptedVault) {

    private val gson = Gson()
    private val _config = MutableStateFlow(load())
    val config: StateFlow<WakeWordConfig> = _config.asStateFlow()

    fun current(): WakeWordConfig = _config.value

    fun addEntry(phrase: String, language: String = "auto"): WakeWordEntry? {
        val clean = sanitizePhrase(phrase)
        if (clean.isEmpty()) return null
        val cur = _config.value
        if (cur.entries.any { it.phrase.equals(clean, ignoreCase = true) }) return null
        val entry = WakeWordEntry(
            phrase = clean,
            enabled = true,
            isDefault = cur.entries.none { it.isDefault },
            language = language.trim().ifEmpty { "auto" }
        )
        val next = cur.entries + entry
        saveEntries(next)
        return entry
    }

    fun editEntry(id: String, newPhrase: String, language: String? = null): Boolean {
        val clean = sanitizePhrase(newPhrase)
        if (clean.isEmpty()) return false
        val next = _config.value.entries.map { entry ->
            if (entry.id == id) {
                entry.copy(
                    phrase = clean,
                    language = language?.trim()?.ifEmpty { "auto" } ?: entry.language
                )
            } else entry
        }
        saveEntries(next)
        return true
    }

    fun deleteEntry(id: String): Boolean {
        val cur = _config.value.entries
        if (cur.size <= 1) return false
        val remaining = cur.filterNot { it.id == id }
        val fixed = if (remaining.none { it.isDefault } && remaining.isNotEmpty()) {
            remaining.mapIndexed { idx, e -> if (idx == 0) e.copy(isDefault = true) else e }
        } else remaining
        saveEntries(fixed)
        return true
    }

    fun toggleEntry(id: String) {
        val next = _config.value.entries.map {
            if (it.id == id) it.copy(enabled = !it.enabled) else it
        }
        saveEntries(next)
    }

    fun setDefault(id: String) {
        val next = _config.value.entries.map {
            it.copy(isDefault = it.id == id, enabled = if (it.id == id) true else it.enabled)
        }
        saveEntries(next)
    }

    fun setSensitivity(value: Float) {
        val clamped = value.coerceIn(0.30f, 1.0f)
        vault.putFloat(KEY_SENSITIVITY, clamped)
        _config.value = _config.value.copy(sensitivity = clamped)
    }

    fun setLanguage(language: String) {
        val clean = language.trim().ifEmpty { "auto" }
        vault.putString(KEY_LANGUAGE, clean)
        _config.value = _config.value.copy(language = clean)
    }

    fun setListeningMode(mode: WakeListeningMode) {
        vault.putString(KEY_LISTENING_MODE, mode.name)
        _config.value = _config.value.copy(listeningMode = mode)
    }

    fun setPlayActivationSound(enabled: Boolean) {
        vault.putBoolean(KEY_ACTIVATION_SOUND, enabled)
        _config.value = _config.value.copy(playActivationSound = enabled)
    }

    fun setAutoRestartAfterWake(enabled: Boolean) {
        vault.putBoolean(KEY_AUTO_RESTART, enabled)
        _config.value = _config.value.copy(autoRestartAfterWake = enabled)
    }

    fun enforceHeyCailinOnlyDefaults() {
        val secondaryDefaultIds = setOf("ww_ok", "ww_hi", "ww_hello")
        val next = _config.value.entries.map { entry ->
            when {
                entry.id == "ww_hey" -> entry.copy(enabled = true, isDefault = true)
                entry.id in secondaryDefaultIds -> entry.copy(enabled = false, isDefault = false)
                else -> entry
            }
        }
        saveEntries(next)
    }

    fun getActivePhrases(): List<String> =
        _config.value.entries
            .filter { it.enabled }
            .map { it.phrase.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

    private fun saveEntries(list: List<WakeWordEntry>) {
        vault.putString(KEY_ENTRIES_JSON, gson.toJson(list))
        _config.value = _config.value.copy(entries = list)
    }

    private fun load(): WakeWordConfig {
        val raw = vault.getString(KEY_ENTRIES_JSON, "")
        val entries = runCatching {
            if (raw.isBlank()) WakeWordConfig.defaultEntries()
            else {
                val type = object : TypeToken<List<WakeWordEntry>>() {}.type
                gson.fromJson<List<WakeWordEntry>>(raw, type).orEmpty()
                    .ifEmpty { WakeWordConfig.defaultEntries() }
            }
        }.getOrDefault(WakeWordConfig.defaultEntries())

        val modeName = vault.getString(KEY_LISTENING_MODE, WakeListeningMode.ALWAYS_ON.name)
        val mode = WakeListeningMode.entries.firstOrNull { it.name == modeName }
            ?: WakeListeningMode.ALWAYS_ON

        return WakeWordConfig(
            entries = entries,
            sensitivity = vault.getFloat(KEY_SENSITIVITY, 0.78f).coerceIn(0.30f, 1.0f),
            language = vault.getString(KEY_LANGUAGE, "auto"),
            listeningMode = mode,
            playActivationSound = vault.getBoolean(KEY_ACTIVATION_SOUND, true),
            autoRestartAfterWake = vault.getBoolean(KEY_AUTO_RESTART, true)
        )
    }

    companion object {
        private const val KEY_ENTRIES_JSON = "ww_entries_json"
        private const val KEY_SENSITIVITY = "ww_sensitivity"
        private const val KEY_LANGUAGE = "ww_language"
        private const val KEY_LISTENING_MODE = "ww_listening_mode"
        private const val KEY_ACTIVATION_SOUND = "ww_activation_sound"
        private const val KEY_AUTO_RESTART = "ww_auto_restart"

        fun sanitizePhrase(raw: String): String = PersonalizationStore.sanitizeWakePhrase(raw)
    }
}
