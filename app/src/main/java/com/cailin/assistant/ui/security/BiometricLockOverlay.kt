package com.cailin.assistant.ui.security

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette

/**
 * Full-screen privacy shield displayed while Biometric App Lock is locked.
 */
@Composable
fun BiometricLockOverlay(
    errorText: String,
    onUnlockClick: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "cailin locked",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "verify fingerprint, face, or device pin to continue",
                style = CailinTextStyles.body,
                color = palette.foreground,
                textAlign = TextAlign.Center
            )
            if (errorText.isNotBlank()) {
                Text(
                    text = errorText.lowercase(),
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(hairline)
                    .background(palette.divider)
            )
            Text(
                text = "unlock",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onUnlockClick
                    )
                    .padding(horizontal = 24.dp, vertical = 12.dp)
            )
        }
    }
}
