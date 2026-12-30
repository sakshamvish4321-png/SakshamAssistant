package com.cailin.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.util.Locale
import com.cailin.assistant.data.CommandActionType
import com.cailin.assistant.data.CustomCommand
import com.cailin.assistant.data.OrbColorMode
import com.cailin.assistant.data.OrbStyle
import com.cailin.assistant.data.PersonalizationSettings
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.PersonalityPreset
import com.cailin.assistant.data.ThemePreset
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill

private val LANGUAGE_OPTIONS = listOf(
    "auto", "english", "hindi", "hinglish", "spanish", "french", "german", "japanese", "arabic"
)

private val ACCENT_SWATCHES = listOf(
    "#38BDF8", "#A78BFA", "#34D399", "#FBBF24", "#FB7185", "#FFFFFF"
)

/**
 * Section 10: Advanced Personalization screen.
 * Covers Personality, Voice shortcut, Wake Word, Themes, Dynamic Orb,
 * Greetings, Language, Custom Commands, and Dashboard toggle.
 */
@Composable
fun PersonalizationScreen(
    userName: String,
    language: String,
    selectedVoice: String,
    settings: PersonalizationSettings,
    commands: List<CustomCommand>,
    onUpdateUserName: (String) -> Unit,
    onUpdateLanguage: (String) -> Unit,
    onOpenVoicePicker: () -> Unit,
    onUpdatePersonality: (PersonalityPreset, String?) -> Unit,
    onSelectTheme: (ThemePreset) -> Unit,
    onSetCustomAccent: (String) -> Unit,
    onUpdateOrb: (OrbStyle?, OrbColorMode?, Float?) -> Unit,
    onUpdateWakePhrases: (List<String>, Boolean) -> Unit,
    onUpdateGreetings: (Boolean?, Boolean?, String?) -> Unit,
    onToggleDashboard: (Boolean) -> Unit,
    onAddCommand: (String, CommandActionType, String) -> Unit,
    onToggleCommand: (String) -> Unit,
    onRemoveCommand: (String) -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    var nameInput by remember(userName) { mutableStateOf(userName) }
    var customPersonalityInput by remember(settings.customPersonalityPrompt) {
        mutableStateOf(settings.customPersonalityPrompt)
    }
    var wakeInput by remember(settings.customWakePhrases) {
        mutableStateOf(settings.customWakePhrases.joinToString(", "))
    }
    var greetingInput by remember(settings.customGreetingTemplate) {
        mutableStateOf(settings.customGreetingTemplate)
    }
    var cmdTrigger by remember { mutableStateOf("") }
    var cmdPayload by remember { mutableStateOf("") }
    var cmdType by remember { mutableStateOf(CommandActionType.PROMPT) }
    var wakeSavedHint by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("personalization", style = CailinTextStyles.statusMono, color = palette.secondary)
            Text(
                text = "back",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(vertical = 4.dp)
            )
        }

        // Profile & Language
        SectionLabel("profile & language")
        MinimalInputField(
            value = nameInput,
            onValueChange = { nameInput = it },
            placeholder = "your name (used in greetings & replies)"
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("voice: ${selectedVoice.lowercase()}", style = CailinTextStyles.statusMono, color = palette.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(
                    "save name",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onUpdateUserName(nameInput) }
                )
                Text(
                    "change voice",
                    style = CailinTextStyles.actionMono,
                    color = palette.foreground,
                    modifier = Modifier.clickable { onOpenVoicePicker() }
                )
            }
        }
        ChipSelectorRow(
            options = LANGUAGE_OPTIONS,
            selected = language.lowercase(),
            onSelect = onUpdateLanguage
        )
        Hairline(hairline)

        // Custom AI Personality
        SectionLabel("ai personality")
        ChipSelectorRow(
            options = PersonalityPreset.entries.map { it.label },
            selected = settings.personalityPreset.label,
            onSelect = { label ->
                val preset = PersonalityPreset.entries.first { it.label == label }
                onUpdatePersonality(preset, null)
            }
        )
        if (settings.personalityPreset == PersonalityPreset.CUSTOM) {
            Spacer(modifier = Modifier.height(10.dp))
            MinimalInputField(
                value = customPersonalityInput,
                onValueChange = { customPersonalityInput = it },
                placeholder = "describe how cailin should talk & behave..."
            )
            Text(
                text = "save custom personality",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clickable {
                        onUpdatePersonality(PersonalityPreset.CUSTOM, customPersonalityInput)
                    }
            )
        }
        Hairline(hairline)

        // Custom Themes
        SectionLabel("custom theme")
        ChipSelectorRow(
            options = ThemePreset.entries.map { it.label },
            selected = settings.themePreset.label,
            onSelect = { label ->
                val preset = ThemePreset.entries.first { it.label == label }
                onSelectTheme(preset)
            }
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("accent", style = CailinTextStyles.statusMono, color = palette.secondary)
            ACCENT_SWATCHES.forEach { hex ->
                val swatchColor = Color(PersonalizationStore.parseColorLong(hex))
                val active = settings.themePreset == ThemePreset.CUSTOM &&
                    settings.customAccentHex.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(if (active) 24.dp else 18.dp)
                        .background(swatchColor)
                        .clickable { onSetCustomAccent(hex) }
                )
            }
        }
        Hairline(hairline)

        // Dynamic AI Orb
        SectionLabel("dynamic ai orb")
        ChipSelectorRow(
            options = OrbStyle.entries.map { it.label },
            selected = settings.orbStyle.label,
            onSelect = { label ->
                onUpdateOrb(OrbStyle.entries.first { it.label == label }, null, null)
            }
        )
        Spacer(modifier = Modifier.height(8.dp))
        ChipSelectorRow(
            options = OrbColorMode.entries.map { it.label },
            selected = settings.orbColorMode.label,
            onSelect = { label ->
                onUpdateOrb(null, OrbColorMode.entries.first { it.label == label }, null)
            }
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("speed", style = CailinTextStyles.statusMono, color = palette.secondary)
            Slider(
                value = settings.orbSpeedScale,
                onValueChange = { onUpdateOrb(null, null, it) },
                valueRange = 0.5f..1.5f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = palette.accent,
                    activeTrackColor = palette.accent,
                    inactiveTrackColor = palette.divider
                )
            )
            Text(
                text = String.format(Locale.US, "%.1fx", settings.orbSpeedScale),
                style = CailinTextStyles.statusMono,
                color = palette.foreground
            )
        }
        Hairline(hairline)

        // Custom Wake Word
        SectionLabel("custom wake word")
        MinimalInputField(
            value = wakeInput,
            onValueChange = { wakeInput = it; wakeSavedHint = "" },
            placeholder = "e.g. hey nova, computer (comma separated)"
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (settings.keepDefaultWakeWords) "keep 'hey cailin': on" else "keep 'hey cailin': off",
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                modifier = Modifier.clickable {
                    onUpdateWakePhrases(
                        wakeInput.split(",").map { it.trim() },
                        !settings.keepDefaultWakeWords
                    )
                }
            )
            Text(
                text = "apply wake words",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    val list = wakeInput.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    onUpdateWakePhrases(list, settings.keepDefaultWakeWords)
                    wakeSavedHint = "updated"
                }
            )
        }
        if (wakeSavedHint.isNotEmpty()) {
            Text(wakeSavedHint, style = CailinTextStyles.statusMono, color = palette.secondary)
        }
        Hairline(hairline)

        // Personalized Greetings & Dashboard
        SectionLabel("greetings & dashboard")
        ToggleLine(
            label = "personalized greetings",
            value = settings.greetingsEnabled,
            onToggle = { onUpdateGreetings(!settings.greetingsEnabled, null, null) }
        )
        ToggleLine(
            label = "greet when call starts",
            value = settings.speakGreetingOnStart,
            onToggle = { onUpdateGreetings(null, !settings.speakGreetingOnStart, null) }
        )
        MinimalInputField(
            value = greetingInput,
            onValueChange = { greetingInput = it },
            placeholder = "custom greeting (optional, use {{name}})"
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                "save greeting",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable { onUpdateGreetings(null, null, greetingInput) }
            )
        }
        ToggleLine(
            label = "home personalized dashboard",
            value = settings.dashboardEnabled,
            onToggle = { onToggleDashboard(!settings.dashboardEnabled) }
        )
        Hairline(hairline)

        // Custom Commands
        SectionLabel("custom commands (${commands.size})")
        MinimalInputField(
            value = cmdTrigger,
            onValueChange = { cmdTrigger = it },
            placeholder = "trigger phrase (e.g. focus mode)"
        )
        Spacer(modifier = Modifier.height(8.dp))
        ChipSelectorRow(
            options = CommandActionType.entries.map { it.label },
            selected = cmdType.label,
            onSelect = { label ->
                cmdType = CommandActionType.entries.first { it.label == label }
            }
        )
        if (cmdType == CommandActionType.PROMPT || cmdType == CommandActionType.OPEN_APP || cmdType == CommandActionType.OPEN_URL) {
            Spacer(modifier = Modifier.height(8.dp))
            MinimalInputField(
                value = cmdPayload,
                onValueChange = { cmdPayload = it },
                placeholder = when (cmdType) {
                    CommandActionType.PROMPT -> "instruction for cailin..."
                    CommandActionType.OPEN_APP -> "app name (e.g. Spotify)"
                    else -> "https://..."
                }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = "+ add command",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (cmdTrigger.isNotBlank()) {
                        onAddCommand(cmdTrigger, cmdType, cmdPayload)
                        cmdTrigger = ""
                        cmdPayload = ""
                    }
                }
            )
        }
        commands.forEach { cmd ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cmd.trigger,
                        style = CailinTextStyles.body,
                        color = if (cmd.enabled) palette.foreground else palette.secondary
                    )
                    Text(
                        text = "${cmd.actionType.label}${if (cmd.payload.isNotBlank()) " · ${cmd.payload}" else ""}",
                        style = CailinTextStyles.statusMono,
                        color = palette.secondary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = if (cmd.enabled) "on" else "off",
                        style = CailinTextStyles.actionMono,
                        color = palette.foreground,
                        modifier = Modifier.clickable { onToggleCommand(cmd.id) }
                    )
                    Text(
                        text = "del",
                        style = CailinTextStyles.actionMono,
                        color = palette.secondary,
                        modifier = Modifier.clickable { onRemoveCommand(cmd.id) }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(40.dp))
    }
}

