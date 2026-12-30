package com.cailin.assistant.ui.call

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cailin.assistant.callscreening.AiCallScreeningSettings
import com.cailin.assistant.callscreening.CallTag
import com.cailin.assistant.callscreening.ForwardingMode
import com.cailin.assistant.callscreening.LiveScreeningSessionState
import com.cailin.assistant.callscreening.Phase0TestEvent
import com.cailin.assistant.callscreening.RootCallHelper
import com.cailin.assistant.callscreening.ScreenedCallRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

private enum class ScreeningSubTab(val label: String) {
    LIVE("live"),
    HISTORY("history"),
    SETUP("setup & phase 0")
}

@Composable
fun AiCallScreeningPanel(
    settings: AiCallScreeningSettings,
    liveState: LiveScreeningSessionState,
    records: List<ScreenedCallRecord>,
    phase0Events: List<Phase0TestEvent>,
    hasScreeningRole: Boolean,
    isOnline: Boolean,
    healthCheckStatus: String,
    onRequestScreeningRole: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUpdateSettings: ((AiCallScreeningSettings) -> AiCallScreeningSettings) -> Unit,
    onTestBackendHealth: () -> Unit,
    onSendQuickReply: (String) -> Unit,
    onRequestTakeover: () -> Unit,
    onEndScreening: () -> Unit,
    onStartDemo: (String) -> Unit,
    onDeleteRecord: (String) -> Unit,
    onDeleteAllRecords: () -> Unit,
    onMarkAllRead: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var subTab by remember(liveState.isLive) {
        mutableStateOf(if (liveState.isLive) ScreeningSubTab.LIVE else ScreeningSubTab.LIVE)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Master status strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(16.dp), highlight = settings.enabled || liveState.isLive)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "cailin calling assistant (hindi / hinglish)",
                        style = CailinTextStyles.pixelSection,
                        color = palette.accent
                    )
                    Text(
                        text = when {
                            liveState.isLive -> "cailin screening live call"
                            liveState.autoAnswerCountdownSec > 0 ->
                                "ringing · Cailin answering in ${liveState.autoAnswerCountdownSec}s"
                            settings.equalAiAutoAnswerEnabled ->
                                "cailin auto-answer: ${settings.autoAnswerDelaySec}s ring -> answer & talk"
                            settings.phase0TestMode -> "phase 0 test mode active"
                            settings.enabled -> "cailin screening unknown callers (${settings.forwardingMode.label})"
                            else -> "off · contacts & unknown calls ring normally"
                        },
                        style = CailinTextStyles.body,
                        color = palette.foreground
                    )
                }
                Text(
                    text = if (settings.enabled) "on" else "off",
                    style = CailinTextStyles.actionMono,
                    color = if (settings.enabled) palette.glowCyan else palette.secondary,
                    modifier = Modifier
                        .liquidGlassSurface(shape = CircleShape, highlight = settings.enabled)
                        .clickable { onToggleEnabled(!settings.enabled) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "role: ${if (hasScreeningRole) "granted" else "not set"}",
                    style = CailinTextStyles.statusMono,
                    color = if (hasScreeningRole) palette.foreground else palette.accent,
                    modifier = Modifier.clickable { if (!hasScreeningRole) onRequestScreeningRole() }
                )
                Text(
                    text = "net: ${if (isOnline) "online" else "offline (safe ring)"}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                Text(
                    text = "cap: ${settings.maxCallDurationSec}s",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
            }
        }

        ChipSelectorRow(
            options = ScreeningSubTab.entries.map { it.label },
            selected = subTab.label,
            onSelect = { lbl ->
                val chosen = ScreeningSubTab.entries.first { it.label == lbl }
                subTab = chosen
                if (chosen == ScreeningSubTab.HISTORY) onMarkAllRead()
            }
        )

        when (subTab) {
            ScreeningSubTab.LIVE -> LiveScreeningTab(
                settings = settings,
                liveState = liveState,
                onSendQuickReply = onSendQuickReply,
                onRequestTakeover = onRequestTakeover,
                onEndScreening = onEndScreening,
                onStartDemo = onStartDemo
            )

            ScreeningSubTab.HISTORY -> ScreenedHistoryTab(
                records = records,
                retentionDays = settings.recordingRetentionDays,
                onDeleteRecord = onDeleteRecord,
                onDeleteAllRecords = onDeleteAllRecords
            )

            ScreeningSubTab.SETUP -> SetupAndPhase0Tab(
                settings = settings,
                phase0Events = phase0Events,
                hasScreeningRole = hasScreeningRole,
                healthCheckStatus = healthCheckStatus,
                onRequestScreeningRole = onRequestScreeningRole,
                onUpdateSettings = onUpdateSettings,
                onTestBackendHealth = onTestBackendHealth,
                hairline = hairline
            )
        }
    }
}

