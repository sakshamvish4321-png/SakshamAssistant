package com.cailin.assistant.callscreening

import android.content.Context
import com.cailin.assistant.data.EncryptedVault
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Encrypted local store for AI Call Screening settings, live screened call history,
 * temporary takeover allow-list (anti-loop guard), and DPDP auto-retention purge.
 */
class AiCallScreeningStore(
    context: Context,
    private val vault: EncryptedVault
) {
    private val appContext = context.applicationContext
    private val gson = Gson()
    private val takeoverAllowList = ConcurrentHashMap<String, Long>()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AiCallScreeningSettings> = _settings.asStateFlow()

    private val _records = MutableStateFlow(loadRecords())
    val records: StateFlow<List<ScreenedCallRecord>> = _records.asStateFlow()

    private val _phase0Events = MutableStateFlow<List<Phase0TestEvent>>(emptyList())
    val phase0Events: StateFlow<List<Phase0TestEvent>> = _phase0Events.asStateFlow()

    init {
        purgeExpiredRecords()
    }

    fun currentSettings(): AiCallScreeningSettings = _settings.value

    fun updateSettings(transform: (AiCallScreeningSettings) -> AiCallScreeningSettings) {
        val next = transform(_settings.value).let { s ->
            val maxSec = s.maxCallDurationSec.coerceIn(30, 300)
            val delaySec = s.autoAnswerDelaySec.coerceIn(5, 30)
            val retention = s.recordingRetentionDays.coerceIn(0, 90)
            s.copy(
                autoAnswerDelaySec = delaySec,
                maxCallDurationSec = maxSec,
                recordingRetentionDays = retention,
                aiServiceNumber = s.aiServiceNumber.trim(),
                backendBaseUrl = s.backendBaseUrl.trim().trimEnd('/'),
                backendApiToken = s.backendApiToken.trim(),
                customInstructions = s.customInstructions.trim().take(500),
                quickReplies = s.quickReplies.map { it.trim() }.filter { it.isNotBlank() }.take(10)
                    .ifEmpty { AiCallScreeningSettings.DEFAULT_QUICK_REPLIES }
            )
        }
        _settings.value = next
        vault.putString(KEY_SETTINGS, gson.toJson(next))
    }

    fun allowTakeoverNumberTemporarily(number: String, ttlMs: Long = 120_000L) {
        val key = CallScreeningRules.last10Digits(number)
        if (key.length >= 7) {
            takeoverAllowList[key] = System.currentTimeMillis() + ttlMs
        }
    }

    fun isTemporaryTakeoverAllowed(number: String): Boolean {
        val now = System.currentTimeMillis()
        takeoverAllowList.entries.removeIf { it.value < now }
        val key = CallScreeningRules.last10Digits(number)
        return key.length >= 7 && (takeoverAllowList[key] ?: 0L) >= now
    }

    fun recordPhase0Event(callerNumber: String, actionTaken: String, note: String) {
        val next = (listOf(Phase0TestEvent(System.currentTimeMillis(), callerNumber, actionTaken, note)) +
            _phase0Events.value).take(20)
        _phase0Events.value = next
    }

    fun upsertRecord(record: ScreenedCallRecord) {
        val existing = _records.value.filterNot { it.id == record.id }
        val next = (listOf(record) + existing).take(MAX_RECORDS)
        _records.value = next
        persistRecords(next)
    }

    fun markAllRead() {
        val next = _records.value.map { if (it.unread) it.copy(unread = false) else it }
        _records.value = next
        persistRecords(next)
    }

    fun deleteRecord(id: String) {
        val next = _records.value.filterNot { it.id == id }
        _records.value = next
        persistRecords(next)
    }

    fun deleteAllRecords() {
        _records.value = emptyList()
        vault.putString(KEY_RECORDS, "[]")
    }

    /**
     * DPDP retention enforcement: automatically removes recordings/transcripts older
     * than recordingRetentionDays (or strips recordingUrl if retention == 0).
     */
    fun purgeExpiredRecords(nowMs: Long = System.currentTimeMillis()): Int {
        val days = _settings.value.recordingRetentionDays
        val current = _records.value
        if (current.isEmpty()) return 0

        val next = if (days <= 0) {
            current.map { it.copy(recordingUrl = "") }
        } else {
            val cutoffMs = nowMs - days * 86_400_000L
            current.filter { it.startedAtMs >= cutoffMs }
        }
        val removed = current.size - next.size
        if (removed > 0 || next != current) {
            _records.value = next
            persistRecords(next)
        }
        return removed
    }

    private fun loadSettings(): AiCallScreeningSettings {
        val raw = vault.getString(KEY_SETTINGS, "")
        val parsed = if (raw.isNotBlank()) {
            runCatching { gson.fromJson(raw, AiCallScreeningSettings::class.java) }.getOrNull()
        } else {
            null
        }
        val base = parsed ?: AiCallScreeningSettings()
        return if (base.deviceId.isBlank()) {
            val withId = base.copy(deviceId = UUID.randomUUID().toString())
            vault.putString(KEY_SETTINGS, gson.toJson(withId))
            withId
        } else {
            base
        }
    }

    private fun loadRecords(): List<ScreenedCallRecord> {
        val raw = vault.getString(KEY_RECORDS, "")
        if (raw.isBlank()) return emptyList()
        val type = object : TypeToken<List<ScreenedCallRecord>>() {}.type
        return runCatching { gson.fromJson<List<ScreenedCallRecord>>(raw, type) }.getOrNull()
            ?: emptyList()
    }

    private fun persistRecords(list: List<ScreenedCallRecord>) {
        vault.putString(KEY_RECORDS, gson.toJson(list))
    }

    companion object {
        private const val KEY_SETTINGS = "ai_call_screening_settings_v1"
        private const val KEY_RECORDS = "ai_call_screening_records_v1"
        private const val MAX_RECORDS = 100

        fun purgeForRetention(
            records: List<ScreenedCallRecord>,
            retentionDays: Int,
            nowMs: Long
        ): List<ScreenedCallRecord> {
            if (retentionDays <= 0) return records.map { it.copy(recordingUrl = "") }
            val cutoffMs = nowMs - retentionDays * 86_400_000L
            return records.filter { it.startedAtMs >= cutoffMs }
        }
    }
}
