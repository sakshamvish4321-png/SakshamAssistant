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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.saksham.cailin.ui.theme.SakshamTextStyles
import com.saksham.cailin.ui.theme.LocalSakshamPalette

@Composable
fun AccessibilityExplainerView(
    onOpenAppInfo: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalSakshamPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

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
                text = "phone control",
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

        Text(
            text = "cailin needs accessibility access to read on-screen labels and tap, type, or scroll only when you ask for a phone task.",
            style = SakshamTextStyles.body,
            color = palette.foreground
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "android 13+ sideloaded apk steps",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "1. tap app info\n2. tap the three dots top-right\n3. tap allow restricted settings\n4. return here and tap open accessibility\n5. turn on cailin",
            style = SakshamTextStyles.body,
            color = palette.foreground
        )

        Spacer(modifier = Modifier.height(32.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenAppInfo)
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "app info",
                style = SakshamTextStyles.rowTitle,
                color = palette.foreground
            )
            Text(
                text = "open",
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenAccessibility)
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "open accessibility",
                style = SakshamTextStyles.rowTitle,
                color = palette.foreground
            )
            Text(
                text = "open",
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
    }
}
