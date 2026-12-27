package com.cailin.assistant.ui.update

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.data.MigrationOutcome
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.settings.ToggleLine
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.update.InstallSessionStatus
import com.cailin.assistant.update.InstalledVersionInfo
import com.cailin.assistant.update.UpdateDownloadState
import com.cailin.assistant.update.UpdateHistoryEntry
import com.cailin.assistant.update.UpdateManifest
import com.cailin.assistant.update.UpdateSettings
import com.cailin.assistant.update.UpdateSourceType
import com.cailin.assistant.update.UpdateTransferStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Premium Cailin OTA Update Center & Update Settings.
 * Supports seamless verified in-place upgrades without uninstalling Cailin.
 */
@Composable
fun UpdateCenterScreen(
    installedInfo: InstalledVersionInfo,
    updateSettings: UpdateSettings,
    latestManifest: UpdateManifest?,
    updateAvailable: Boolean,
    mandatoryUpdate: Boolean,
    downloadState: UpdateDownloadState,
    installStatus: InstallSessionStatus,
    lastCheckError: String,
    downloadDirectoryPath: String,
    canRequestPackageInstalls: Boolean,
    updateHistory: List<UpdateHistoryEntry>,
    migrationOutcome: MigrationOutcome?,
    onCheckAgain: () -> Unit,
    onStartOrResumeDownload: () -> Unit,
    onPauseDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallUpdate: () -> Unit,
    onRemindLater: () -> Unit,
    onOpenUnknownAppsSettings: () -> Unit,
    onToggleAutoCheck: (Boolean) -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onSelectSourceType: (UpdateSourceType) -> Unit,
    onSaveCustomUrl: (String) -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var customUrlInput by remember(updateSettings.customManifestUrl) {
        mutableStateOf(updateSettings.customManifestUrl)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp, bottom = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("update center", style = CailinTextStyles.statusMono, color = palette.secondary)
            Text(
                text = "back",
                style = CailinTextStyles.actionMono,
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

        // Current Installed Version & Signing Identity Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(hairline, palette.divider, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("current version", style = CailinTextStyles.statusMono, color = palette.secondary)
                Text(
                    text = "v${installedInfo.versionName} (code ${installedInfo.versionCode})",
                    style = CailinTextStyles.statusMono,
                    color = palette.foreground
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("package id", style = CailinTextStyles.statusMono, color = palette.secondary)
                Text(installedInfo.applicationId, style = CailinTextStyles.statusMono, color = palette.foreground)
            }
            val certPreview = installedInfo.signingCertSha256.firstOrNull()?.take(16)?.plus("...") ?: "unavailable"
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("signing key sha-256", style = CailinTextStyles.statusMono, color = palette.secondary)
                Text(certPreview, style = CailinTextStyles.statusMono, color = palette.secondary)
            }
            if (migrationOutcome != null) {
                Text(
                    text = "schema v${migrationOutcome.currentSchemaVersion}: ${migrationOutcome.note}",
                    style = CailinTextStyles.statusMono,
                    color = if (migrationOutcome.migratedSuccessfully) palette.secondary else palette.accent
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Available Release Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    hairline,
                    if (updateAvailable) palette.accent else palette.divider,
                    RoundedCornerShape(12.dp)
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = when {
                        updateAvailable && latestManifest != null ->
                            "latest: v${latestManifest.latestVersionName} (code ${latestManifest.latestVersionCode})"
                        latestManifest != null -> "latest checked: v${latestManifest.latestVersionName}"
                        else -> "no release checked yet"
                    },
                    style = CailinTextStyles.body,
                    color = palette.foreground
                )
                if (mandatoryUpdate) {
                    Text("mandatory", style = CailinTextStyles.statusMono, color = palette.accent)
                }
            }

            if (latestManifest != null) {
                Text(
                    text = "size: ${latestManifest.formattedSize()} · date: ${latestManifest.releaseDate.ifBlank { "n/a" }}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                if (latestManifest.newFeatures.isNotEmpty()) {
                    Text("new features", style = CailinTextStyles.statusMono, color = palette.accent)
                    latestManifest.newFeatures.forEach { feat ->
                        Text("• $feat", style = CailinTextStyles.body, color = palette.foreground)
                    }
                }
                if (latestManifest.bugFixes.isNotEmpty()) {
                    Text("bug fixes", style = CailinTextStyles.statusMono, color = palette.secondary)
                    latestManifest.bugFixes.forEach { fix ->
                        Text("• $fix", style = CailinTextStyles.body, color = palette.foreground)
                    }
                }
                if (latestManifest.newFeatures.isEmpty() &&
                    latestManifest.bugFixes.isEmpty() &&
                    latestManifest.releaseNotes.isNotBlank()
                ) {
                    Text("release notes", style = CailinTextStyles.statusMono, color = palette.secondary)
                    Text(
                        text = latestManifest.releaseNotes.take(400),
                        style = CailinTextStyles.body,
                        color = palette.foreground
                    )
                }
            }

            if (downloadState.status != UpdateTransferStatus.IDLE) {
                Text(
                    text = "${downloadState.status.label}: ${downloadState.message.ifBlank { downloadState.error }}",
                    style = CailinTextStyles.statusMono,
                    color = if (downloadState.status == UpdateTransferStatus.FAILED) palette.accent else palette.foreground
                )
                if (downloadState.status == UpdateTransferStatus.DOWNLOADING ||
                    downloadState.status == UpdateTransferStatus.PAUSED ||
                    downloadState.status == UpdateTransferStatus.VERIFYING
                ) {
                    LinearProgressIndicator(
                        progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = palette.accent,
                        trackColor = palette.divider
                    )
                    Text(
                        text = "${downloadState.progressPercent}% (${formatBytes(downloadState.downloadedBytes)} / ${formatBytes(downloadState.totalBytes)})",
                        style = CailinTextStyles.statusMono,
                        color = palette.secondary
                    )
                }
            }

            if (lastCheckError.isNotBlank()) {
                Text(lastCheckError, style = CailinTextStyles.statusMono, color = palette.accent)
            }
            if (installStatus.message.isNotBlank()) {
                Text(installStatus.message, style = CailinTextStyles.statusMono, color = palette.accent)
            }
            if (!canRequestPackageInstalls && updateAvailable) {
                Text(
                    text = "allow 'install unknown apps' for in-place update ->",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onOpenUnknownAppsSettings() }
                )
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "check again",
                    style = CailinTextStyles.actionMono,
                    color = palette.foreground,
                    modifier = Modifier.clickable { onCheckAgain() }
                )
                if (updateAvailable && latestManifest != null) {
                    when (downloadState.status) {
                        UpdateTransferStatus.READY_TO_INSTALL -> {
                            Text(
                                text = "install update",
                                style = CailinTextStyles.actionMono,
                                color = palette.accent,
                                modifier = Modifier.clickable { onInstallUpdate() }
                            )
                        }
                        UpdateTransferStatus.DOWNLOADING -> {
                            Text(
                                text = "pause",
                                style = CailinTextStyles.actionMono,
                                color = palette.accent,
                                modifier = Modifier.clickable { onPauseDownload() }
                            )
                            Text(
                                text = "cancel",
                                style = CailinTextStyles.actionMono,
                                color = palette.secondary,
                                modifier = Modifier.clickable { onCancelDownload() }
                            )
                        }
                        UpdateTransferStatus.PAUSED -> {
                            Text(
                                text = "resume",
                                style = CailinTextStyles.actionMono,
                                color = palette.accent,
                                modifier = Modifier.clickable { onStartOrResumeDownload() }
                            )
                            Text(
                                text = "cancel",
                                style = CailinTextStyles.actionMono,
                                color = palette.secondary,
                                modifier = Modifier.clickable { onCancelDownload() }
                            )
                        }
                        else -> {
                            Text(
                                text = "download & verify",
                                style = CailinTextStyles.actionMono,
                                color = palette.accent,
                                modifier = Modifier.clickable { onStartOrResumeDownload() }
                            )
                        }
                    }
                    if (!mandatoryUpdate) {
                        Text(
                            text = "remind me later",
                            style = CailinTextStyles.actionMono,
                            color = palette.secondary,
                            modifier = Modifier.clickable { onRemindLater() }
                        )
                    }
                }
            }
        }

        Hairline(hairline)
        SectionLabel("update settings")
        ToggleLine("automatic update check", updateSettings.autoCheckEnabled) {
            onToggleAutoCheck(!updateSettings.autoCheckEnabled)
        }
        ToggleLine("wi-fi only download", updateSettings.wifiOnlyDownload) {
            onToggleWifiOnly(!updateSettings.wifiOnlyDownload)
        }
        ToggleLine("update notifications", updateSettings.notificationsEnabled) {
            onToggleNotifications(!updateSettings.notificationsEnabled)
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text("update source", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = UpdateSourceType.entries.map { it.label },
            selected = updateSettings.sourceType.label,
            onSelect = { lbl ->
                onSelectSourceType(UpdateSourceType.entries.first { it.label == lbl })
            }
        )

        if (updateSettings.sourceType == UpdateSourceType.CUSTOM_HTTPS_MANIFEST) {
            Spacer(modifier = Modifier.height(8.dp))
            MinimalInputField(
                value = customUrlInput,
                onValueChange = { customUrlInput = it },
                placeholder = "https://your-server.example/cailin-manifest.json"
            )
            Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                Text(
                    text = "save https url",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onSaveCustomUrl(customUrlInput) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text("download location", style = CailinTextStyles.statusMono, color = palette.secondary)
        Text(downloadDirectoryPath, style = CailinTextStyles.statusMono, color = palette.foreground)

        val checkedTime = if (updateSettings.lastCheckedAtMs > 0L) {
            SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(updateSettings.lastCheckedAtMs))
        } else {
            "never"
        }
        Text("last checked: $checkedTime", style = CailinTextStyles.statusMono, color = palette.secondary)

        Hairline(hairline)
        SectionLabel("update history (${updateHistory.size})")
        if (updateHistory.isEmpty()) {
            Text("no update events yet", style = CailinTextStyles.statusMono, color = palette.secondary)
        } else {
            updateHistory.take(10).forEach { entry ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        text = "v${entry.versionName} (${entry.versionCode}) · ${entry.status}",
                        style = CailinTextStyles.body,
                        color = palette.foreground
                    )
                    Text(entry.details, style = CailinTextStyles.statusMono, color = palette.secondary)
                }
                Hairline(hairline)
            }
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return "%.1f MB".format(mb)
}
