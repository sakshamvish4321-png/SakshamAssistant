package com.cailin.assistant.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stores the user's Gemini API key strictly in EncryptedSharedPreferences.
 * Never logs or exposes the full key outside explicit network calls.
 */
class ApiKeyStore(context: Context) {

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

    private val _hasKey = MutableStateFlow(false)
    val hasKey: StateFlow<Boolean> = _hasKey.asStateFlow()

    private val _maskedKey = MutableStateFlow("not set")
    val maskedKey: StateFlow<String> = _maskedKey.asStateFlow()

    init {
        refresh()
    }

    fun getKey(): String = runCatching {
        prefs.getString(KEY_GEMINI_API, "")?.trim().orEmpty()
    }.getOrDefault("")

    fun saveKey(raw: String) {
        val clean = raw.trim()
        runCatching {
            prefs.edit().putString(KEY_GEMINI_API, clean).apply()
        }
        refresh()
    }

    fun clearKey() {
        runCatching {
            prefs.edit().remove(KEY_GEMINI_API).apply()
        }
        refresh()
    }

    private fun refresh() {
        val current = getKey()
        _hasKey.value = current.isNotEmpty()
        _maskedKey.value = mask(current)
    }

    private fun mask(key: String): String {
        if (key.isEmpty()) return "not set"
        return if (key.length <= 4) {
            "........$key"
        } else {
            "........${key.takeLast(4)}"
        }
    }

    private companion object {
        const val PREFS_FILE = "cailin_secure_prefs"
        const val KEY_GEMINI_API = "gemini_api_key"
    }
}
