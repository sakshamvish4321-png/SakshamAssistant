package com.saksham.cailin.ui.chat

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.saksham.cailin.data.ChatMessage
import com.saksham.cailin.engine.EngineStatusSnapshot
import com.saksham.cailin.ui.theme.LocalSakshamPalette
import com.saksham.cailin.ui.theme.SakshamTextStyles

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    streamingReply: String,
    isGenerating: Boolean,
    engineStatus: EngineStatusSnapshot,
    onSend: (String, Boolean) -> Unit,
    onCancelGeneration: () -> Unit,
    onClearHistory: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalSakshamPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    var speakReplies by remember { mutableStateOf(false) }

    LaunchedEffect(messages.size, streamingReply) {
        if (messages.isNotEmpty() || streamingReply.isNotEmpty()) {
            val targetIndex = (messages.size + if (streamingReply.isNotEmpty()) 1 else 0) - 1
            if (targetIndex >= 0) {
                runCatching { listState.animateScrollToItem(targetIndex) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "cailin chat",
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(
                    text = if (speakReplies) "tts:on" else "tts:off",
                    style = SakshamTextStyles.actionMono,
                    color = if (speakReplies) palette.foreground else palette.secondary,
                    modifier = Modifier.clickable { speakReplies = !speakReplies }
                )
                Text(
                    text = "clear",
                    style = SakshamTextStyles.actionMono,
                    color = palette.secondary,
                    modifier = Modifier.clickable(onClick = onClearHistory)
                )
                Text(
                    text = "orb",
                    style = SakshamTextStyles.actionMono,
                    color = palette.foreground,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                )
            }
        }

        Text(
            text = "local ai: ${engineStatus.localAiLabel.lowercase()} · model: ${engineStatus.modelLabel.lowercase()} · offline: ${if (engineStatus.offlineModeActive) "active" else "inactive"}",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { Spacer(modifier = Modifier.height(6.dp)) }

            if (messages.isEmpty() && streamingReply.isEmpty()) {
                item {
                    Text(
                        text = "offline text & voice chat ready. ask in english, hindi, or hinglish.",
                        style = SakshamTextStyles.caption,
                        color = palette.secondary,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatBubbleRow(
                    role = msg.role,
                    text = msg.text,
                    source = msg.source
                )
            }

            if (streamingReply.isNotEmpty() || isGenerating) {
                item(key = "streaming") {
                    ChatBubbleRow(
                        role = "assistant",
                        text = streamingReply.ifEmpty { "..." },
                        source = "local"
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(6.dp)) }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                cursorBrush = SolidColor(palette.foreground),
                textStyle = SakshamTextStyles.body.copy(color = palette.foreground),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (input.isEmpty()) {
                            Text(
                                text = "message cailin offline...",
                                style = SakshamTextStyles.body,
                                color = palette.secondary
                            )
                        }
                        inner()
                    }
                }
            )

            if (isGenerating) {
                Text(
                    text = "stop",
                    style = SakshamTextStyles.actionMono,
                    color = palette.foreground,
                    modifier = Modifier
                        .clickable(onClick = onCancelGeneration)
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )
            } else {
                Text(
                    text = "send",
                    style = SakshamTextStyles.actionMono,
                    color = if (input.isNotBlank()) palette.foreground else palette.secondary,
                    modifier = Modifier
                        .clickable(enabled = input.isNotBlank()) {
                            val text = input
                            input = ""
                            onSend(text, speakReplies)
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun ChatBubbleRow(
    role: String,
    text: String,
    source: String
) {
    val palette = LocalSakshamPalette.current
    val isUser = role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = if (isUser) "you" else "cailin ($source)",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary
        )
        Text(
            text = text,
            style = SakshamTextStyles.body,
            color = palette.foreground
        )
    }
}
