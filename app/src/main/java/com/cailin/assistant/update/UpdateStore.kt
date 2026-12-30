package com.cailin.assistant.update

import android.content.Context
import com.cailin.assistant.data.EncryptedVault
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists OTA Update settings, cached latest manifest, encrypted optional GitHub token,
 * and update/migration history.
 */
class UpdateStore(
    context: Context,
    private val vault: EncryptedVault
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<UpdateSettings> = _settings.asStateFlow()

    private val _latestManifest = MutableStateFlow(loadCachedManifest())
    val latestManifest: StateFlow<UpdateManifest?> = _latestManifest.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<UpdateHistoryEntry>> = _history.asStateFlow()

    fun currentSettings(): UpdateSettings = _settings.value

    fun setAutoCheckEnabled(enabled: Boolean) = updateSettings {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
        it.copy(autoCheckEnabled = enabled)
    }

    fun setWifiOnlyDownload(wifiOnly: Boolean) = updateSettings {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
        it.copy(wifiOnlyDownload = wifiOnly)
    }

    fun setNotificationsEnabled(enabled: Boolean) = updateSettings {
        prefs.edit().putBoolean(KEY_NOTIFS_ENABLED, enabled).apply()
        it.copy(notificationsEnabled = enabled)
    }

    fun setSourceType(type: UpdateSourceType) = updateSettings {
        prefs.edit().putString(KEY_SOURCE_TYPE, type.name).apply()
        it.copy(sourceType = type)
    }

    fun setCustomManifestUrl(url: String) = updateSettings {
        val clean = url.trim().take(400)
        prefs.edit().putString(KEY_CUSTOM_URL, clean).apply()
        it.copy(customManifestUrl = clean)
    }

    fun setGithubRepo(repo: String) = updateSettings {
        val clean = repo.trim()
            .removePrefix("https://github.com/")
            .trim('/')
            .ifBlank { DEFAULT_REPO }
            .take(120)
        prefs.edit().putString(KEY_GITHUB_REPO, clean).apply()
        it.copy(githubRepo = clean)
    }

    fun setGithubToken(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) {
            vault.remove(KEY_OTA_GITHUB_TOKEN)
        } else {
            vault.putString(KEY_OTA_GITHUB_TOKEN, clean)
        }
        updateSettings { it.copy(hasGithubToken = clean.isNotEmpty()) }
    }

    fun getGithubToken(): String = vault.getString(KEY_OTA_GITHUB_TOKEN, "").trim()

    fun setCheckIntervalHours(hours: Int) = updateSettings {
        val clamped = hours.coerceIn(6, 168)
        prefs.edit().putInt(KEY_INTERVAL_HOURS, clamped).apply()
        it.copy(checkIntervalHours = clamped)
    }

    fun recordCheckTimestamp(nowMs: Long = System.currentTimeMillis()) = updateSettings {
        prefs.edit().putLong(KEY_LAST_CHECKED_MS, nowMs).apply()
        it.copy(lastCheckedAtMs = nowMs)
    }

    fun remindLater(hours: Int = 24) = updateSettings {
        val until = System.currentTimeMillis() + hours.coerceAtLeast(1) * 3_600_000L
        prefs.edit().putLong(KEY_REMIND_LATER_MS, until).apply()
        it.copy(remindLaterUntilMs = until)
    }

    fun saveManifest(manifest: UpdateManifest?) {
        _latestManifest.value = manifest
        if (manifest == null) {
            prefs.edit().remove(KEY_CACHED_MANIFEST).apply()
        } else {
            prefs.edit().putString(KEY_CACHED_MANIFEST, gson.toJson(manifest)).apply()
        }
    }

    fun recordHistory(versionCode: Long, versionName: String, status: String, details: String) {
        val entry = UpdateHistoryEntry(
            versionCode = versionCode,
            versionName = versionName,
            status = status,
            details = details.take(240)
        )
        val next = (listOf(entry) + _history.value).take(25)
        _history.value = next
        vault.putString(KEY_UPDATE_HISTORY, gson.toJson(next))
    }

    private inline fun updateSettings(block: (UpdateSettings) -> UpdateSettings) {
        _settings.value = block(_settings.value)
    }

    private fun loadSettings(): UpdateSettings {
        val sourceRaw = prefs.getString(KEY_SOURCE_TYPE, UpdateSourceType.GITHUB_RELEASES.name)
        val source = UpdateSourceType.entries.firstOrNull { it.name == sourceRaw }
            ?: UpdateSourceType.GITHUB_RELEASES
        return UpdateSettings(
            autoCheckEnabled = prefs.getBoolean(KEY_AUTO_CHECK, true),
            wifiOnlyDownload = prefs.getBoolean(KEY_WIFI_ONLY, false),
            notificationsEnabled = prefs.getBoolean(KEY_NOTIFS_ENABLED, true),
            sourceType = source,
            customManifestUrl = prefs.getString(KEY_CUSTOM_URL, "").orEmpty(),
            githubRepo = prefs.getString(KEY_GITHUB_REPO, DEFAULT_REPO).orEmpty().ifBlank { DEFAULT_REPO },
            hasGithubToken = vault.getString(KEY_OTA_GITHUB_TOKEN, "").isNotBlank(),
            checkIntervalHours = prefs.getInt(KEY_INTERVAL_HOURS, 12).coerceIn(6, 168),
            lastCheckedAtMs = prefs.getLong(KEY_LAST_CHECKED_MS, 0L),
            remindLaterUntilMs = prefs.getLong(KEY_REMIND_LATER_MS, 0L)
        )
    }

    private fun loadCachedManifest(): UpdateManifest? = runCatching {
        val raw = prefs.getString(KEY_CACHED_MANIFEST, "").orEmpty()
        if (raw.isBlank()) null else gson.fromJson(raw, UpdateManifest::class.java)
    }.getOrNull()

    private fun loadHistory(): List<UpdateHistoryEntry> = runCatching {
        val raw = vault.getString(KEY_UPDATE_HISTORY, "")
        if (raw.isBlank()) emptyList()
        else gson.fromJson<List<UpdateHistoryEntry>>(
            raw,
            object : TypeToken<List<UpdateHistoryEntry>>() {}.type
        ).orEmpty()
    }.getOrDefault(emptyList())

    private companion object {
        const val DEFAULT_REPO = "sakshamvish4321-png/SakshamAssistant"
        const val PREFS_NAME = "cailin_ota_prefs"
        const val KEY_AUTO_CHECK = "ota_auto_check"
        const val KEY_WIFI_ONLY = "ota_wifi_only"
        const val KEY_NOTIFS_ENABLED = "ota_notifs_enabled"
        const val KEY_SOURCE_TYPE = "ota_source_type"
        const val KEY_CUSTOM_URL = "ota_custom_url"
        const val KEY_GITHUB_REPO = "ota_github_repo"
        const val KEY_INTERVAL_HOURS = "ota_interval_hours"
        const val KEY_LAST_CHECKED_MS = "ota_last_checked_ms"
        const val KEY_REMIND_LATER_MS = "ota_remind_later_ms"
        const val KEY_CACHED_MANIFEST = "ota_cached_manifest"
        const val KEY_UPDATE_HISTORY = "ota_update_history_json"
        const val KEY_OTA_GITHUB_TOKEN = "ota_github_pat"
    }
}
