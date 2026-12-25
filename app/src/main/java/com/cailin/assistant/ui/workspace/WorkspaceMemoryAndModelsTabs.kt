package com.cailin.assistant.ui.workspace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.data.AiRoutingMode
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.KnowledgeDoc
import com.cailin.assistant.data.LlmProviderType
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.data.UserProfile
import com.cailin.assistant.data.VoiceEnginePolicy
import com.cailin.assistant.llm.LocalModelLoadState
import com.cailin.assistant.llm.LocalModelPreset
import com.cailin.assistant.llm.ModelInstallState
import com.cailin.assistant.llm.ModelManager
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import java.io.File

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
    installState: ModelInstallState,
    loadState: LocalModelLoadState,
    installedModels: List<File>,
    onSelectRoutingMode: (AiRoutingMode) -> Unit,
    onSelectVoicePolicy: (VoiceEnginePolicy) -> Unit,
    onSelectProvider: (LlmProviderType) -> Unit,
    onSaveOpenAi: (String?, String?) -> Unit,
    onSaveAnthropic: (String?, String?) -> Unit,
    onSaveCustomEndpoint: (String?, String?, String?) -> Unit,
    onSaveGitHubToken: (String) -> Unit,
    onDownloadPreset: (LocalModelPreset) -> Unit,
    onCancelDownload: () -> Unit,
    onImportGguf: () -> Unit,
    onSelectLocalModel: (String) -> Unit,
    onDeleteLocalModel: (String) -> Unit,
    onSelectContextSize: (Int) -> Unit,
    onSelectThreads: (Int) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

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
        Hairline(hairline)

        SectionLabel("offline llama.cpp engine (${loadState.name.lowercase()})")
        when (installState) {
            is ModelInstallState.Downloading -> {
                val pct = (installState.progress * 100).toInt()
                val mb = installState.bytesRead / (1024 * 1024)
                val totalMb = installState.totalBytes / (1024 * 1024)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("downloading: $pct% ($mb / $totalMb MB)", style = CailinTextStyles.statusMono, color = palette.accent)
                    Text("cancel", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onCancelDownload() })
                }
            }
            is ModelInstallState.Verifying -> Text("verifying gguf...", style = CailinTextStyles.statusMono, color = palette.accent)
            is ModelInstallState.Error -> Text("error: ${installState.message}", style = CailinTextStyles.statusMono, color = palette.secondary)
            else -> Unit
        }

        ModelManager.MODEL_CATALOG.forEach { preset ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(preset.name, style = CailinTextStyles.body, color = palette.foreground)
                    Text("~${preset.approxSizeMb} MB gguf", style = CailinTextStyles.statusMono, color = palette.secondary)
                }
                Text("download", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onDownloadPreset(preset) })
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            Text("+ import local .gguf file", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onImportGguf() })
        }

        if (installedModels.isNotEmpty()) {
            SectionLabel("installed offline models")
            installedModels.forEach { file ->
                val active = file.name == config.activeLocalModelFile
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${file.name} (${file.length() / (1024 * 1024)} MB)",
                        style = CailinTextStyles.body,
                        color = if (active) palette.accent else palette.foreground,
                        modifier = Modifier.weight(1f).clickable { onSelectLocalModel(file.name) }
                    )
                    Text("del", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onDeleteLocalModel(file.name) })
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text("context window", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = CailinConstants.SUPPORTED_CONTEXT_SIZES.map { it.toString() },
            selected = config.localContextSize.toString(),
            onSelect = { onSelectContextSize(it.toInt()) }
        )
        Text("cpu threads", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = CailinConstants.SUPPORTED_THREAD_COUNTS.map { it.toString() },
            selected = config.localThreads.toString(),
            onSelect = { onSelectThreads(it.toInt()) }
        )
        Spacer(modifier = Modifier.height(36.dp))
    }
}
