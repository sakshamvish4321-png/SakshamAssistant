package com.cailin.assistant.ui.workspace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.ai.GeminiCatalogResult
import com.cailin.assistant.data.AiRoutingMode
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.KnowledgeDoc
import com.cailin.assistant.data.LlmProviderType
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.data.UserProfile
import com.cailin.assistant.data.VoiceEnginePolicy
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.waterGlassPill
import kotlinx.coroutines.launch

@Composable
fun WorkspaceMemoryTab(
    profile: UserProfile,
    knowledgeDocs: List<KnowledgeDoc>,
    memoryCount: Int,
    onSearchSemantic: (String) -> List<Pair<String, Float>>,
    onSaveProfile: (String, String, String) -> Unit,
    onAddKnowledgeDoc: (String, String, String) -> Unit,
    onRemoveKnowledgeDoc: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Pair<String, Float>>>(emptyList()) }
    var bioInput by remember(profile.bio) { mutableStateOf(profile.bio) }
    var cityInput by remember(profile.city) { mutableStateOf(profile.city) }
    var interestsInput by remember(profile.interests) { mutableStateOf(profile.interests) }
    var docTitle by remember { mutableStateOf("") }
    var docContent by remember { mutableStateOf("") }
    var docTags by remember { mutableStateOf("general") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SectionLabel("semantic vector search ($memoryCount mem · ${knowledgeDocs.size} docs)")
        MinimalInputField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = "search by meaning...")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Text(
                "search",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    searchResults = onSearchSemantic(searchQuery)
                }
            )
        }
        searchResults.forEach { (text, score) ->
            Text(
                text = "${String.format(java.util.Locale.US, "%.2f", score)} · $text",
                style = CailinTextStyles.body,
                color = palette.foreground,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        Hairline(hairline)

        SectionLabel("editable user profile")
        MinimalInputField(value = cityInput, onValueChange = { cityInput = it }, placeholder = "city / timezone")
        MinimalInputField(value = bioInput, onValueChange = { bioInput = it }, placeholder = "role / bio")
        MinimalInputField(value = interestsInput, onValueChange = { interestsInput = it }, placeholder = "interests & topics")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Text(
                "save profile",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable { onSaveProfile(bioInput, cityInput, interestsInput) }
            )
        }
        if (profile.learnedPreferences.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "learned: ${profile.learnedPreferences.joinToString(" · ")}",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
        }
        Hairline(hairline)

        SectionLabel("local knowledge base (offline vector rag)")
        MinimalInputField(value = docTitle, onValueChange = { docTitle = it }, placeholder = "document / note title")
        MinimalInputField(value = docTags, onValueChange = { docTags = it }, placeholder = "tags (e.g. work, commands)")
        MinimalInputField(value = docContent, onValueChange = { docContent = it }, placeholder = "knowledge text / notes...")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Text(
                "+ save to kb",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (docTitle.isNotBlank() && docContent.isNotBlank()) {
                        onAddKnowledgeDoc(docTitle, docContent, docTags)
                        docTitle = ""; docContent = ""
                    }
                }
            )
        }
        knowledgeDocs.forEach { doc ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(doc.title, style = CailinTextStyles.body, color = palette.foreground)
                    Text("${doc.tags} · ${doc.content.take(90)}", style = CailinTextStyles.statusMono, color = palette.secondary)
                }
                Text("del", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onRemoveKnowledgeDoc(doc.id) })
            }
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
fun WorkspaceModelsTab(
    config: LlmRouterConfig,
    isOnline: Boolean,
    openAiKeySet: Boolean,
    anthropicKeySet: Boolean,
    githubTokenSet: Boolean,
    onSelectRoutingMode: (AiRoutingMode) -> Unit,
    onSelectVoicePolicy: (VoiceEnginePolicy) -> Unit,
    onSelectProvider: (LlmProviderType) -> Unit,
    onSaveGeminiModels: (fast: String, reasoning: String, live: String) -> Unit = { _, _, _ -> },
    onFetchGeminiCatalog: suspend () -> GeminiCatalogResult = { GeminiCatalogResult(false) },
    onSaveOpenAi: (String?, String?) -> Unit,
    onSaveAnthropic: (String?, String?) -> Unit,
    onSaveCustomEndpoint: (String?, String?, String?) -> Unit,
    onSaveGitHubToken: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val scope = rememberCoroutineScope()

    var geminiLiveInput by remember(config.geminiLiveModel) { mutableStateOf(config.geminiLiveModel) }
    var geminiFastInput by remember(config.geminiFastModel) { mutableStateOf(config.geminiFastModel) }
    var geminiReasoningInput by remember(config.geminiReasoningModel) { mutableStateOf(config.geminiReasoningModel) }
    var geminiLivePresets by remember { mutableStateOf(CailinConstants.GEMINI_LIVE_MODEL_PRESETS) }
    var geminiTextPresets by remember {
        mutableStateOf(
            (CailinConstants.GEMINI_FAST_MODEL_PRESETS + CailinConstants.GEMINI_REASONING_MODEL_PRESETS).distinct()
        )
    }
    var geminiStatus by remember { mutableStateOf("") }
    var fetchingGemini by remember { mutableStateOf(false) }

    var openAiKeyInput by remember { mutableStateOf("") }
    var openAiModelInput by remember(config.openaiModel) { mutableStateOf(config.openaiModel) }
    var anthropicKeyInput by remember { mutableStateOf("") }
    var anthropicModelInput by remember(config.anthropicModel) { mutableStateOf(config.anthropicModel) }
    var customUrlInput by remember(config.customBaseUrl) { mutableStateOf(config.customBaseUrl) }
    var customModelInput by remember(config.customModel) { mutableStateOf(config.customModel) }
    var customKeyInput by remember { mutableStateOf("") }
    var githubTokenInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SectionLabel("network & smart model routing (${if (isOnline) "online" else "offline"})")
        ChipSelectorRow(
            options = AiRoutingMode.entries.map { it.label },
            selected = config.routingMode.label,
            onSelect = { lbl -> onSelectRoutingMode(AiRoutingMode.entries.first { it.label == lbl }) }
        )
        Spacer(modifier = Modifier.height(8.dp))
        ChipSelectorRow(
            options = LlmProviderType.entries.map { it.label },
            selected = config.preferredProvider.label,
            onSelect = { lbl -> onSelectProvider(LlmProviderType.entries.first { it.label == lbl }) }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text("voice orb engine", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = VoiceEnginePolicy.entries.map { it.label },
            selected = config.voiceEnginePolicy.label,
            onSelect = { lbl -> onSelectVoicePolicy(VoiceEnginePolicy.entries.first { it.label == lbl }) }
        )
        Hairline(hairline)

        SectionLabel("gemini models (live + chat + reasoning)")
        Text("live voice model", style = CailinTextStyles.statusMono, color = palette.secondary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            geminiLivePresets.forEach { preset ->
                val active = CailinConstants.normalizeGeminiLiveModel(geminiLiveInput).equals(preset, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .waterGlassPill(highlight = active)
                        .clickable {
                            geminiLiveInput = preset
                            onSaveGeminiModels(geminiFastInput, geminiReasoningInput, preset)
                            geminiStatus = "live model -> ${preset.removePrefix("models/")}"
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = preset.removePrefix("models/"),
                        style = CailinTextStyles.statusMono,
                        color = if (active) palette.accent else palette.foreground
                    )
                }
            }
        }
        MinimalInputField(
            value = geminiLiveInput,
            onValueChange = { geminiLiveInput = it },
            placeholder = "models/gemini-3.1-flash-live-preview"
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text("fast chat model", style = CailinTextStyles.statusMono, color = palette.secondary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            geminiTextPresets.forEach { preset ->
                val active = geminiFastInput.removePrefix("models/").equals(preset, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .waterGlassPill(highlight = active)
                        .clickable {
                            geminiFastInput = preset
                            onSaveGeminiModels(preset, geminiReasoningInput, geminiLiveInput)
                            geminiStatus = "fast model -> $preset"
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = preset,
                        style = CailinTextStyles.statusMono,
                        color = if (active) palette.accent else palette.foreground
                    )
                }
            }
        }
        MinimalInputField(
            value = geminiFastInput,
            onValueChange = { geminiFastInput = it },
            placeholder = "gemini-2.5-flash"
        )
        MinimalInputField(
            value = geminiReasoningInput,
            onValueChange = { geminiReasoningInput = it },
            placeholder = "gemini reasoning model (e.g. gemini-2.5-pro)"
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (fetchingGemini) "fetching..." else "fetch api models",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable(enabled = !fetchingGemini) {
                    fetchingGemini = true
                    scope.launch {
                        val res = onFetchGeminiCatalog()
                        if (res.liveModels.isNotEmpty()) geminiLivePresets = res.liveModels
                        if (res.textModels.isNotEmpty()) geminiTextPresets = res.textModels
                        geminiStatus = if (res.ok) {
                            "loaded ${res.liveModels.size} live, ${res.textModels.size} text"
                        } else {
                            res.error
                        }
                        fetchingGemini = false
                    }
                }
            )
            Text(
                text = "save gemini models",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    onSaveGeminiModels(geminiFastInput, geminiReasoningInput, geminiLiveInput)
                    geminiStatus = "saved gemini models"
                }
            )
        }
        if (geminiStatus.isNotBlank()) {
            Text(
                text = geminiStatus,
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Hairline(hairline)

        SectionLabel("multi-llm & github credentials (encrypted)")
        MinimalInputField(value = openAiKeyInput, onValueChange = { openAiKeyInput = it }, placeholder = if (openAiKeySet) "openai key saved (paste to replace)" else "openai api key (optional)")
        MinimalInputField(value = openAiModelInput, onValueChange = { openAiModelInput = it }, placeholder = "openai model (e.g. gpt-4o-mini)")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            Text("save openai", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable {
                onSaveOpenAi(openAiKeyInput.ifBlank { null }, openAiModelInput)
                openAiKeyInput = ""
            })
        }

        MinimalInputField(value = anthropicKeyInput, onValueChange = { anthropicKeyInput = it }, placeholder = if (anthropicKeySet) "claude key saved (paste to replace)" else "anthropic api key (optional)")
        MinimalInputField(value = anthropicModelInput, onValueChange = { anthropicModelInput = it }, placeholder = "claude model")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            Text("save claude", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable {
                onSaveAnthropic(anthropicKeyInput.ifBlank { null }, anthropicModelInput)
                anthropicKeyInput = ""
            })
        }

        MinimalInputField(value = customUrlInput, onValueChange = { customUrlInput = it }, placeholder = "custom openai base url (e.g. groq/openrouter)")
        MinimalInputField(value = customModelInput, onValueChange = { customModelInput = it }, placeholder = "custom model id")
        MinimalInputField(value = customKeyInput, onValueChange = { customKeyInput = it }, placeholder = "custom endpoint api key")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            Text("save custom", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable {
                onSaveCustomEndpoint(customUrlInput, customKeyInput.ifBlank { null }, customModelInput)
                customKeyInput = ""
            })
        }

        MinimalInputField(value = githubTokenInput, onValueChange = { githubTokenInput = it }, placeholder = if (githubTokenSet) "github token saved (paste to replace)" else "github personal access token (optional)")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            Text("save github token", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable {
                if (githubTokenInput.isNotBlank()) {
                    onSaveGitHubToken(githubTokenInput)
                    githubTokenInput = ""
                }
            })
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}
