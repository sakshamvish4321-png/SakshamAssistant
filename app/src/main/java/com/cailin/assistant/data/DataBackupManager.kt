package com.cailin.assistant.data

import android.content.Context
import android.net.Uri
import com.cailin.assistant.update.VersionManager
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.time.Instant

enum class DeletionScope(val label: String) {
    MEMORIES("memories only"),
    PERSONALIZATION("personalization & commands"),
    VOICE_PRINT("enrolled voiceprint"),
    API_KEY("gemini api key"),
    ALL("all local data")
}

data class LlmModelBackup(
    val geminiLiveModel: String = CailinConstants.DEFAULT_GEMINI_LIVE_MODEL,
    val geminiFastModel: String = CailinConstants.DEFAULT_GEMINI_FAST_MODEL,
    val geminiReasoningModel: String = CailinConstants.DEFAULT_GEMINI_REASONING_MODEL,
    val preferredProvider: String = LlmProviderType.GEMINI.name,
    val routingMode: String = AiRoutingMode.AUTO_SMART.name
)

data class BackupImportOutcome(
    val ok: Boolean,
    val restoredMemories: Int = 0,
    val restoredCommands: Int = 0,
    val message: String = ""
)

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
    val security: SecuritySettings,
    val llmModels: LlmModelBackup? = null
)

/**
 * Handles privacy-safe JSON/AES-256 encrypted export and restore
 * (never includes API keys or raw voiceprints) plus granular/complete local data deletion.
 */
class DataBackupManager(
    private val context: Context,
    private val preferences: CailinPreferences,
    private val personalizationStore: PersonalizationStore,
    private val memoryStore: MemoryStore,
    private val securityStore: SecurityStore,
    private val voicePrintStore: VoicePrintStore,
    private val apiKeyStore: ApiKeyStore,
    private val llmProviderStore: LlmProviderStore? = null
) {
    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun buildExportJson(): String {
        val llmCfg = llmProviderStore?.current()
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
            security = securityStore.current(),
            llmModels = llmCfg?.let {
                LlmModelBackup(
                    geminiLiveModel = it.geminiLiveModel,
                    geminiFastModel = it.geminiFastModel,
                    geminiReasoningModel = it.geminiReasoningModel,
                    preferredProvider = it.preferredProvider.name,
                    routingMode = it.routingMode.name
                )
            }
        )
        return gson.toJson(payload)
    }

    fun importFromJson(rawContent: String, passphrase: String? = null): BackupImportOutcome {
        return runCatching {
            val trimmed = rawContent.trim()
            if (trimmed.isEmpty()) {
                return BackupImportOutcome(false, message = "Backup file is empty")
            }
            val rootObj = JsonParser.parseString(trimmed).asJsonObject
            val plainJson = if (rootObj.get("format")?.asString == "cailin_encrypted_backup_v1") {
                val pass = passphrase?.trim().orEmpty()
                if (pass.isEmpty()) {
                    return BackupImportOutcome(false, message = "Enter passphrase to decrypt backup")
                }
                EncryptedVault.decryptWithPassphrase(trimmed, pass)
            } else {
                trimmed
            }
            val payload = gson.fromJson(plainJson, CailinExportPayload::class.java)
                ?: return BackupImportOutcome(false, message = "Invalid backup payload")

            if (payload.userName.isNotBlank()) preferences.setUserName(payload.userName)
            if (payload.language.isNotBlank()) preferences.setLanguage(payload.language)
            if (payload.voice.isNotBlank()) preferences.setVoice(payload.voice)

            personalizationStore.setPersonality(
                payload.personalization.personalityPreset,
                payload.personalization.customPersonalityPrompt
            )
            personalizationStore.setThemePreset(payload.personalization.themePreset)
            if (payload.personalization.themePreset == ThemePreset.CUSTOM) {
                personalizationStore.setCustomAccentHex(payload.personalization.customAccentHex)
            }
            personalizationStore.setOrbConfig(
                payload.personalization.orbStyle,
                payload.personalization.orbColorMode,
                payload.personalization.orbSpeedScale
            )
            personalizationStore.setWakeWordConfig(
                payload.personalization.customWakePhrases,
                payload.personalization.keepDefaultWakeWords
            )
            personalizationStore.setGreetingConfig(
                payload.personalization.greetingsEnabled,
                payload.personalization.speakGreetingOnStart,
                payload.personalization.customGreetingTemplate
            )
            personalizationStore.setDashboardEnabled(payload.personalization.dashboardEnabled)

            var restoredCmds = 0
            val existingTriggers = personalizationStore.commands.value.map { it.trigger.lowercase() }.toSet()
            payload.customCommands.forEach { cmd ->
                if (cmd.trigger.isNotBlank() && cmd.trigger.lowercase() !in existingTriggers) {
                    personalizationStore.addCommand(cmd.trigger, cmd.actionType, cmd.payload)
                    restoredCmds++
                }
            }

            var restoredMem = 0
            payload.memories.asReversed().forEach { mem ->
                if (mem.fact.isNotBlank()) {
                    memoryStore.addMemory(mem.fact, mem.category)
                    restoredMem++
                }
            }

            securityStore.setConfirmCalls(payload.security.confirmCalls)
            securityStore.setConfirmMessages(payload.security.confirmMessages)
            securityStore.setConfirmRiskyTaps(payload.security.confirmRiskyTaps)
            securityStore.setConfirmSystemActions(payload.security.confirmSystemActions)
            securityStore.setAutoMemoryEnabled(payload.security.autoMemoryEnabled)

            payload.llmModels?.let { m ->
                llmProviderStore?.setGeminiModels(m.geminiFastModel, m.geminiReasoningModel, m.geminiLiveModel)
                LlmProviderType.entries.firstOrNull { it.name == m.preferredProvider }
                    ?.let { llmProviderStore?.setPreferredProvider(it) }
                AiRoutingMode.entries.firstOrNull { it.name == m.routingMode }
                    ?.let { llmProviderStore?.setRoutingMode(it) }
            }

            BackupImportOutcome(
                ok = true,
                restoredMemories = restoredMem,
                restoredCommands = restoredCmds,
                message = "restored $restoredMem memories & $restoredCmds commands"
            )
        }.getOrElse { err ->
            BackupImportOutcome(false, message = "restore failed: ${err.message ?: "invalid file"}")
        }
    }

    fun importFromUri(uri: Uri, passphrase: String? = null): BackupImportOutcome {
        return runCatching {
            val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            } ?: return BackupImportOutcome(false, message = "Could not read backup file")
            importFromJson(content, passphrase)
        }.getOrElse { err ->
            BackupImportOutcome(false, message = "restore failed: ${err.message}")
        }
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