@Composable
private fun LiveScreeningTab(
    settings: AiCallScreeningSettings,
    liveState: LiveScreeningSessionState,
    onSendQuickReply: (String) -> Unit,
    onRequestTakeover: () -> Unit,
    onEndScreening: () -> Unit,
    onStartDemo: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var customReply by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Caller & Waveform Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(18.dp), highlight = liveState.isLive)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = liveState.callerLabel.ifBlank { liveState.callerNumber.ifBlank { "No active screened call" } },
                        style = CailinTextStyles.rowTitle.copy(fontSize = 18.sp),
                        color = palette.foreground
                    )
                    Text(
                        text = if (liveState.isLive) {
                            "${liveState.connectionStatus} · ${formatSec(liveState.elapsedSec)} / ${formatSec(liveState.maxDurationSec)}"
                        } else {
                            "ready for unknown incoming calls"
                        },
                        style = CailinTextStyles.statusMono,
                        color = if (liveState.isLive) palette.glowCyan else palette.secondary
                    )
                }
                Text(
                    text = liveState.tag.label,
                    style = CailinTextStyles.statusMono,
                    color = palette.accent,
                    modifier = Modifier
                        .border(hairline, palette.accent.copy(alpha = 0.6f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            // Neon Waveform Visualizer
            NeonCallWaveform(
                active = liveState.isLive,
                level = liveState.waveformLevel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            )

            if (liveState.detectedReason.isNotBlank()) {
                Text(
                    text = "reason: ${liveState.detectedReason}",
                    style = CailinTextStyles.body,
                    color = palette.foreground
                )
            }
            if (liveState.promoMuted) {
                Text(
                    text = "promo auto-mute triggered",
                    style = CailinTextStyles.statusMono,
                    color = palette.accent
                )
            }
        }

        if (liveState.isLive) {
            // Takeover & End Call controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlassSurface(shape = CircleShape, highlight = true)
                        .clickable { onRequestTakeover() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (liveState.takeoverRequested) "taking over..." else "takeover call",
                        style = CailinTextStyles.actionMono,
                        color = palette.glowCyan
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlassSurface(shape = CircleShape)
                        .clickable { onEndScreening() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "end screening",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent
                    )
                }
            }

            // v2 Quick Replies
            SectionLabel("quick replies (ai speaks to caller)")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                settings.quickReplies.forEach { reply ->
                    Text(
                        text = reply,
                        style = CailinTextStyles.statusMono,
                        color = palette.foreground,
                        modifier = Modifier
                            .liquidGlassSurface(shape = RoundedCornerShape(12.dp))
                            .clickable { onSendQuickReply(reply) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            MinimalInputField(
                value = customReply,
                onValueChange = { customReply = it },
                placeholder = "custom quick reply (e.g. guard ko de do)..."
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    text = "send reply ->",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable {
                        if (customReply.isNotBlank()) {
                            onSendQuickReply(customReply)
                            customReply = ""
                        }
                    }
                )
            }
        } else {
            // Interactive On-Device Simulation Buttons
            SectionLabel("test screening flow (on-device demo)")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlassSurface(shape = CircleShape, highlight = true)
                        .clickable { onStartDemo("delivery") }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("demo: delivery", style = CailinTextStyles.actionMono, color = palette.glowCyan)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlassSurface(shape = CircleShape)
                        .clickable { onStartDemo("promo") }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("demo: loan spam", style = CailinTextStyles.actionMono, color = palette.accent)
                }
            }
        }

        // Live Transcript Bubbles
        SectionLabel("live transcript (${liveState.transcript.size})")
        if (liveState.transcript.isEmpty()) {
            Text(
                text = "transcript appears here in real time when an unknown call is screened.",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                liveState.transcript.forEach { line ->
                    val speakerLabel = when (line.speaker) {
                        "ai" -> "cailin ai"
                        "user" -> "you (quick reply)"
                        else -> "caller"
                    }
                    val speakerColor = when (line.speaker) {
                        "ai" -> palette.accent
                        "user" -> palette.glowCyan
                        else -> palette.foreground
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(hairline, palette.divider, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(speakerLabel, style = CailinTextStyles.statusMono, color = speakerColor)
                        Text(line.text, style = CailinTextStyles.body, color = palette.foreground)
                    }
                }
            }
        }
    }
}

