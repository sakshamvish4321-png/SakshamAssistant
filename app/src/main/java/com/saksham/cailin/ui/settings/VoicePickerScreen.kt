package com.saksham.cailin.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.saksham.cailin.ui.theme.SakshamTextStyles
import com.saksham.cailin.ui.theme.LocalSakshamPalette

@Composable
fun VoicePickerScreen(
    selectedVoice: String,
    onSelect: (String) -> Unit,
    onPreview: (String) -> Unit,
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
                .padding(top = 20.dp, bottom = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "voice",
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "done",
                style = SakshamTextStyles.actionMono,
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

        SakshamConstants.ALL_VOICES.forEach { voice ->
            val isSelected = voice.equals(selectedVoice, ignoreCase = true)
            val isFemale = voice in SakshamConstants.FEMALE_VOICES
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(voice) }
                        )
                        .padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = voice.lowercase(),
                            style = SakshamTextStyles.rowTitle,
                            color = if (isSelected) palette.foreground else palette.secondary
                        )
                        if (isFemale) {
                            Text(
                                text = "female",
                                style = SakshamTextStyles.statusMono,
                                color = palette.secondary
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isSelected) {
                            Text(
                                text = "selected",
                                style = SakshamTextStyles.statusMono,
                                color = palette.foreground
                            )
                        }
                        Text(
                            text = "play",
                            style = SakshamTextStyles.actionMono,
                            color = palette.foreground,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onPreview(voice) }
                                )
                                .padding(vertical = 4.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(hairline)
                        .background(palette.divider)
                )
            }
        }
    }
}
