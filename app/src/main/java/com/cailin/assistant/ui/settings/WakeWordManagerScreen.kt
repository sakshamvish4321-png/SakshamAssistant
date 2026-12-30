package com.cailin.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.data.WakeListeningMode
import com.cailin.assistant.data.WakeWordConfig
import com.cailin.assistant.data.WakeWordEntry
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill
import com.cailin.assistant.wake.WakeEngineStatus
import java.util.Locale

/**
 * Section 3: Dedicated Multiple & Custom Wake Word Management screen.
 * Includes Add/Edit/Delete, Default selection, individual cards,
 * sensitivity slider, language & listening mode selectors, and real live Vosk test.
 */
@Composable
fun WakeWordManagerScreen(
    wakeEnabled: Boolean,
    hasMicPermission: () -> Boolean,
    config: WakeWordConfig,
    engineStatus: WakeEngineStatus,
    onToggleWakeEnabled: (Boolean) -> Unit,
    onRequestMicPermission: () -> Unit,
    onAddWakeWord: (String, String) -> Unit,
    onEditWakeWord: (String, String) -> Unit,
    onDeleteWakeWord: (String) -> Unit,
    onToggleEntry: (String) -> Unit,
    onSetDefault: (String) -> Unit,
    onSetSensitivity: (Float) -> Unit,
    onSetLanguage: (String) -> Unit,
    onSetListeningMode: (WakeListeningMode) -> Unit,
    onToggleActivationSound: (Boolean) -> Unit,
    onToggleAutoRestartAfterWake: (Boolean) -> Unit = {},
    hasOverlayPermission: Boolean = false,
    onOpenOverlaySettings: () -> Unit = {},
    onStartLiveTest: (
        phrases: List<String>,
        onHeard: (String) -> Unit,
        onMatch: (String) -> Unit,
        onError: (String) -> Unit
    ) -> Boolean,
    onStopLiveTest: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    var newPhrase by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf("") }
    var testingActive by remember { mutableStateOf(false) }
    var testHeardText by remember { mutableStateOf("") }
    var testMatchedText by remember { mutableStateOf("") }
    var testError by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
            if (testingActive) onStopLiveTest()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Wake Word Manager", style = CailinTextStyles.pixelTitle, color = palette.foreground)
            Box(
                modifier = Modifier
                    .waterGlassPill()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            if (testingActive) onStopLiveTest()
                            onBack()
                        }
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Back",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent
                )
            }
        }

        // Status Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp), highlight = engineStatus.running)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("detection status", style = CailinTextStyles.statusMono, color = palette.secondary)
                Text(
                    text = if (engineStatus.running) "active" else engineStatus.statusText,
                    style = CailinTextStyles.statusMono,
                    color = if (engineStatus.running) palette.accent else palette.secondary
                )
            }
            if (engineStatus.lastMatchedPhrase.isNotBlank()) {
                Text(
                    text = "last detected: \"${engineStatus.lastMatchedPhrase}\"",
                    style = CailinTextStyles.statusMono,
                    color = palette.foreground
                )
            }
            if (!hasMicPermission()) {
                Text(
                    text = "microphone permission required — tap to grant",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onRequestMicPermission() }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        ToggleLine(
            label = "always-ready wake word",
            value = wakeEnabled,
            onToggle = { onToggleWakeEnabled(!wakeEnabled) }
        )
        ToggleLine(
            label = "activation sound chime",
            value = config.playActivationSound,
            onToggle = { onToggleActivationSound(!config.playActivationSound) }
        )
        ToggleLine(
            label = "auto-restart after wake",
            value = config.autoRestartAfterWake,
            onToggle = { onToggleAutoRestartAfterWake(!config.autoRestartAfterWake) }
        )
        if (!hasOverlayPermission) {
            Text(
                text = "enable floating gemini-style wake sheet over other apps ->",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier
                    .padding(vertical = 8.dp)
                    .clickable { onOpenOverlaySettings() }
            )
        }
        Hairline(hairline)

        // Sensitivity, Language, Listening Mode
        SectionLabel("sensitivity & mode")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("sensitivity", style = CailinTextStyles.statusMono, color = palette.secondary)
            Slider(
                value = config.sensitivity,
                onValueChange = onSetSensitivity,
                valueRange = 0.30f..1.0f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = palette.accent,
                    activeTrackColor = palette.accent,
                    inactiveTrackColor = palette.divider
                )
            )
            Text(
                text = "${(config.sensitivity * 100).toInt()}%",
                style = CailinTextStyles.statusMono,
                color = palette.foreground
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text("language", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = listOf("auto", "en-in", "en-us", "hi-in"),
            selected = config.language.lowercase(),
            onSelect = onSetLanguage
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text("listening mode", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = WakeListeningMode.entries.map { it.label },
            selected = config.listeningMode.label,
            onSelect = { lbl ->
                onSetListeningMode(WakeListeningMode.entries.first { it.label == lbl })
            }
        )
        Hairline(hairline)

        // Live Wake Word Tester
        SectionLabel("test wake word (live mic)")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (testingActive) "listening for wake word..." else "verify mic + offline recognizer",
                style = CailinTextStyles.body,
                color = palette.secondary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (testingActive) "stop test" else "test now",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (!hasMicPermission()) {
                        onRequestMicPermission()
                        return@clickable
                    }
                    if (testingActive) {
                        onStopLiveTest()
                        testingActive = false
                    } else {
                        testHeardText = ""
                        testMatchedText = ""
                        testError = ""
                        val phrases = config.entries.filter { it.enabled }.map { it.phrase }
                            .ifEmpty { config.entries.map { it.phrase } }
                        val started = onStartLiveTest(
                            phrases,
                            { heard -> testHeardText = heard },
                            { matched -> testMatchedText = matched },
                            { err ->
                                testError = err
                                testingActive = false
                            }
                        )
                        testingActive = started
                    }
                }
            )
        }
        if (testMatchedText.isNotBlank()) {
            Text(
                text = "MATCHED: \"$testMatchedText\"",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.padding(top = 6.dp)
            )
        } else if (testHeardText.isNotBlank()) {
            Text(
                text = "heard: $testHeardText",
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        if (testError.isNotBlank()) {
            Text(testError, style = CailinTextStyles.statusMono, color = palette.secondary)
        }
        Hairline(hairline)

        // Add New Wake Word + Gemini/Hinglish Presets
        SectionLabel("add custom wake word")
        ChipSelectorRow(
            options = listOf("ok cailin", "hey gemini", "ok gemini", "suno cailin", "cailin"),
            selected = "",
            onSelect = { preset -> onAddWakeWord(preset, config.language) }
        )
        Spacer(modifier = Modifier.height(8.dp))
        MinimalInputField(
            value = newPhrase,
            onValueChange = { newPhrase = it },
            placeholder = "e.g. hey nova, ok assistant, wake up"
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = "+ add wake word",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (newPhrase.isNotBlank()) {
                        onAddWakeWord(newPhrase, config.language)
                        newPhrase = ""
                    }
                }
            )
        }
        Hairline(hairline)

        // Registered Wake Word Cards
        SectionLabel("registered wake words (${config.entries.size})")
        config.entries.forEach { entry ->
            WakeWordCard(
                entry = entry,
                isEditing = editingId == entry.id,
                editingText = editingText,
                hairline = hairline,
                canDelete = config.entries.size > 1,
                onEditingTextChange = { editingText = it },
                onStartEdit = {
                    editingId = entry.id
                    editingText = entry.phrase
                },
                onSaveEdit = {
                    if (editingText.isNotBlank()) {
                        onEditWakeWord(entry.id, editingText)
                    }
                    editingId = null
                },
                onCancelEdit = { editingId = null },
                onToggle = { onToggleEntry(entry.id) },
                onSetDefault = { onSetDefault(entry.id) },
                onDelete = { onDeleteWakeWord(entry.id) },
                onTestSingle = {
                    if (!hasMicPermission()) {
                        onRequestMicPermission()
                    } else {
                        testHeardText = ""
                        testMatchedText = ""
                        testError = ""
                        testingActive = onStartLiveTest(
                            listOf(entry.phrase),
                            { testHeardText = it },
                            { testMatchedText = it },
                            {
                                testError = it
                                testingActive = false
                            }
                        )
                    }
                }
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
private fun WakeWordCard(
    entry: WakeWordEntry,
    isEditing: Boolean,
    editingText: String,
    hairline: androidx.compose.ui.unit.Dp,
    canDelete: Boolean,
    onEditingTextChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onToggle: () -> Unit,
    onSetDefault: () -> Unit,
    onDelete: () -> Unit,
    onTestSingle: () -> Unit
) {
    val palette = LocalCailinPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(shape = RoundedCornerShape(20.dp), highlight = entry.isDefault)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isEditing) {
            MinimalInputField(
                value = editingText,
                onValueChange = onEditingTextChange,
                placeholder = "wake phrase"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("save", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onSaveEdit() })
                Text("cancel", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onCancelEdit() })
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.phrase.replaceFirstChar { it.titlecase(Locale.US) },
                        style = CailinTextStyles.rowTitle,
                        color = if (entry.enabled) palette.foreground else palette.secondary
                    )
                    Text(
                        text = buildString {
                            append(if (entry.isDefault) "default" else "custom")
                            append(" · lang:${entry.language}")
                        },
                        style = CailinTextStyles.statusMono,
                        color = if (entry.isDefault) palette.accent else palette.secondary
                    )
                }
                Text(
                    text = if (entry.enabled) "on" else "off",
                    style = CailinTextStyles.actionMono,
                    color = if (entry.enabled) palette.accent else palette.secondary,
                    modifier = Modifier.clickable { onToggle() }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (!entry.isDefault) {
                    Text("set default", style = CailinTextStyles.statusMono, color = palette.foreground, modifier = Modifier.clickable { onSetDefault() })
                }
                Text("test", style = CailinTextStyles.statusMono, color = palette.accent, modifier = Modifier.clickable { onTestSingle() })
                Text("edit", style = CailinTextStyles.statusMono, color = palette.secondary, modifier = Modifier.clickable { onStartEdit() })
                if (canDelete) {
                    Text("delete", style = CailinTextStyles.statusMono, color = palette.secondary, modifier = Modifier.clickable { onDelete() })
                }
            }
        }
    }
}
