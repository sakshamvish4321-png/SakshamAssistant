package com.cailin.assistant.data

import android.content.Context
import android.net.Uri
import com.cailin.assistant.update.VersionManager
import com.google.gson.GsonBuilder
import java.time.Instant

enum class DeletionScope(val label: String) {
    MEMORIES("memories only"),
    PERSONALIZATION("personalization & commands"),
    VOICE_PRINT("enrolled voiceprint"),
    API_KEY("gemini api key"),
    ALL("all local data")
}

data class CailinExportPayload(
    val exportedAt: String,
    val appVersion: String,
    val note: String,
    val userName: String,
    val language: String,
    val voice: String,
    val personalization: PersonalizationSettings,
    val customCommands: List<CustomCommand>,
    val memories: List<MemoryEntry>,
    val security: SecuritySettings
)

/**
 * Handles privacy-safe JSON/AES-256 encrypted export (never includes API keys or raw voiceprints)
 * and granular or complete local data deletion.
 */
class DataBackupManager(
    private val context: Context,
    private val preferences: CailinPreferences,
    private val personalizationStore: PersonalizationStore,
    private val memoryStore: MemoryStore,
    private val securityStore: SecurityStore,
    private val voicePrintStore: VoicePrintStore,
    private val apiKeyStore: ApiKeyStore
) {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun buildExportJson(): String {
        val payload = CailinExportPayload(
            exportedAt = Instant.now().toString(),
            appVersion = VersionManager.getInstalledInfo(context).versionName,
            note = "Gemini API key and raw voiceprint embeddings are intentionally excluded for security.",
            userName = preferences.getUserName(),
            language = preferences.getLanguage(),
            voice = preferences.getVoice(),
            personalization = personalizationStore.current(),
            customCommands = personalizationStore.commands.value,
            memories = memoryStore.getAll(),
            security = securityStore.current()
        )
        return gson.toJson(payload)
    }

    fun exportToUri(uri: Uri, passphrase: String?): Boolean {
        return runCatching {
            val plain = buildExportJson()
            val content = if (!passphrase.isNullOrBlank()) {
                EncryptedVault.encryptWithPassphrase(plain, passphrase)
            } else {
                plain
            }
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(content.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: return false
            true
        }.getOrDefault(false)
    }

    fun deleteData(scope: DeletionScope) {
        when (scope) {
            DeletionScope.MEMORIES -> memoryStore.clearAll()
            DeletionScope.PERSONALIZATION -> {
                preferences.setUserName("")
                preferences.setLanguage("auto")
                personalizationStore.clearAll()
            }
            DeletionScope.VOICE_PRINT -> voicePrintStore.clearEmbedding()
            DeletionScope.API_KEY -> apiKeyStore.clearKey()
            DeletionScope.ALL -> {
                memoryStore.clearAll()
                personalizationStore.clearAll()
                securityStore.resetToDefaults()
                voicePrintStore.clearEmbedding()
                apiKeyStore.clearKey()
                preferences.resetAll()
            }
        }
    }
}
