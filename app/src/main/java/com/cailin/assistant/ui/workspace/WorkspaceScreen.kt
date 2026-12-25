package com.cailin.assistant.ui.workspace

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.multimodal.ProcessedAttachment
import com.cailin.assistant.service.CailinController
import com.cailin.assistant.system.ClipboardHelper
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import kotlinx.coroutines.launch

/**
 * Unified AI Workspace hosting Multi-LLM Chat + Multimodal, Autonomous Agent + Workflows,
 * Internet Intelligence, Developer Intelligence, Semantic Memory/KB, and Offline Models.
 */
@Composable
fun WorkspaceScreen(
    controller: CailinController,
    sharedAttachments: List<ProcessedAttachment>,
    sharedText: String,
    onConsumeShared: () -> Unit,
    onPickFiles: () -> Unit,
    onImportGguf: () -> Unit,
    hasCameraPermission: () -> Boolean,
    onRequestCameraPermission: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val messages by controller.chatHistoryStore.messages.collectAsState()
    val summary by controller.chatHistoryStore.conversationSummary.collectAsState()
    val profile by controller.chatHistoryStore.profile.collectAsState()
    val knowledgeDocs by controller.chatHistoryStore.knowledgeDocs.collectAsState()
    val memories by controller.memoryStore.memories.collectAsState()
    val routerConfig by controller.llmProviderStore.config.collectAsState()
    val isOnline by controller.networkMonitor.isOnline.collectAsState()
    val installState by controller.modelManager.installState.collectAsState()
    val loadState by controller.localLlmEngine.loadState.collectAsState()
    val agentState by controller.agentEngine.state.collectAsState()
    val workflows by controller.workflowStore.workflows.collectAsState()
    val scheduledTasks by controller.workflowStore.scheduledTasks.collectAsState()
    val reminders by controller.reminderStore.reminders.collectAsState()

    var activeTab by remember { mutableStateOf("chat") }
    val attachments = remember { mutableStateListOf<ProcessedAttachment>() }
    var busy by remember { mutableStateOf(false) }
    var statusNote by remember { mutableStateOf("") }
    var showCamera by remember { mutableStateOf(false) }

    LaunchedEffect(sharedAttachments, sharedText) {
        if (sharedAttachments.isNotEmpty() || sharedText.isNotBlank()) {
            attachments.addAll(sharedAttachments)
            if (sharedText.isNotBlank()) {
                statusNote = "shared text ready: ${sharedText.take(80)}"
            }
            onConsumeShared()
        }
    }

    val lastAssistantMsg = messages.lastOrNull { it.role == "assistant" }?.text.orEmpty()
    val suggestions = remember(lastAssistantMsg) {
        controller.chatHistoryStore.buildContextSuggestions(lastAssistantMsg)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "workspace · ${if (isOnline) "online" else "offline"}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                Text(
                    text = "done",
                    style = CailinTextStyles.actionMono,
                    color = palette.foreground,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                )
            }

            ChipSelectorRow(
                options = listOf("chat", "agent", "web", "dev", "memory", "models"),
                selected = activeTab,
                onSelect = { activeTab = it }
            )
            Hairline(hairline)

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    "chat" -> WorkspaceChatTab(
                        messages = messages,
                        summary = summary,
                        attachments = attachments,
                        suggestions = suggestions,
                        reasoningMode = routerConfig.reasoningMode,
                        busy = busy,
                        statusNote = statusNote,
                        onToggleReasoning = {
                            controller.llmProviderStore.setReasoningMode(!routerConfig.reasoningMode)
                        },
                        onPickFiles = onPickFiles,
                        onOpenCamera = {
                            if (hasCameraPermission()) showCamera = true
                            else onRequestCameraPermission()
                        },
                        onAttachClipboard = {
                            val clip = ClipboardHelper.readText(context)
                            if (clip.isNotBlank()) {
                                attachments.add(
                                    ProcessedAttachment(
                                        displayName = "clipboard.txt",
                                        mimeType = "text/plain",
                                        extractedText = clip,
                                        payloads = emptyList()
                                    )
                                )
                            } else {
                                statusNote = "clipboard empty"
                            }
                        },
                        onRemoveAttachment = { idx ->
                            if (idx in attachments.indices) attachments.removeAt(idx)
                        },
                        onSendPrompt = { text ->
                            busy = true
                            statusNote = ""
                            val snap = attachments.toList()
                            attachments.clear()
                            scope.launch {
                                val payloads = snap.flatMap { it.payloads }
                                val ocr = snap.mapNotNull {
                                    if (it.extractedText.isBlank()) null
                                    else "[${it.displayName}]\n${it.extractedText}"
                                }.joinToString("\n\n")
                                val reply = controller.sendWorkspaceMessage(
                                    userText = text,
                                    attachments = payloads,
                                    extractedContext = ocr,
                                    forceReasoning = routerConfig.reasoningMode
                                )
                                statusNote = if (reply.ok) {
                                    "${reply.providerUsed.label} (${reply.modelUsed}) · ${reply.latencyMs}ms"
                                } else {
                                    reply.error
                                }
                                busy = false
                            }
                        },
                        onClearChat = { controller.chatHistoryStore.clearConversation() }
                    )

                    "agent" -> WorkspaceAgentTab(
                        agentState = agentState,
                        workflows = workflows,
                        scheduledTasks = scheduledTasks,
                        reminders = reminders,
                        onStartGoal = { controller.agentEngine.startGoal(it) },
                        onApproveStep = { controller.agentEngine.approvePendingStep(it) },
                        onCancelAgent = { controller.agentEngine.cancel() },
                        onRunWorkflow = { controller.agentEngine.runWorkflow(it) },
                        onScheduleTask = { title, prompt, interval, delay ->
                            controller.workflowStore.scheduleTask(title, prompt, interval, delay)
                        },
                        onCancelScheduledTask = { controller.workflowStore.cancelTask(it) },
                        onAddReminder = { title, mins -> controller.reminderStore.addReminder(title, mins) },
                        onCompleteReminder = { controller.reminderStore.markCompleted(it) }
                    )

                    "web" -> WorkspaceWebTab(webClient = controller.webClient)

                    "dev" -> WorkspaceDevTab(
                        devIntelligence = controller.devIntelligence,
                        onCopyText = {
                            ClipboardHelper.writeText(context, it)
                            controller.showTransientError("copied to clipboard")
                        }
                    )

                    "memory" -> WorkspaceMemoryTab(
                        profile = profile,
                        knowledgeDocs = knowledgeDocs,
                        memoryCount = memories.size,
                        onSearchSemantic = { controller.chatHistoryStore.semanticSearch(it) },
                        onSaveProfile = { bio, city, interests ->
                            controller.chatHistoryStore.updateProfile(bio, city, interests)
                        },
                        onAddKnowledgeDoc = { t, c, tags ->
                            controller.chatHistoryStore.addKnowledgeDoc(t, c, tags)
                        },
                        onRemoveKnowledgeDoc = { controller.chatHistoryStore.removeKnowledgeDoc(it) }
                    )

                    "models" -> WorkspaceModelsTab(
                        config = routerConfig,
                        isOnline = isOnline,
                        openAiKeySet = controller.llmProviderStore.getOpenAiKey().isNotBlank(),
                        anthropicKeySet = controller.llmProviderStore.getAnthropicKey().isNotBlank(),
                        githubTokenSet = controller.llmProviderStore.getGitHubToken().isNotBlank(),
                        installState = installState,
                        loadState = loadState,
                        installedModels = controller.modelManager.listInstalledModels(),
                        onSelectRoutingMode = { controller.llmProviderStore.setRoutingMode(it) },
                        onSelectVoicePolicy = { controller.llmProviderStore.setVoiceEnginePolicy(it) },
                        onSelectProvider = { controller.llmProviderStore.setPreferredProvider(it) },
                        onSaveOpenAi = { key, model -> controller.llmProviderStore.setOpenAiConfig(key, model) },
                        onSaveAnthropic = { key, model -> controller.llmProviderStore.setAnthropicConfig(key, model) },
                        onSaveCustomEndpoint = { u, k, m -> controller.llmProviderStore.setCustomEndpointConfig(u, k, m) },
                        onSaveGitHubToken = { controller.llmProviderStore.setGitHubToken(it) },
                        onDownloadPreset = { controller.modelManager.startPresetDownload(it) },
                        onCancelDownload = { controller.modelManager.cancelDownload() },
                        onImportGguf = onImportGguf,
                        onSelectLocalModel = { controller.llmProviderStore.setLocalRuntime(modelFileName = it) },
                        onDeleteLocalModel = { controller.modelManager.deleteModel(it) },
                        onSelectContextSize = { controller.llmProviderStore.setLocalRuntime(contextSize = it) },
                        onSelectThreads = { controller.llmProviderStore.setLocalRuntime(threads = it) }
                    )
                }
            }
        }

        if (showCamera) {
            LiveCameraModal(
                onCaptured = { bmp: Bitmap ->
                    showCamera = false
                    scope.launch {
                        val ocr = controller.multimodalProcessor.runOcrOnBitmap(bmp)
                        val payload = controller.multimodalProcessor.bitmapToPayload(bmp, "camera.jpg")
                        bmp.recycle()
                        attachments.add(
                            ProcessedAttachment(
                                displayName = "camera.jpg",
                                mimeType = "image/jpeg",
                                extractedText = ocr,
                                payloads = listOf(payload)
                            )
                        )
                        activeTab = "chat"
                    }
                },
                onClose = { showCamera = false }
            )
        }
    }
}
