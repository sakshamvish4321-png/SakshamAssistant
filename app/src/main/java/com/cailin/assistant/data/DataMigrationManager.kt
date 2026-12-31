package com.cailin.assistant.data

import android.content.Context
import com.cailin.assistant.assistant.CallNotesStore
import com.cailin.assistant.update.UpdateStore
import com.cailin.assistant.update.VersionManager

data class MigrationOutcome(
    val previousSchemaVersion: Int,
    val currentSchemaVersion: Int,
    val upgradedAppFromCode: Long,
    val upgradedAppToCode: Long,
    val migratedSuccessfully: Boolean,
    val note: String
)

/**
 * Runs non-destructive, idempotent schema and version migrations after in-place APK upgrades.
 * Never wipes user settings, chat history, memories, wake words, or notes.
 */
object DataMigrationManager {

    const val CURRENT_SCHEMA_VERSION = 7
    private const val PREFS_NAME = "cailin_migration_meta"
    private const val KEY_SCHEMA_VERSION = "schema_version"
    private const val KEY_LAST_APP_VERSION_CODE = "last_app_version_code"
    private const val KEY_LAST_APP_VERSION_NAME = "last_app_version_name"

    fun runMigrationsIfNeeded(
        context: Context,
        preferences: CailinPreferences,
        memoryStore: MemoryStore,
        wakeWordStore: WakeWordStore,
        callNotesStore: CallNotesStore,
        updateStore: UpdateStore
    ): MigrationOutcome {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val installed = VersionManager.getInstalledInfo(context)
        val prevSchema = prefs.getInt(KEY_SCHEMA_VERSION, 0)
        val prevAppCode = prefs.getLong(KEY_LAST_APP_VERSION_CODE, 0L)

        if (prevSchema >= CURRENT_SCHEMA_VERSION && prevAppCode == installed.versionCode) {
            return MigrationOutcome(
                previousSchemaVersion = prevSchema,
                currentSchemaVersion = CURRENT_SCHEMA_VERSION,
                upgradedAppFromCode = prevAppCode,
                upgradedAppToCode = installed.versionCode,
                migratedSuccessfully = true,
                note = "Schema up to date"
            )
        }

        val outcome = runCatching {
            // Schema v1 -> v5 non-destructive checks & deduplication without touching user data.
            if (prevSchema < 4) {
                // Ensure default wake words exist only if wake list is completely empty.
                if (wakeWordStore.current().entries.isEmpty()) {
                    WakeWordConfig.defaultEntries().forEach { entry ->
                        wakeWordStore.addEntry(entry.phrase, entry.language)
                    }
                }
            }
            if (prevSchema < 5) {
                // Deduplicate notes & verify preferences remain intact.
                callNotesStore.deduplicateAndPreserve()
                preferences.getVoice()
            }
            if (prevSchema in 1..6) {
                // v6.5.0: enforce strict "Hey Cailin"-only default wake word on upgrade from v6.4.0 or earlier.
                wakeWordStore.enforceHeyCailinOnlyDefaults()
            }

            if (prevAppCode in 1L until installed.versionCode) {
                updateStore.recordHistory(
                    versionCode = installed.versionCode,
                    versionName = installed.versionName,
                    status = "upgraded in-place",
                    details = "Upgraded from versionCode $prevAppCode to ${installed.versionCode} (${installed.versionName}); user data preserved."
                )
                DiagnosticLogger.log(
                    "Migration",
                    "In-place upgrade $prevAppCode -> ${installed.versionCode} (${installed.versionName})"
                )
            } else if (prevAppCode == 0L) {
                updateStore.recordHistory(
                    versionCode = installed.versionCode,
                    versionName = installed.versionName,
                    status = "installed",
                    details = "Initial schema v$CURRENT_SCHEMA_VERSION initialized."
                )
            }

            prefs.edit()
                .putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
                .putLong(KEY_LAST_APP_VERSION_CODE, installed.versionCode)
                .putString(KEY_LAST_APP_VERSION_NAME, installed.versionName)
                .apply()

            MigrationOutcome(
                previousSchemaVersion = prevSchema,
                currentSchemaVersion = CURRENT_SCHEMA_VERSION,
                upgradedAppFromCode = prevAppCode,
                upgradedAppToCode = installed.versionCode,
                migratedSuccessfully = true,
                note = "Migrated schema $prevSchema -> $CURRENT_SCHEMA_VERSION safely"
            )
        }.getOrElse { err ->
            DiagnosticLogger.log("Migration", "Migration warning (data preserved): ${err.message}")
            MigrationOutcome(
                previousSchemaVersion = prevSchema,
                currentSchemaVersion = prevSchema,
                upgradedAppFromCode = prevAppCode,
                upgradedAppToCode = installed.versionCode,
                migratedSuccessfully = false,
                note = "Migration error: ${err.message} (existing data preserved)"
            )
        }
        return outcome
    }

    /**
     * Pure helper for JVM unit testing of incremental migration versioning logic.
     */
    fun planMigrationSteps(fromSchema: Int, targetSchema: Int = CURRENT_SCHEMA_VERSION): List<Int> {
        if (fromSchema >= targetSchema) return emptyList()
        return ((fromSchema + 1)..targetSchema).toList()
    }
}
