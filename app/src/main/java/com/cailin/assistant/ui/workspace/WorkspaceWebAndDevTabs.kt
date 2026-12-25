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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.dev.DeveloperIntelligence
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.web.WebIntelligenceClient
import kotlinx.coroutines.launch

@Composable
fun WorkspaceWebTab(
    webClient: WebIntelligenceClient
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf("search") }
    var input by remember { mutableStateOf("") }
    var extraLang by remember { mutableStateOf("Hindi") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SectionLabel("internet intelligence")
        ChipSelectorRow(
            options = listOf("search", "analyze url", "fact check", "weather", "news", "translate"),
            selected = mode,
            onSelect = { mode = it }
        )
        Spacer(modifier = Modifier.height(10.dp))
        MinimalInputField(
            value = input,
            onValueChange = { input = it },
            placeholder = when (mode) {
                "analyze url" -> "https://example.com"
                "weather" -> "city name (e.g. Delhi)"
                "news" -> "topic (e.g. technology, india)"
                "translate" -> "text to translate..."
                "fact check" -> "claim to verify..."
                else -> "search query..."
            }
        )
        if (mode == "translate") {
            Spacer(modifier = Modifier.height(6.dp))
            MinimalInputField(value = extraLang, onValueChange = { extraLang = it }, placeholder = "target language")
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
            Text(
                text = if (busy) "fetching..." else "run $mode",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (busy) return@clickable
                    busy = true
                    scope.launch {
                        output = when (mode) {
                            "search" -> webClient.searchAndSummarize(input)
                            "analyze url" -> webClient.analyzeWebsite(input)
                            "fact check" -> webClient.verifyFact(input)
                            "weather" -> webClient.fetchWeather(input).let { "${it.summary}\n\nSource: ${it.sourceUrl}" }
                            "news" -> webClient.fetchNews(input).joinToString("\n\n") { "• ${it.title}\n  ${it.link}" }
                            "translate" -> webClient.translate(input, extraLang)
                            else -> ""
                        }
                        busy = false
                    }
                }
            )
        }
        Hairline(hairline)
        if (output.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(output, style = CailinTextStyles.body, color = palette.foreground)
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
fun WorkspaceDevTab(
    devIntelligence: DeveloperIntelligence,
    onCopyText: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf("code") }
    var promptInput by remember { mutableStateOf("") }
    var repoName by remember { mutableStateOf("") }
    var filePath by remember { mutableStateOf("") }
    var apiMethod by remember { mutableStateOf("GET") }
    var apiUrl by remember { mutableStateOf("https://httpbin.org/get") }
    var apiHeaders by remember { mutableStateOf("") }
    var apiBody by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SectionLabel("developer intelligence")
        ChipSelectorRow(
            options = listOf("code", "debug", "docs", "terminal", "github", "api test", "logs"),
            selected = mode,
            onSelect = { mode = it }
        )
        Spacer(modifier = Modifier.height(10.dp))

        when (mode) {
            "github" -> {
                MinimalInputField(value = repoName, onValueChange = { repoName = it }, placeholder = "owner/repo (e.g. square/okhttp)")
                MinimalInputField(value = filePath, onValueChange = { filePath = it }, placeholder = "optional file path (e.g. README.md)")
                Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "my repos",
                        style = CailinTextStyles.actionMono,
                        color = palette.foreground,
                        modifier = Modifier.clickable {
                            if (busy) return@clickable
                            busy = true
                            scope.launch {
                                val repos = devIntelligence.listGitHubRepos()
                                output = if (repos.isEmpty()) "No repos found (set GitHub token in Models/Providers tab)."
                                else repos.joinToString("\n") { "${it.fullName} [${if (it.isPrivate) "private" else "public"}] - ${it.description}" }
                                busy = false
                            }
                        }
                    )
                    Text(
                        if (busy) "analyzing..." else "analyze repo",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable {
                            if (busy || repoName.isBlank()) return@clickable
                            busy = true
                            scope.launch {
                                output = if (filePath.isNotBlank()) {
                                    devIntelligence.fetchGitHubFileAndAnalyze(repoName, filePath)
                                } else {
                                    devIntelligence.analyzeGitHubRepo(repoName)
                                }
                                busy = false
                            }
                        }
                    )
                }
            }
            "api test" -> {
                ChipSelectorRow(options = listOf("GET", "POST", "PUT", "DELETE"), selected = apiMethod, onSelect = { apiMethod = it })
                MinimalInputField(value = apiUrl, onValueChange = { apiUrl = it }, placeholder = "https://...")
                MinimalInputField(value = apiHeaders, onValueChange = { apiHeaders = it }, placeholder = "headers (Key: Value per line)")
                if (apiMethod != "GET" && apiMethod != "DELETE") {
                    MinimalInputField(value = apiBody, onValueChange = { apiBody = it }, placeholder = "JSON body")
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    Text(
                        if (busy) "sending..." else "send request",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable {
                            if (busy) return@clickable
                            busy = true
                            scope.launch {
                                val res = devIntelligence.testApiEndpoint(apiMethod, apiUrl, apiHeaders, apiBody)
                                output = "HTTP ${res.statusCode} · ${res.latencyMs}ms\n\n${res.responseBody}"
                                busy = false
                            }
                        }
                    )
                }
            }
            else -> {
                MinimalInputField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    placeholder = when (mode) {
                        "logs" -> "paste crash stacktrace or logcat..."
                        "terminal" -> "describe command or shell task..."
                        "debug" -> "paste buggy code & error..."
                        "docs" -> "paste code to document..."
                        else -> "describe feature or paste code..."
                    }
                )
                Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    Text(
                        if (busy) "analyzing..." else "run $mode",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable {
                            if (busy || promptInput.isBlank()) return@clickable
                            busy = true
                            scope.launch {
                                output = if (mode == "logs") {
                                    devIntelligence.analyzeErrorLog(promptInput)
                                } else {
                                    devIntelligence.runCodingAssistant(mode, promptInput)
                                }
                                busy = false
                            }
                        }
                    )
                }
            }
        }
        Hairline(hairline)
        if (output.isNotBlank()) {
            Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                Text("copy output", style = CailinTextStyles.statusMono, color = palette.accent, modifier = Modifier.clickable { onCopyText(output) })
            }
            Text(output, style = CailinTextStyles.body, color = palette.foreground, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}
