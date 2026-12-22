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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.saksham.cailin.data.SakshamConstants
import com.saksham.cailin.llm.LocalModelLoadState
import com.saksham.cailin.llm.ModelInstallState
import com.saksham.cailin.ui.theme.LocalSakshamPalette
import com.saksham.cailin.ui.theme.SakshamTextStyles

@Composable
fun ModelManagerScreen(
    installState: ModelInstallState,
    loadState: LocalModelLoadState,
    runtimeInfo: String,
    modelError: String?,
    contextSize: Int,
    threadCount: Int,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onImportModel: () -> Unit,
    onLoadModel: () -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: () -> Unit,
    onSelectContextSize: (Int) -> Unit,
    onSelectThreadCount: (Int) -> Unit,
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
                text = "local model",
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
            text = SakshamConstants.LOCAL_MODEL_NAME,
            style = SakshamTextStyles.rowTitle,
            color = palette.foreground
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "offline llama.cpp arm64 engine · stored in app-private storage (~469 mb). never downloaded without your tap.",
            style = SakshamTextStyles.caption,
            color = palette.secondary
        )

        Spacer(modifier = Modifier.height(20.dp))

        when (installState) {
            is ModelInstallState.NotInstalled -> {
                Text(
                    text = "status: not installed",
                    style = SakshamTextStyles.statusMono,
                    color = palette.secondary
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text(
                        text = "download (~469 mb)",
                        style = SakshamTextStyles.actionMono,
                        color = palette.foreground,
                        modifier = Modifier
                            .clickable(onClick = onStartDownload)
                            .padding(vertical = 8.dp)
                    )
                    Text(
                        text = "import .gguf",
                        style = SakshamTextStyles.actionMono,
                        color = palette.secondary,
                        modifier = Modifier
                            .clickable(onClick = onImportModel)
                            .padding(vertical = 8.dp)
                    )
                }
            }

            is ModelInstallState.Downloading -> {
                val mbDone = installState.bytesRead / (1024L * 1024L)
                val mbTotal = (installState.totalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                val pct = (installState.progress * 100).toInt()
                val speedMb = installState.speedBytesPerSec / (1024f * 1024f)
                Text(
                    text = "downloading $pct% ($mbDone / $mbTotal mb · ${"%.1f".format(speedMb)} mb/s)",
                    style = SakshamTextStyles.statusMono,
                    color = palette.foreground
                )
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { installState.progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.foreground,
                    trackColor = palette.divider
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "cancel",
                    style = SakshamTextStyles.actionMono,
                    color = palette.secondary,
                    modifier = Modifier
                        .clickable(onClick = onCancelDownload)
                        .padding(vertical = 8.dp)
                )
            }

            is ModelInstallState.Verifying -> {
                Text(
                    text = "verifying gguf integrity...",
                    style = SakshamTextStyles.statusMono,
                    color = palette.foreground
                )
            }

            is ModelInstallState.Installed -> {
                val sizeMb = installState.sizeBytes / (1024L * 1024L)
                val loadLabel = when (loadState) {
                    LocalModelLoadState.LOADED -> "loaded in ram"
                    LocalModelLoadState.LOADING -> "loading..."
                    LocalModelLoadState.ERROR -> "load error"
                    LocalModelLoadState.NOT_LOADED -> "not loaded"
                }
                Text(
                    text = "installed (${sizeMb} mb) · $loadLabel",
                    style = SakshamTextStyles.statusMono,
                    color = palette.foreground
                )
                if (runtimeInfo.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = runtimeInfo.lowercase(),
                        style = SakshamTextStyles.statusMono,
                        color = palette.secondary
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (loadState == LocalModelLoadState.LOADED) {
                        Text(
                            text = "unload",
                            style = SakshamTextStyles.actionMono,
                            color = palette.foreground,
                            modifier = Modifier
                                .clickable(onClick = onUnloadModel)
                                .padding(vertical = 8.dp)
                        )
                    } else if (loadState != LocalModelLoadState.LOADING) {
                        Text(
                            text = "load model",
                            style = SakshamTextStyles.actionMono,
                            color = palette.foreground,
                            modifier = Modifier
                                .clickable(onClick = onLoadModel)
                                .padding(vertical = 8.dp)
                        )
                    }
                    Text(
                        text = "replace .gguf",
                        style = SakshamTextStyles.actionMono,
                        color = palette.secondary,
                        modifier = Modifier
                            .clickable(onClick = onImportModel)
                            .padding(vertical = 8.dp)
                    )
                    Text(
                        text = "delete",
                        style = SakshamTextStyles.actionMono,
                        color = palette.secondary,
                        modifier = Modifier
                            .clickable(onClick = onDeleteModel)
                            .padding(vertical = 8.dp)
                    )
                }
            }

            is ModelInstallState.Error -> {
                Text(
                    text = "error: ${installState.message.lowercase()}",
                    style = SakshamTextStyles.statusMono,
                    color = palette.foreground
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text(
                        text = "retry download",
                        style = SakshamTextStyles.actionMono,
                        color = palette.foreground,
                        modifier = Modifier.clickable(onClick = onStartDownload)
                    )
                    Text(
                        text = "import .gguf",
                        style = SakshamTextStyles.actionMono,
                        color = palette.secondary,
                        modifier = Modifier.clickable(onClick = onImportModel)
                    )
                }
            }
        }

        if (!modelError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = modelError.lowercase(),
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )
        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "context window (ram vs memory)",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            SakshamConstants.SUPPORTED_CONTEXT_SIZES.forEach { size ->
                val selected = size == contextSize
                Text(
                    text = size.toString(),
                    style = SakshamTextStyles.actionMono,
                    color = if (selected) palette.foreground else palette.secondary,
                    modifier = Modifier
                        .clickable { onSelectContextSize(size) }
                        .padding(vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "cpu threads (poco / snapdragon tuning)",
            style = SakshamTextStyles.statusMono,
            color = palette.secondary
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            SakshamConstants.SUPPORTED_THREAD_COUNTS.forEach { threads ->
                val selected = threads == threadCount
                Text(
                    text = "$threads threads",
                    style = SakshamTextStyles.actionMono,
                    color = if (selected) palette.foreground else palette.secondary,
                    modifier = Modifier
                        .clickable { onSelectThreadCount(threads) }
                        .padding(vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(32.dp))
    }
}
