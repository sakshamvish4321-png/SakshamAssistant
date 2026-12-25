package com.cailin.assistant.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

data class SecuritySettings(
    val biometricLockEnabled: Boolean = false,
    val biometricTimeoutSec: Int = 0,
    val requireBiometricForApiKey: Boolean = false,
    val privateMode: Boolean = false,
    val autoMemoryEnabled: Boolean = true,
    val confirmCalls: Boolean = true,
    val confirmMessages: Boolean = true,
    val confirmRiskyTaps: Boolean = true,
    val confirmSystemActions: Boolean = false
)

/**
 * Persists all Security & Privacy settings inside the AES-256 EncryptedVault.
 */
class SecurityStore(private val vault: EncryptedVault) {

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<SecuritySettings> = _settings.asStateFlow()

    private val _sessionsToday = MutableStateFlow(readSessionsToday())
    val sessionsToday: StateFlow<Int> = _sessionsToday.asStateFlow()

    val isEncryptionActive: Boolean
        get() = vault.isEncryptionReady()

    fun current(): SecuritySettings = _settings.value

    fun setBiometricLockEnabled(enabled: Boolean) = update {
        vault.putBoolean(KEY_BIO_LOCK, enabled)
        it.copy(biometricLockEnabled = enabled)
    }

    fun setBiometricTimeoutSec(seconds: Int) = update {
        val clean = seconds.coerceAtLeast(0)
        vault.putInt(KEY_BIO_TIMEOUT, clean)
        it.copy(biometricTimeoutSec = clean)
    }

    fun setRequireBiometricForApiKey(required: Boolean) = update {
        vault.putBoolean(KEY_BIO_API_KEY, required)
        it.copy(requireBiometricForApiKey = required)
    }

    fun setPrivateMode(enabled: Boolean) = update {
        vault.putBoolean(KEY_PRIVATE_MODE, enabled)
        it.copy(privateMode = enabled)
    }

    fun setAutoMemoryEnabled(enabled: Boolean) = update {
        vault.putBoolean(KEY_AUTO_MEMORY, enabled)
        it.copy(autoMemoryEnabled = enabled)
    }

    fun setConfirmCalls(enabled: Boolean) = update {
        vault.putBoolean(KEY_CONFIRM_CALLS, enabled)
        it.copy(confirmCalls = enabled)
    }

    fun setConfirmMessages(enabled: Boolean) = update {
        vault.putBoolean(KEY_CONFIRM_SMS, enabled)
        it.copy(confirmMessages = enabled)
    }

    fun setConfirmRiskyTaps(enabled: Boolean) = update {
        vault.putBoolean(KEY_CONFIRM_TAPS, enabled)
        it.copy(confirmRiskyTaps = enabled)
    }

    fun setConfirmSystemActions(enabled: Boolean) = update {
        vault.putBoolean(KEY_CONFIRM_SYSTEM, enabled)
        it.copy(confirmSystemActions = enabled)
    }

    fun recordSessionStart() {
        if (_settings.value.privateMode) return
        val today = LocalDate.now().toString()
        val storedDay = vault.getString(KEY_SESSION_DAY, "")
        val count = if (storedDay == today) vault.getInt(KEY_SESSION_COUNT, 0) + 1 else 1
        vault.putString(KEY_SESSION_DAY, today)
        vault.putInt(KEY_SESSION_COUNT, count)
        _sessionsToday.value = count
    }

    fun resetToDefaults() {
        listOf(
            KEY_BIO_LOCK, KEY_BIO_TIMEOUT, KEY_BIO_API_KEY, KEY_PRIVATE_MODE,
            KEY_AUTO_MEMORY, KEY_CONFIRM_CALLS, KEY_CONFIRM_SMS, KEY_CONFIRM_TAPS,
            KEY_CONFIRM_SYSTEM, KEY_SESSION_DAY, KEY_SESSION_COUNT
        ).forEach { vault.remove(it) }
        _settings.value = SecuritySettings()
        _sessionsToday.value = 0
    }

    private fun readSessionsToday(): Int {
        val today = LocalDate.now().toString()
        return if (vault.getString(KEY_SESSION_DAY, "") == today) {
            vault.getInt(KEY_SESSION_COUNT, 0)
        } else {
            0
        }
    }

    private fun load(): SecuritySettings = SecuritySettings(
        biometricLockEnabled = vault.getBoolean(KEY_BIO_LOCK, false),
        biometricTimeoutSec = vault.getInt(KEY_BIO_TIMEOUT, 0),
        requireBiometricForApiKey = vault.getBoolean(KEY_BIO_API_KEY, false),
        privateMode = vault.getBoolean(KEY_PRIVATE_MODE, false),
        autoMemoryEnabled = vault.getBoolean(KEY_AUTO_MEMORY, true),
        confirmCalls = vault.getBoolean(KEY_CONFIRM_CALLS, true),
        confirmMessages = vault.getBoolean(KEY_CONFIRM_SMS, true),
        confirmRiskyTaps = vault.getBoolean(KEY_CONFIRM_TAPS, true),
        confirmSystemActions = vault.getBoolean(KEY_CONFIRM_SYSTEM, false)
    )

    private inline fun update(block: (SecuritySettings) -> SecuritySettings) {
        _settings.value = block(_settings.value)
    }

    private companion object {
        const val KEY_BIO_LOCK = "sec_bio_lock"
        const val KEY_BIO_TIMEOUT = "sec_bio_timeout_sec"
        const val KEY_BIO_API_KEY = "sec_bio_api_key"
        const val KEY_PRIVATE_MODE = "sec_private_mode"
        const val KEY_AUTO_MEMORY = "sec_auto_memory"
        const val KEY_CONFIRM_CALLS = "sec_confirm_calls"
        const val KEY_CONFIRM_SMS = "sec_confirm_sms"
        const val KEY_CONFIRM_TAPS = "sec_confirm_taps"
        const val KEY_CONFIRM_SYSTEM = "sec_confirm_system"
        const val KEY_SESSION_DAY = "sec_session_day"
        const val KEY_SESSION_COUNT = "sec_session_count"
    }
}
