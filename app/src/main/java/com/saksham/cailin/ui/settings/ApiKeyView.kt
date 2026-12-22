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
import com.saksham.cailin.ui.theme.SakshamTextStyles
import com.saksham.cailin.ui.theme.LocalSakshamPalette
import kotlinx.coroutines.launch

@Composable
fun ApiKeyView(
    initialKey: String,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    onTest: suspend (String) -> Boolean
) {
    val palette = LocalSakshamPalette.current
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
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "cancel",
                style = SakshamTextStyles.actionMono,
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
            textStyle = SakshamTextStyles.body.copy(color = palette.foreground),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            decorationBox = { inner ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (keyText.isEmpty()) {
                        Text(
                            text = "paste gemini api key",
                            style = SakshamTextStyles.body,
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
                style = SakshamTextStyles.actionMono,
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
                style = SakshamTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable {
                    keyText = ""
                    testStatus = ""
                    onClear()
                }
            )
            Text(
                text = if (testing) "testing" else "test",
                style = SakshamTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable(enabled = !testing && keyText.isNotEmpty()) {
                    testing = true
                    testStatus = ""
                    val candidate = keyText
                    scope.launch {
                        val ok = onTest(candidate)
                        testStatus = if (ok) "ok" else "failed"
                        testing = false
                    }
                }
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "save",
                style = SakshamTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable { onSave(keyText) }
            )
        }

        if (testStatus.isNotEmpty()) {
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = testStatus,
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
        }
    }
}
