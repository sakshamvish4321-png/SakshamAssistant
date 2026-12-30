package com.cailin.assistant.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import java.util.UUID

enum class PersonalityPreset(val label: String, val guidance: String) {
    WARM_CONFIDENT(
        "warm & confident",
        ""
    ),
    CONCISE_DIRECT(
        "concise & direct",
        "Be ultra-brief and straight to the point. Skip pleasantries unless asked."
    ),
    PLAYFUL_WITTY(
        "playful & witty",
        "Keep a light, clever, witty tone while still staying fast and helpful."
    ),
    CALM_COACH(
        "calm & supportive",
        "Speak with extra patience, steadiness, and encouraging warmth."
    ),
    PROFESSIONAL(
        "crisp & professional",
        "Keep a poised, executive, formal-friendly tone with zero slang."
    ),
    CUSTOM(
        "custom",
        ""
    )
}

enum class ThemePreset(
    val label: String,
    val isDark: Boolean,
    val bgHex: Long,
    val fgHex: Long,
    val secondaryHex: Long,
    val dividerHex: Long,
    val accentHex: Long
) {
    PIXEL_WATER_GLASS("pixel water glass", true, 0xFF0A111E, 0xFFF4F8FF, 0xFF9FB3C8, 0xFF23344D, 0xFF7DD3FC),
    LIQUID_SAKURA_CYAN("liquid sakura cyan", true, 0xFF060810, 0xFFF7F9FC, 0xFF94A3B8, 0xFF1E293B, 0xFFFF8FAB),
    PAPER("pixel light glass", false, 0xFFF2F6FC, 0xFF0F172A, 0xFF52637A, 0xFFCFE0F5, 0xFF0284C7),
    OBSIDIAN("obsidian black", true, 0xFF000000, 0xFFFFFFFF, 0xFF808080, 0xFF262626, 0xFFFFFFFF),
    MIDNIGHT("midnight", true, 0xFF070B14, 0xFFEAF2FF, 0xFF7B8CA8, 0xFF1D273B, 0xFF60A5FA),
    EMERALD("emerald", true, 0xFF050F0B, 0xFFECFDF5, 0xFF6FA38D, 0xFF183026, 0xFF34D399),
    AMBER("amber noir", true, 0xFF100B04, 0xFFFEF3C7, 0xFFA68B5B, 0xFF2E2212, 0xFFFBBF24),
    CRIMSON("crimson", true, 0xFF120609, 0xFFFFE4E6, 0xFFA86F7A, 0xFF30161D, 0xFFFB7185),
    CUSTOM("custom accent", true, 0xFF0A111E, 0xFFF4F8FF, 0xFF9FB3C8, 0xFF23344D, 0xFF38BDF8)
}

enum class OrbStyle(val label: String) {
    CLASSIC("classic"),
    PULSE("pulse"),
    VORTEX("vortex"),
    MINIMAL("minimal")
}

enum class OrbColorMode(val label: String) {
    MONOCHROME("mono"),
    ACCENT("accent"),
    REACTIVE("reactive")
}

enum class CommandActionType(val label: String) {
    PROMPT("ask cailin"),
    OPEN_APP("open app"),
    OPEN_URL("open url"),
    RINGER_SILENT("silent mode"),
    RINGER_NORMAL("normal ringer"),
    FLASHLIGHT_ON("torch on"),
    FLASHLIGHT_OFF("torch off")
}

data class CustomCommand(
    val id: String,
    val trigger: String,
    val actionType: CommandActionType,
    val payload: String,
    val enabled: Boolean = true
)

data class PersonalizationSettings(
    val personalityPreset: PersonalityPreset = PersonalityPreset.WARM_CONFIDENT,
    val customPersonalityPrompt: String = "",
    val themePreset: ThemePreset = ThemePreset.PIXEL_WATER_GLASS,
    val customAccentHex: String = "#7DD3FC",
    val orbStyle: OrbStyle = OrbStyle.CLASSIC,
    val orbColorMode: OrbColorMode = OrbColorMode.REACTIVE,
    val orbSpeedScale: Float = 1.0f,
    val customWakePhrases: List<String> = emptyList(),
    val keepDefaultWakeWords: Boolean = true,
    val greetingsEnabled: Boolean = true,
    val speakGreetingOnStart: Boolean = false,
    val customGreetingTemplate: String = "",
    val dashboardEnabled: Boolean = false
)

