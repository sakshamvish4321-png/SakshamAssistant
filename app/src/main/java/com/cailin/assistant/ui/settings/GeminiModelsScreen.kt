package com.cailin.assistant.ui.settings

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.ai.GeminiCatalogResult
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill
import kotlinx.coroutines.launch

/**
 * Dedicated Gemini Model Selector screen:
 * Lets users switch Gemini Live (Voice Orb / Call Assistant), Fast (Workspace Chat),
 * and Reasoning (Agent / Dev Studio) models via presets, custom IDs, or live API discovery.
 */
@Composable
fun GeminiModelsScreen(
    config: LlmRouterConfig,
    hasApiKey: Boolean,
    onSaveModels: (fast: String, reasoning: String, live: String) -> Unit,
    onFetchCatalog: suspend () -> GeminiCatalogResult,
    onTestLiveModel: suspend (String) -> Pair<Boolean, String>,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val scope = rememberCoroutineScope()

    var liveInput by remember(config.geminiLiveModel) { mutableStateOf(config.geminiLiveModel) }
    var fastInput by remember(config.geminiFastModel) { mutableStateOf(config.geminiFastModel) }
    var reasoningInput by remember(config.geminiReasoningModel) { mutableStateOf(config.geminiReasoningModel) }

    var liveOptions by remember { mutableStateOf(CailinConstants.GEMINI_LIVE_MODEL_PRESETS) }
    var textOptions by remember {
        mutableStateOf(
            (CailinConstants.GEMINI_FAST_MODEL_PRESETS + CailinConstants.GEMINI_REASONING_MODEL_PRESETS).distinct()
        )
    }
    var fetchingCatalog by remember { mutableStateOf(false) }
    var testingLive by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    var statusIsError by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Gemini Models", style = CailinTextStyles.pixelTitle, color = palette.foreground)
            Box(
                modifier = Modifier
                    .waterGlassPill()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("Back", style = CailinTextStyles.actionMono, color = palette.accent)
            }
        }

        // Active Summary & Fetch Actions Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Active Live: ${config.effectiveGeminiLiveModel().removePrefix("models/")}",
                style = CailinTextStyles.statusMono,
                color = palette.accent
            )
            Text(
                text = "Active Fast: ${config.geminiFastModel} · Reasoning: ${config.geminiReasoningModel}",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .waterGlassPill(highlight = hasApiKey)
                        .clickable(enabled = !fetchingCatalog) {
                            fetchingCatalog = true
                            statusMessage = "Fetching available models from Gemini API..."
                            statusIsError = false
                            scope.launch {
                                val res = onFetchCatalog()
                                if (res.liveModels.isNotEmpty()) liveOptions = res.liveModels
                                if (res.textModels.isNotEmpty()) textOptions = res.textModels
                                statusIsError = !res.ok
                                statusMessage = if (res.ok) {
                                    "Loaded ${res.liveModels.size} live & ${res.textModels.size} text models"
                                } else {
                                    res.error.ifBlank { "Could not fetch models" }
                                }
                                fetchingCatalog = false
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (fetchingCatalog) "Fetching..." else "Fetch API Models",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent
                    )
                }

                Box(
                    modifier = Modifier
                        .waterGlassPill()
                        .clickable(enabled = !testingLive && hasApiKey) {
                            testingLive = true
                            statusMessage = "Testing Live WebSocket with $liveInput..."
                            statusIsError = false
                            scope.launch {
                                onSaveModels(fastInput, reasoningInput, liveInput)
                                val (ok, msg) = onTestLiveModel(liveInput)
                                statusIsError = !ok
                                statusMessage = msg
                                testingLive = false
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (testingLive) "Testing..." else "Test Live",
                        style = CailinTextStyles.actionMono,
                        color = if (hasApiKey) palette.foreground else palette.secondary
                    )
                }
            }
            if (statusMessage.isNotBlank()) {
                Text(
                    text = statusMessage,
                    style = CailinTextStyles.statusMono,
                    color = if (statusIsError) palette.sakuraPink else palette.glowCyan
                )
            }
        }

        // Gemini Live Model Section
        SectionLabel("Gemini Live (Voice Orb & Call Assistant)")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModelPresetChipStrip(
                options = liveOptions,
                selected = CailinConstants.normalizeGeminiLiveModel(liveInput),
                stripModelsPrefix = true,
                onSelect = { chosen ->
                    liveInput = chosen
                    onSaveModels(fastInput, reasoningInput, chosen)
                    statusIsError = false
                    statusMessage = "Live model set to ${chosen.removePrefix("models/")}"
                }
            )
            MinimalInputField(
                value = liveInput,
                onValueChange = { liveInput = it },
                placeholder = "models/gemini-3.1-flash-live-preview"
            )
        }

        // Gemini Fast Model Section
        SectionLabel("Gemini Fast (Workspace Chat, Web & Quick Tools)")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModelPresetChipStrip(
                options = textOptions,
                selected = fastInput.removePrefix("models/"),
                stripModelsPrefix = false,
                onSelect = { chosen ->
                    fastInput = chosen
                    onSaveModels(chosen, reasoningInput, liveInput)
                    statusIsError = false
                    statusMessage = "Fast model set to $chosen"
                }
            )
            MinimalInputField(
                value = fastInput,
                onValueChange = { fastInput = it },
                placeholder = "gemini-2.5-flash"
            )
        }

        // Gemini Reasoning Model Section
        SectionLabel("Gemini Reasoning (Agent Planner & Dev Studio)")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModelPresetChipStrip(
                options = (CailinConstants.GEMINI_REASONING_MODEL_PRESETS + textOptions).distinct(),
                selected = reasoningInput.removePrefix("models/"),
                stripModelsPrefix = false,
                onSelect = { chosen ->
                    reasoningInput = chosen
                    onSaveModels(fastInput, chosen, liveInput)
                    statusIsError = false
                    statusMessage = "Reasoning model set to $chosen"
                }
            )
            MinimalInputField(
                value = reasoningInput,
                onValueChange = { reasoningInput = it },
                placeholder = "gemini-2.5-pro"
            )
        }

        Hairline(hairline)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Reset defaults",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable {
                    liveInput = CailinConstants.DEFAULT_GEMINI_LIVE_MODEL
                    fastInput = CailinConstants.DEFAULT_GEMINI_FAST_MODEL
                    reasoningInput = CailinConstants.DEFAULT_GEMINI_REASONING_MODEL
                    onSaveModels(fastInput, reasoningInput, liveInput)
                    statusIsError = false
                    statusMessage = "Restored default Gemini models"
                }
            )
            Box(
                modifier = Modifier
                    .waterGlassPill(highlight = true)
                    .clickable {
                        onSaveModels(fastInput, reasoningInput, liveInput)
                        statusIsError = false
                        statusMessage = "Saved custom Gemini models"
                    }
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text("Save Models", style = CailinTextStyles.actionMono, color = palette.accent)
            }
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
private fun ModelPresetChipStrip(
    options: List<String>,
    selected: String,
    stripModelsPrefix: Boolean,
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
            val label = if (stripModelsPrefix) option.removePrefix("models/") else option
            Box(
                modifier = Modifier
                    .waterGlassPill(highlight = isSelected)
                    .clickable { onSelect(option) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = label,
                    style = CailinTextStyles.statusMono,
                    color = if (isSelected) palette.accent else palette.foreground
                )
            }
        }
    }
}
