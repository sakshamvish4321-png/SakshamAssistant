package com.cailin.assistant.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stores the enrolled speaker voiceprint (centroid + multi-sample templates)
 * and Gemini-style Voice Match settings securely inside EncryptedSharedPreferences.
 */
class VoicePrintStore(context: Context) {

    private val gson = Gson()
    private val prefs by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val _hasVoicePrint = MutableStateFlow(false)
    val hasVoicePrint: StateFlow<Boolean> = _hasVoicePrint.asStateFlow()

    private val _voiceMatchEnabled = MutableStateFlow(false)
    val voiceMatchEnabled: StateFlow<Boolean> = _voiceMatchEnabled.asStateFlow()

    private val _wakeGuardEnabled = MutableStateFlow(false)
    val wakeGuardEnabled: StateFlow<Boolean> = _wakeGuardEnabled.asStateFlow()

    private val _threshold = MutableStateFlow(DEFAULT_THRESHOLD)
    val threshold: StateFlow<Float> = _threshold.asStateFlow()

    init {
        refresh()
    }

    fun getEmbedding(): FloatArray? = runCatching {
        val raw = prefs.getString(KEY_EMBEDDING, "").orEmpty()
        if (raw.isBlank()) return@runCatching null
        val type = object : TypeToken<List<Float>>() {}.type
        val list: List<Float> = gson.fromJson(raw, type) ?: return@runCatching null
        if (list.isEmpty()) null else list.toFloatArray()
    }.getOrNull()

    fun getTemplates(): List<FloatArray> = runCatching {
        val raw = prefs.getString(KEY_TEMPLATES, "").orEmpty()
        if (raw.isBlank()) return@runCatching emptyList()
        val type = object : TypeToken<List<List<Float>>>() {}.type
        val list: List<List<Float>> = gson.fromJson(raw, type) ?: return@runCatching emptyList()
        list.mapNotNull { row -> if (row.isEmpty()) null else row.toFloatArray() }
    }.getOrDefault(emptyList())

    fun saveEmbedding(embedding: FloatArray, enableUnlock: Boolean = true) {
        saveTemplates(listOf(embedding), embedding, enableUnlock)
    }

    fun saveTemplates(
        templates: List<FloatArray>,
        centroid: FloatArray,
        enableUnlock: Boolean = true
    ) {
        val centroidJson = gson.toJson(centroid.toList())
        val templatesJson = gson.toJson(templates.take(4).map { it.toList() })
        runCatching {
            prefs.edit()
                .putString(KEY_EMBEDDING, centroidJson)
                .putString(KEY_TEMPLATES, templatesJson)
                .putLong(KEY_ENROLLED_AT, System.currentTimeMillis())
                .putBoolean(KEY_UNLOCK_ENABLED, enableUnlock)
                .apply()
        }
        refresh()
    }

    fun clearEmbedding() {
        runCatching {
            prefs.edit()
                .remove(KEY_EMBEDDING)
                .remove(KEY_TEMPLATES)
                .remove(KEY_ENROLLED_AT)
                .putBoolean(KEY_UNLOCK_ENABLED, false)
                .putBoolean(KEY_WAKE_GUARD_ENABLED, false)
                .apply()
        }
        refresh()
    }

    fun setVoiceMatchEnabled(enabled: Boolean) {
        val effective = enabled && getEmbedding() != null
        runCatching {
            prefs.edit().putBoolean(KEY_UNLOCK_ENABLED, effective).apply()
        }
        refresh()
    }

    fun setWakeGuardEnabled(enabled: Boolean) {
        val effective = enabled && getEmbedding() != null
        runCatching {
            prefs.edit().putBoolean(KEY_WAKE_GUARD_ENABLED, effective).apply()
        }
        refresh()
    }

    fun setThreshold(value: Float) {
        val clamped = value.coerceIn(0.55f, 0.88f)
        runCatching {
            prefs.edit().putFloat(KEY_THRESHOLD, clamped).apply()
        }
        refresh()
    }

    fun isVoiceMatchEnabled(): Boolean = _voiceMatchEnabled.value && _hasVoicePrint.value
    fun isWakeGuardEnabled(): Boolean = _wakeGuardEnabled.value && _hasVoicePrint.value
    fun getThreshold(): Float = _threshold.value

    private fun refresh() {
        val hasEmb = getEmbedding() != null
        _hasVoicePrint.value = hasEmb
        _voiceMatchEnabled.value = hasEmb && runCatching {
            prefs.getBoolean(KEY_UNLOCK_ENABLED, false)
        }.getOrDefault(false)
        _wakeGuardEnabled.value = hasEmb && runCatching {
            prefs.getBoolean(KEY_WAKE_GUARD_ENABLED, false)
        }.getOrDefault(false)
        _threshold.value = runCatching {
            prefs.getFloat(KEY_THRESHOLD, DEFAULT_THRESHOLD)
        }.getOrDefault(DEFAULT_THRESHOLD).coerceIn(0.55f, 0.88f)
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.68f
        private const val PREFS_FILE = "cailin_voice_secure_prefs"
        private const val KEY_EMBEDDING = "voiceprint_embedding"
        private const val KEY_TEMPLATES = "voiceprint_templates"
        private const val KEY_ENROLLED_AT = "voiceprint_enrolled_at"
        private const val KEY_UNLOCK_ENABLED = "voice_match_unlock_enabled"
        private const val KEY_WAKE_GUARD_ENABLED = "voice_match_wake_guard_enabled"
        private const val KEY_THRESHOLD = "voice_match_threshold"
    }
}