/**
 * Encrypted store for all Advanced Personalization settings and Custom Commands.
 */
class PersonalizationStore(
    private val vault: EncryptedVault,
    private val preferences: CailinPreferences
) {
    private val gson = Gson()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<PersonalizationSettings> = _settings.asStateFlow()

    private val _commands = MutableStateFlow(loadCommands())
    val commands: StateFlow<List<CustomCommand>> = _commands.asStateFlow()

    fun current(): PersonalizationSettings = _settings.value

    fun setPersonality(preset: PersonalityPreset, customPrompt: String? = null) = update { cur ->
        vault.putString(KEY_PERSONALITY, preset.name)
        val prompt = customPrompt?.trim()?.take(400) ?: cur.customPersonalityPrompt
        if (customPrompt != null) vault.putString(KEY_CUSTOM_PERSONALITY, prompt)
        cur.copy(personalityPreset = preset, customPersonalityPrompt = prompt)
    }

    fun setThemePreset(preset: ThemePreset) = update { cur ->
        vault.putString(KEY_THEME_PRESET, preset.name)
        preferences.setDarkTheme(preset.isDark)
        cur.copy(themePreset = preset)
    }

    fun syncDarkThemeToggle(isDark: Boolean) {
        val currentPreset = _settings.value.themePreset
        if (isDark && currentPreset == ThemePreset.PAPER) {
            setThemePreset(ThemePreset.PIXEL_WATER_GLASS)
        } else if (!isDark && currentPreset != ThemePreset.PAPER) {
            setThemePreset(ThemePreset.PAPER)
        } else {
            preferences.setDarkTheme(isDark)
        }
    }

    fun setCustomAccentHex(hex: String) = update { cur ->
        val normalized = normalizeHex(hex)
        vault.putString(KEY_CUSTOM_ACCENT, normalized)
        vault.putString(KEY_THEME_PRESET, ThemePreset.CUSTOM.name)
        preferences.setDarkTheme(true)
        cur.copy(themePreset = ThemePreset.CUSTOM, customAccentHex = normalized)
    }

    fun setOrbConfig(style: OrbStyle? = null, colorMode: OrbColorMode? = null, speedScale: Float? = null) =
        update { cur ->
            val nextStyle = style ?: cur.orbStyle
            val nextColor = colorMode ?: cur.orbColorMode
            val nextSpeed = (speedScale ?: cur.orbSpeedScale).coerceIn(0.5f, 1.5f)
            vault.putString(KEY_ORB_STYLE, nextStyle.name)
            vault.putString(KEY_ORB_COLOR, nextColor.name)
            vault.putFloat(KEY_ORB_SPEED, nextSpeed)
            cur.copy(orbStyle = nextStyle, orbColorMode = nextColor, orbSpeedScale = nextSpeed)
        }

    fun setWakeWordConfig(customPhrases: List<String>, keepDefaults: Boolean) = update { cur ->
        val sanitized = customPhrases
            .map { sanitizeWakePhrase(it) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(8)
        val effectiveKeepDefaults = keepDefaults || sanitized.isEmpty()
        vault.putString(KEY_CUSTOM_WAKE, gson.toJson(sanitized))
        vault.putBoolean(KEY_KEEP_DEFAULT_WAKE, effectiveKeepDefaults)
        cur.copy(customWakePhrases = sanitized, keepDefaultWakeWords = effectiveKeepDefaults)
    }

    fun getEffectiveWakePhrases(): List<String> {
        val cur = _settings.value
        val base = if (cur.keepDefaultWakeWords || cur.customWakePhrases.isEmpty()) {
            CailinConstants.WAKE_PHRASES
        } else {
            emptyList()
        }
        return (base + cur.customWakePhrases).distinct()
    }

    fun setGreetingConfig(
        enabled: Boolean? = null,
        speakOnStart: Boolean? = null,
        template: String? = null
    ) = update { cur ->
        val nextEnabled = enabled ?: cur.greetingsEnabled
        val nextSpeak = speakOnStart ?: cur.speakGreetingOnStart
        val nextTemplate = (template ?: cur.customGreetingTemplate).trim().take(120)
        vault.putBoolean(KEY_GREETINGS_ENABLED, nextEnabled)
        vault.putBoolean(KEY_GREETINGS_SPEAK, nextSpeak)
        vault.putString(KEY_GREETING_TEMPLATE, nextTemplate)
        cur.copy(
            greetingsEnabled = nextEnabled,
            speakGreetingOnStart = nextSpeak,
            customGreetingTemplate = nextTemplate
        )
    }

    fun setDashboardEnabled(enabled: Boolean) = update { cur ->
        vault.putBoolean(KEY_DASHBOARD_ENABLED, enabled)
        cur.copy(dashboardEnabled = enabled)
    }

    fun addCommand(trigger: String, actionType: CommandActionType, payload: String): CustomCommand? {
        val cleanTrigger = trigger.trim().take(60)
        val cleanPayload = payload.trim().take(240)
        if (cleanTrigger.isEmpty()) return null
        val cmd = CustomCommand(
            id = UUID.randomUUID().toString().take(8),
            trigger = cleanTrigger,
            actionType = actionType,
            payload = cleanPayload,
            enabled = true
        )
        val next = listOf(cmd) + _commands.value.take(MAX_COMMANDS - 1)
        persistCommands(next)
        return cmd
    }

    fun toggleCommand(id: String) {
        val next = _commands.value.map {
            if (it.id == id) it.copy(enabled = !it.enabled) else it
        }
        persistCommands(next)
    }

    fun removeCommand(id: String) {
        persistCommands(_commands.value.filterNot { it.id == id })
    }

    fun clearAll() {
        listOf(
            KEY_PERSONALITY, KEY_CUSTOM_PERSONALITY, KEY_THEME_PRESET, KEY_CUSTOM_ACCENT,
            KEY_ORB_STYLE, KEY_ORB_COLOR, KEY_ORB_SPEED, KEY_CUSTOM_WAKE, KEY_KEEP_DEFAULT_WAKE,
            KEY_GREETINGS_ENABLED, KEY_GREETINGS_SPEAK, KEY_GREETING_TEMPLATE,
            KEY_DASHBOARD_ENABLED, KEY_COMMANDS_JSON
        ).forEach { vault.remove(it) }

        val defaultDark = preferences.isDarkTheme()
        val defaultPreset = if (defaultDark) ThemePreset.PIXEL_WATER_GLASS else ThemePreset.PAPER
        _settings.value = PersonalizationSettings(themePreset = defaultPreset)
        _commands.value = emptyList()
    }

    fun resolveGreeting(userName: String): String {
        val cur = _settings.value
        val name = userName.trim()
        if (cur.customGreetingTemplate.isNotBlank()) {
            return cur.customGreetingTemplate
                .replace("{{name}}", name.ifEmpty { "friend" }, ignoreCase = true)
        }
        val hour = LocalTime.now().hour
        val base = when (hour) {
            in 5..11 -> "good morning"
            in 12..16 -> "good afternoon"
            in 17..21 -> "good evening"
            else -> "late night mode"
        }
        return if (name.isNotEmpty()) "$base, $name" else base
    }

    private fun loadSettings(): PersonalizationSettings {
        val themeName = vault.getString(KEY_THEME_PRESET, "")
        val fallbackTheme = if (preferences.isDarkTheme()) ThemePreset.PIXEL_WATER_GLASS else ThemePreset.PAPER
        val themePreset = ThemePreset.entries.firstOrNull { it.name == themeName } ?: fallbackTheme

        val personalityName = vault.getString(KEY_PERSONALITY, PersonalityPreset.WARM_CONFIDENT.name)
        val personality = PersonalityPreset.entries.firstOrNull { it.name == personalityName }
            ?: PersonalityPreset.WARM_CONFIDENT

        val orbStyle = OrbStyle.entries.firstOrNull {
            it.name == vault.getString(KEY_ORB_STYLE, OrbStyle.CLASSIC.name)
        } ?: OrbStyle.CLASSIC

        val orbColor = OrbColorMode.entries.firstOrNull {
            it.name == vault.getString(KEY_ORB_COLOR, OrbColorMode.REACTIVE.name)
        } ?: OrbColorMode.REACTIVE

        val wakeRaw = vault.getString(KEY_CUSTOM_WAKE, "")
        val customWake = runCatching {
            if (wakeRaw.isBlank()) emptyList()
            else {
                val type = object : TypeToken<List<String>>() {}.type
                gson.fromJson<List<String>>(wakeRaw, type).orEmpty()
            }
        }.getOrDefault(emptyList())

        return PersonalizationSettings(
            personalityPreset = personality,
            customPersonalityPrompt = vault.getString(KEY_CUSTOM_PERSONALITY, ""),
            themePreset = themePreset,
            customAccentHex = vault.getString(KEY_CUSTOM_ACCENT, "#38BDF8"),
            orbStyle = orbStyle,
            orbColorMode = orbColor,
            orbSpeedScale = vault.getFloat(KEY_ORB_SPEED, 1.0f).coerceIn(0.5f, 1.5f),
            customWakePhrases = customWake,
            keepDefaultWakeWords = vault.getBoolean(KEY_KEEP_DEFAULT_WAKE, true),
            greetingsEnabled = vault.getBoolean(KEY_GREETINGS_ENABLED, true),
            speakGreetingOnStart = vault.getBoolean(KEY_GREETINGS_SPEAK, false),
            customGreetingTemplate = vault.getString(KEY_GREETING_TEMPLATE, ""),
            dashboardEnabled = vault.getBoolean(KEY_DASHBOARD_ENABLED, false)
        )
    }

    private fun loadCommands(): List<CustomCommand> = runCatching {
        val raw = vault.getString(KEY_COMMANDS_JSON, "")
        if (raw.isBlank()) emptyList()
        else {
            val type = object : TypeToken<List<CustomCommand>>() {}.type
            gson.fromJson<List<CustomCommand>>(raw, type).orEmpty()
        }
    }.getOrDefault(emptyList())

    private fun persistCommands(list: List<CustomCommand>) {
        vault.putString(KEY_COMMANDS_JSON, gson.toJson(list))
        _commands.value = list
    }

    private inline fun update(block: (PersonalizationSettings) -> PersonalizationSettings) {
        _settings.value = block(_settings.value)
    }

    companion object {
        private const val MAX_COMMANDS = 30
        private const val KEY_PERSONALITY = "pers_preset"
        private const val KEY_CUSTOM_PERSONALITY = "pers_custom_prompt"
        private const val KEY_THEME_PRESET = "pers_theme_preset"
        private const val KEY_CUSTOM_ACCENT = "pers_custom_accent"
        private const val KEY_ORB_STYLE = "pers_orb_style"
        private const val KEY_ORB_COLOR = "pers_orb_color"
        private const val KEY_ORB_SPEED = "pers_orb_speed"
        private const val KEY_CUSTOM_WAKE = "pers_custom_wake"
        private const val KEY_KEEP_DEFAULT_WAKE = "pers_keep_default_wake"
        private const val KEY_GREETINGS_ENABLED = "pers_greetings_enabled"
        private const val KEY_GREETINGS_SPEAK = "pers_greetings_speak"
        private const val KEY_GREETING_TEMPLATE = "pers_greeting_template"
        private const val KEY_DASHBOARD_ENABLED = "pers_dashboard_enabled"
        private const val KEY_COMMANDS_JSON = "pers_commands_json"

        fun sanitizeWakePhrase(raw: String): String = raw
            .lowercase()
            .replace(Regex("[^a-z\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(40)

        fun normalizeHex(raw: String): String {
            val clean = raw.trim().removePrefix("#").uppercase()
            return if (clean.length == 6 && clean.all { it in '0'..'9' || it in 'A'..'F' }) {
                "#$clean"
            } else {
                "#38BDF8"
            }
        }

        fun parseColorLong(hex: String): Long {
            val clean = normalizeHex(hex).removePrefix("#")
            return 0xFF000000L or clean.toLong(16)
        }
    }
}
