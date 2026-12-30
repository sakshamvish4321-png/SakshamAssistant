package com.cailin.assistant.ui.settings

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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import kotlinx.coroutines.launch

@Composable
fun ApiKeyView(
    initialKey: String,
    activeLiveModel: String = "",
    onOpenModels: () -> Unit = {},
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    onTest: suspend (String) -> Pair<Boolean, String>
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var keyText by remember { mutableStateOf(initialKey) }
    var testStatus by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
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
                text = "api key",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "cancel",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onCancel
                    )
                    .padding(vertical = 4.dp)
            )
        }

        BasicTextField(
            value = keyText,
            onValueChange = {
                keyText = it.trim()
                testStatus = ""
            },
            singleLine = true,
            cursorBrush = SolidColor(palette.foreground),
            textStyle = CailinTextStyles.body.copy(color = palette.foreground),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (keyText.isEmpty()) {
                        Text(
                            text = "paste gemini api key",
                            style = CailinTextStyles.body,
                            color = palette.secondary
                        )
                    }
                    inner()
                }
            }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "paste",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable {
                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                    if (clip.isNotEmpty()) {
                        keyText = clip
                        testStatus = ""
                    }
                }
            )
            Text(
                text = "clear",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable {
                    keyText = ""
                    testStatus = ""
                    onClear()
                }
            )
            Text(
                text = if (testing) "testing" else "test",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable(enabled = !testing && keyText.isNotEmpty()) {
                    testing = true
                    testStatus = ""
                    val candidate = keyText
                    scope.launch {
                        val (ok, detail) = onTest(candidate)
                        testStatus = if (detail.isNotBlank()) detail else if (ok) "ok" else "failed"
                        testing = false
                    }
                }
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "save",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable { onSave(keyText) }
            )
        }

        if (activeLiveModel.isNotBlank()) {
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "live model: ${activeLiveModel.removePrefix("models/")}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                Text(
                    text = "change ->",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onOpenModels() }
                )
            }
        }

        if (testStatus.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = testStatus,
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
        }
    }
}
