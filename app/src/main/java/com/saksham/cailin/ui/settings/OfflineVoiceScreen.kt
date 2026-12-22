package com.saksham.cailin.ui.settings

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.saksham.cailin.data.SakshamConstants
import com.saksham.cailin.ui.theme.LocalSakshamPalette
import com.saksham.cailin.ui.theme.SakshamTextStyles
import com.saksham.cailin.voice.SttOfflineDiagnostics
import com.saksham.cailin.voice.TtsVoiceDiagnostics

@Composable
fun OfflineVoiceScreen(
    voiceConversationMode: Boolean,
    sttLanguage: String,
    sttDiagnostics: SttOfflineDiagnostics,
    ttsDiagnostics: TtsVoiceDiagnostics,
    onToggleVoiceConversation: (Boolean) -> Unit,
    onSelectSttLanguage: (String) -> Unit,
    onOpenSystemTtsSettings: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalSakshamPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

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
            Text(
                text = "offline voice",
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "back",
                style = SakshamTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(vertical = 4.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleVoiceConversation(!voiceConversationMode) }
                .padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "continuous conversation",
                style = SakshamTextStyles.rowTitle,
                color = palette.foreground
            )
            Text(
                text = if (voiceConversationMode) "on" else "off",
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "speech recognition language",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            SakshamConstants.SUPPORTED_STT_LANGUAGES.forEach { lang ->
                val selected = lang.equals(sttLanguage, ignoreCase = true)
                Text(
                    text = lang.lowercase(),
                    style = SakshamTextStyles.actionMono,
                    color = if (selected) palette.foreground else palette.secondary,
                    modifier = Modifier
                        .clickable { onSelectSttLanguage(lang) }
                        .padding(vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )
        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "offline pack availability",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(12.dp))

        DiagnosticLine("stt engine", sttDiagnostics.activeBackendLabel)
        DiagnosticLine("android on-device stt", if (sttDiagnostics.onDeviceRecognizerSupported) "supported" else "unavailable (uses vosk)")
        DiagnosticLine("vosk offline fallback", if (sttDiagnostics.voskEnglishFallbackReady) "ready (en)" else "missing")
        DiagnosticLine("offline tts english", if (ttsDiagnostics.offlineEnglishAvailable) "installed" else "not installed")
        DiagnosticLine("offline tts hindi", if (ttsDiagnostics.offlineHindiAvailable) "installed" else "not installed")
        DiagnosticLine("tts voice", ttsDiagnostics.activeVoiceName.lowercase())

        Spacer(modifier = Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Text(
                text = "system tts packs",
                style = SakshamTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier
                    .clickable(onClick = onOpenSystemTtsSettings)
                    .padding(vertical = 8.dp)
            )
            Text(
                text = "recheck",
                style = SakshamTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier
                    .clickable(onClick = onRefresh)
                    .padding(vertical = 8.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
    val palette = LocalSakshamPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = SakshamTextStyles.caption,
            color = palette.secondary
        )
        Text(
            text = value,
            style = SakshamTextStyles.statusMono,
            color = palette.foreground
        )
    }
}