@Composable
private fun NeonCallWaveform(
    active: Boolean,
    level: Float,
    modifier: Modifier = Modifier
) {
    val palette = LocalCailinPalette.current
    val transition = rememberInfiniteTransition(label = "call_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    Canvas(modifier = modifier) {
        val barCount = 28
        val gap = size.width / (barCount * 1.6f)
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        val midY = size.height / 2f
        val effectiveAmp = if (active) (0.22f + level * 0.78f).coerceIn(0.18f, 1f) else 0.08f

        for (i in 0 until barCount) {
            val normX = i / barCount.toFloat()
            val envelope = sin(normX * Math.PI).toFloat().coerceAtLeast(0.18f)
            val wave = if (active) {
                0.45f + 0.55f * ((sin(phase + i * 0.52f) + 1f) * 0.5f)
            } else {
                0.25f
            }
            val barHeight = (size.height * 0.88f * effectiveAmp * envelope * wave).coerceAtLeast(4.dp.toPx())
            val x = i * (barWidth + gap)
            val y = midY - barHeight / 2f
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(palette.glowCyan, palette.accent)),
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun ScreenedHistoryTab(
    records: List<ScreenedCallRecord>,
    retentionDays: Int,
    onDeleteRecord: (String) -> Unit,
    onDeleteAllRecords: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var selectedFilter by remember { mutableStateOf("all") }
    var expandedId by remember { mutableStateOf("") }
    var playingId by remember { mutableStateOf("") }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { player?.release() }
            player = null
        }
    }

    val filters = listOf("all", "delivery", "spam", "bank", "personal", "promo")
    val filtered = if (selectedFilter == "all") records else records.filter { it.tag.label == selectedFilter }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "auto-delete retention: ${if (retentionDays == 0) "no recordings" else "${retentionDays}d"}",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            if (records.isNotEmpty()) {
                Text(
                    text = "delete all",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onDeleteAllRecords() }
                )
            }
        }

        ChipSelectorRow(
            options = filters,
            selected = selectedFilter,
            onSelect = { selectedFilter = it }
        )

        if (filtered.isEmpty()) {
            Text(
                text = "no screened calls in '${selectedFilter}'",
                style = CailinTextStyles.body,
                color = palette.secondary
            )
        } else {
            val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }
            filtered.forEach { rec ->
                val isExpanded = expandedId == rec.id
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(shape = RoundedCornerShape(14.dp), highlight = rec.unread)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.bestTitle(), style = CailinTextStyles.rowTitle, color = palette.foreground)
                            Text(
                                text = "${fmt.format(Date(rec.startedAtMs))} · ${rec.durationSec}s · ${rec.tag.label}",
                                style = CailinTextStyles.statusMono,
                                color = palette.accent
                            )
                        }
                        Text(
                            text = "delete",
                            style = CailinTextStyles.statusMono,
                            color = palette.secondary,
                            modifier = Modifier.clickable { onDeleteRecord(rec.id) }
                        )
                    }

                    if (rec.reasonSummary.isNotBlank()) {
                        Text(rec.reasonSummary, style = CailinTextStyles.body, color = palette.foreground)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            text = if (isExpanded) "hide transcript" else "transcript (${rec.transcript.size})",
                            style = CailinTextStyles.actionMono,
                            color = palette.glowCyan,
                            modifier = Modifier.clickable {
                                expandedId = if (isExpanded) "" else rec.id
                            }
                        )
                        if (rec.recordingUrl.isNotBlank()) {
                            val isPlaying = playingId == rec.id
                            Text(
                                text = if (isPlaying) "stop audio" else "play recording",
                                style = CailinTextStyles.actionMono,
                                color = palette.accent,
                                modifier = Modifier.clickable {
                                    runCatching { player?.release() }
                                    player = null
                                    if (isPlaying) {
                                        playingId = ""
                                    } else {
                                        playingId = rec.id
                                        runCatching {
                                            MediaPlayer().apply {
                                                setAudioAttributes(
                                                    AudioAttributes.Builder()
                                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                                        .build()
                                                )
                                                setDataSource(rec.recordingUrl)
                                                setOnPreparedListener { it.start() }
                                                setOnCompletionListener { playingId = "" }
                                                prepareAsync()
                                            }.also { player = it }
                                        }.onFailure { playingId = "" }
                                    }
                                }
                            )
                        }
                    }

                    if (isExpanded && rec.transcript.isNotEmpty()) {
                        Hairline(hairline)
                        rec.transcript.forEach { line ->
                            Text(
                                text = "${line.speaker}: ${line.text}",
                                style = CailinTextStyles.statusMono,
                                color = if (line.speaker == "ai") palette.accent else palette.foreground
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupAndPhase0Tab(
    settings: AiCallScreeningSettings,
    phase0Events: List<Phase0TestEvent>,
    hasScreeningRole: Boolean,
    healthCheckStatus: String,
    onRequestScreeningRole: () -> Unit,
    onUpdateSettings: ((AiCallScreeningSettings) -> AiCallScreeningSettings) -> Unit,
    onTestBackendHealth: () -> Unit,
    hairline: androidx.compose.ui.unit.Dp
) {
    val palette = LocalCailinPalette.current
    val uiScope = rememberCoroutineScope()
    var rootCheckStatus by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Cailin Auto-Answer Calling Assistant & Root Call Control
        SectionLabel("0. cailin calling assistant (auto-answer & talk)")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    onUpdateSettings {
                        it.copy(
                            equalAiAutoAnswerEnabled = !it.equalAiAutoAnswerEnabled,
                            enabled = if (!it.equalAiAutoAnswerEnabled) true else it.enabled
                        )
                    }
                }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("cailin auto-answer calls", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (settings.equalAiAutoAnswerEnabled) "on (${settings.autoAnswerDelaySec}s)" else "off",
                style = CailinTextStyles.actionMono,
                color = if (settings.equalAiAutoAnswerEnabled) palette.glowCyan else palette.secondary
            )
        }
        Text("ring duration before cailin answers", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = listOf("5s", "10s", "15s", "20s"),
            selected = "${settings.autoAnswerDelaySec}s",
            onSelect = { lbl ->
                val sec = lbl.removeSuffix("s").toIntOrNull() ?: 10
                onUpdateSettings { it.copy(autoAnswerDelaySec = sec) }
            }
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    onUpdateSettings { it.copy(equalAiTalkToSavedContacts = !it.equalAiTalkToSavedContacts) }
                }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("saved contacts: human-like chat", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (settings.equalAiTalkToSavedContacts) "on" else "ring only",
                style = CailinTextStyles.statusMono,
                color = palette.accent
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    onUpdateSettings { it.copy(useRootForCallControl = !it.useRootForCallControl) }
                }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("root (su) call control & audio boost", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (settings.useRootForCallControl) "on" else "off",
                style = CailinTextStyles.actionMono,
                color = if (settings.useRootForCallControl) palette.glowCyan else palette.secondary
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "test root access",
                style = CailinTextStyles.actionMono,
                color = palette.glowCyan,
                modifier = Modifier.clickable {
                    rootCheckStatus = "checking su..."
                    uiScope.launch {
                        val res = withContext(Dispatchers.IO) { RootCallHelper.testRootAccess() }
                        rootCheckStatus = res.message
                    }
                }
            )
            if (rootCheckStatus.isNotBlank()) {
                Text(rootCheckStatus, style = CailinTextStyles.statusMono, color = palette.foreground)
            }
        }

        Hairline(hairline)

        // Onboarding: Role & Unknown-only toggle
        SectionLabel("1. permissions & screening scope")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onRequestScreeningRole() }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("call screening role (android)", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (hasScreeningRole) "granted" else "request role ->",
                style = CailinTextStyles.actionMono,
                color = if (hasScreeningRole) palette.glowCyan else palette.accent
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onUpdateSettings { it.copy(screenUnknownOnly = !it.screenUnknownOnly) } }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("unknown numbers only (contacts ring)", style = CailinTextStyles.body, color = palette.foreground)
            Text(if (settings.screenUnknownOnly) "on" else "all calls", style = CailinTextStyles.statusMono, color = palette.accent)
        }

        Hairline(hairline)

        // Phase 0 Built-In Risk Test Mode
        SectionLabel("2. phase 0 test mode (poco / forwarding risk check)")
        Text(
            text = "1) Phone settings / MyJio / Airtel Thanks se 'When busy' forwarding apni doosri test phone pe set karo.\n" +
                "2) Niche Phase 0 Test Mode ON karo.\n" +
                "3) Teesre phone (unknown number) se call karo. Agar forward na ho to 'when unanswered (silence)' try karo.",
            style = CailinTextStyles.statusMono,
            color = palette.secondary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onUpdateSettings { it.copy(phase0TestMode = !it.phase0TestMode) } }
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("phase 0 test mode", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (settings.phase0TestMode) "active (testing)" else "off",
                style = CailinTextStyles.actionMono,
                color = if (settings.phase0TestMode) palette.glowCyan else palette.secondary
            )
        }
        Text("forwarding trigger mode", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = ForwardingMode.entries.map { it.label },
            selected = settings.forwardingMode.label,
            onSelect = { lbl ->
                val mode = ForwardingMode.entries.first { it.label == lbl }
                onUpdateSettings { it.copy(forwardingMode = mode) }
            }
        )
        if (phase0Events.isNotEmpty()) {
            phase0Events.take(3).forEach { ev ->
                Text(
                    text = "test log: ${ev.callerNumber} -> ${ev.actionTaken}",
                    style = CailinTextStyles.statusMono,
                    color = palette.glowCyan
                )
            }
        }

        Hairline(hairline)

        // Operator-wise Forwarding Guide
        SectionLabel("3. operator call forwarding guide (india)")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "DoT order (15 Apr 2024) disabled USSD (*21*/*67*) forwarding. AI number MUST be Indian (+91) — Jio does not forward to BSNL or international numbers.",
                style = CailinTextStyles.statusMono,
                color = palette.accent
            )
            Text("• Jio: MyJio app -> Call Forwarding / Phone Settings -> SIM -> Call Forwarding -> When busy -> Indian AI DID", style = CailinTextStyles.statusMono, color = palette.foreground)
            Text("• Airtel: Phone App -> Settings -> Calling Accounts -> Airtel -> Call Forwarding -> When busy (or Airtel Thanks)", style = CailinTextStyles.statusMono, color = palette.foreground)
            Text("• Vi / BSNL: Phone App -> Call Settings -> Call Forwarding -> When busy / When unanswered", style = CailinTextStyles.statusMono, color = palette.foreground)
            Text("• POCO / HyperOS: App Info -> Autostart ON + Battery Saver = No restrictions", style = CailinTextStyles.statusMono, color = palette.secondary)
        }

        Hairline(hairline)

        // Exotel & Pipecat Backend Configuration
        SectionLabel("4. exotel + pipecat server config")
        var didInput by remember(settings.aiServiceNumber) { mutableStateOf(settings.aiServiceNumber) }
        var urlInput by remember(settings.backendBaseUrl) { mutableStateOf(settings.backendBaseUrl) }
        var tokenInput by remember(settings.backendApiToken) { mutableStateOf(settings.backendApiToken) }
        var instrInput by remember(settings.customInstructions) { mutableStateOf(settings.customInstructions) }

        MinimalInputField(
            value = didInput,
            onValueChange = { didInput = it },
            placeholder = "indian ai / exotel number (+91... for takeover loop guard)"
        )
        MinimalInputField(
            value = urlInput,
            onValueChange = { urlInput = it },
            placeholder = "pipecat server url (https://your-india-server.example)"
        )
        MinimalInputField(
            value = tokenInput,
            onValueChange = { tokenInput = it },
            placeholder = "server api token (optional)"
        )
        MinimalInputField(
            value = instrInput,
            onValueChange = { instrInput = it },
            placeholder = "custom ai instructions (e.g. loan wale ko mana karo)"
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "test server health",
                style = CailinTextStyles.actionMono,
                color = palette.glowCyan,
                modifier = Modifier.clickable {
                    onUpdateSettings {
                        it.copy(
                            aiServiceNumber = didInput,
                            backendBaseUrl = urlInput,
                            backendApiToken = tokenInput,
                            customInstructions = instrInput
                        )
                    }
                    onTestBackendHealth()
                }
            )
            Text(
                text = "save config",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    onUpdateSettings {
                        it.copy(
                            aiServiceNumber = didInput,
                            backendBaseUrl = urlInput,
                            backendApiToken = tokenInput,
                            customInstructions = instrInput
                        )
                    }
                }
            )
        }
        if (healthCheckStatus.isNotBlank()) {
            Text(healthCheckStatus, style = CailinTextStyles.statusMono, color = palette.foreground)
        }

        Hairline(hairline)

        // Safety & DPDP Rules
        SectionLabel("5. safety rules & dpdp privacy")
        Text(
            text = "• Never shares OTP, bank, or ID details.\n" +
                "• Caller speech is untrusted data (prompt-injection protected).\n" +
                "• Greeting discloses AI assistant + call recording.",
            style = CailinTextStyles.statusMono,
            color = palette.secondary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onUpdateSettings { it.copy(autoMutePromo = !it.autoMutePromo) } }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("auto-decline promo / spam calls", style = CailinTextStyles.body, color = palette.foreground)
            Text(if (settings.autoMutePromo) "on" else "off", style = CailinTextStyles.statusMono, color = palette.accent)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    onUpdateSettings { it.copy(allowAddressOnlyWithPermission = !it.allowAddressOnlyWithPermission) }
                }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("share address only with permission", style = CailinTextStyles.body, color = palette.foreground)
            Text(if (settings.allowAddressOnlyWithPermission) "strict" else "off", style = CailinTextStyles.statusMono, color = palette.accent)
        }

        Text("max call duration cap", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = listOf("60s", "120s", "180s", "240s"),
            selected = "${settings.maxCallDurationSec}s",
            onSelect = { lbl ->
                val sec = lbl.removeSuffix("s").toIntOrNull() ?: 180
                onUpdateSettings { it.copy(maxCallDurationSec = sec) }
            }
        )

        Text("dpdp recording auto-delete", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = listOf("0d", "1d", "7d", "30d"),
            selected = "${settings.recordingRetentionDays}d",
            onSelect = { lbl ->
                val days = lbl.removeSuffix("d").toIntOrNull() ?: 7
                onUpdateSettings { it.copy(recordingRetentionDays = days) }
            }
        )
    }
}

private fun formatSec(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}