@Composable
internal fun SectionLabel(text: String) {
    val palette = LocalCailinPalette.current
    Text(
        text = text.replaceFirstChar { it.uppercase() },
        style = CailinTextStyles.pixelSection,
        color = palette.accent,
        modifier = Modifier.padding(top = 18.dp, bottom = 10.dp)
    )
}

@Composable
internal fun Hairline(hairline: androidx.compose.ui.unit.Dp) {
    val palette = LocalCailinPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .height(hairline)
            .background(palette.divider.copy(alpha = 0.55f))
    )
}

@Composable
internal fun ToggleLine(label: String, value: Boolean, onToggle: () -> Unit) {
    val palette = LocalCailinPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle
            )
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = CailinTextStyles.body,
            color = palette.foreground,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        Switch(
            checked = value,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.background,
                checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.secondary,
                uncheckedTrackColor = palette.divider.copy(alpha = 0.45f),
                uncheckedBorderColor = palette.divider
            )
        )
    }
}

@Composable
internal fun MinimalInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String
) {
    val palette = LocalCailinPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(shape = RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        if (value.isEmpty()) {
            Text(placeholder, style = CailinTextStyles.body, color = palette.secondary.copy(alpha = 0.85f))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = CailinTextStyles.body.copy(color = palette.foreground),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun ChipSelectorRow(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            val isSelected = option.equals(selected, ignoreCase = true)
            Box(
                modifier = Modifier
                    .waterGlassPill(highlight = isSelected)
                    .clickable { onSelect(option) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = option,
                    style = CailinTextStyles.statusMono,
                    color = if (isSelected) palette.accent else palette.secondary
                )
            }
        }
    }
}
