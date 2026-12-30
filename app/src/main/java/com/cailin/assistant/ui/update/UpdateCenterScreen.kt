package com.cailin.assistant.ui.update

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
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill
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
 * Google Pixel + Water Glass OTA Update Center & Settings.
 * Supports public & private GitHub Releases, custom HTTPS servers, SHA-256 & signing
 * certificate verification, cached APK detection, check interval selection, and in-place upgrades.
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
    onSetCheckIntervalHours: (Int) -> Unit = {},
    onSaveGithubRepo: (String) -> Unit = {},
    onSaveGithubToken: (String) -> Unit = {},
    onClearDownloadCache: () -> Unit = {},
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var customUrlInput by remember(updateSettings.customManifestUrl) {
        mutableStateOf(updateSettings.customManifestUrl)
    }
    var githubRepoInput by remember(updateSettings.githubRepo) {
        mutableStateOf(updateSettings.githubRepo)
    }
    var githubTokenInput by remember { mutableStateOf("") }
    var tokenStatusNote by remember { mutableStateOf("") }

    val isChecking = downloadState.status == UpdateTransferStatus.CHECKING

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Update Center", style = CailinTextStyles.pixelTitle, color = palette.foreground)
            Box(
                modifier = Modifier
                    .waterGlassPill()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("Back", style = CailinTextStyles.actionMono, color = palette.accent)
            }
        }

        // Current Installed Version & Signing Identity Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            InfoRow("Installed version", "v${installedInfo.versionName} (code ${installedInfo.versionCode})")
            InfoRow("Package ID", installedInfo.applicationId)
            val certPreview = installedInfo.signingCertSha256.firstOrNull()?.take(16)?.plus("...") ?: "unavailable"
            InfoRow("Signing key SHA-256", certPreview)
            if (migrationOutcome != null) {
                Text(
                    text = "Schema v${migrationOutcome.currentSchemaVersion} · ${migrationOutcome.note}",
                    style = CailinTextStyles.statusMono,
                    color = if (migrationOutcome.migratedSuccessfully) palette.secondary else palette.accent
                )
            }
        }

        // Available Release & Transfer Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(24.dp), highlight = updateAvailable)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        isChecking -> "Checking for updates..."
                        updateAvailable && latestManifest != null ->
                            "Update Ready: v${latestManifest.latestVersionName}"
                        latestManifest != null -> "Latest checked: v${latestManifest.latestVersionName}"
                        else -> "No release checked yet"
                    },
                    style = CailinTextStyles.rowTitle,
                    color = palette.foreground
                )
                if (mandatoryUpdate) {
                    Box(
                        modifier = Modifier
                            .waterGlassPill(highlight = true)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Required", style = CailinTextStyles.statusMono, color = palette.accent)
                    }
                }
            }

            if (latestManifest != null) {
                Text(
                    text = "Size: ${latestManifest.formattedSize()} · Date: ${latestManifest.releaseDate.ifBlank { "n/a" }} · Code: ${latestManifest.latestVersionCode}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                if (latestManifest.sha256.isNotBlank()) {
                    Text(
                        text = "SHA-256: ${latestManifest.sha256.take(20)}...",
                        style = CailinTextStyles.statusMono,
                        color = palette.secondary
                    )
                }
                if (latestManifest.newFeatures.isNotEmpty()) {
                    Text("What's New", style = CailinTextStyles.pixelSection, color = palette.accent)
                    latestManifest.newFeatures.forEach { feat ->
                        Text("• $feat", style = CailinTextStyles.body, color = palette.foreground)
                    }
                }
                if (latestManifest.bugFixes.isNotEmpty()) {
                    Text("Bug Fixes", style = CailinTextStyles.pixelSection, color = palette.secondary)
                    latestManifest.bugFixes.forEach { fix ->
                        Text("• $fix", style = CailinTextStyles.body, color = palette.foreground)
                    }
                }
                if (latestManifest.newFeatures.isEmpty() &&
                    latestManifest.bugFixes.isEmpty() &&
                    latestManifest.releaseNotes.isNotBlank()
                ) {
                    Text("Release Notes", style = CailinTextStyles.pixelSection, color = palette.secondary)
                    Text(
                        text = latestManifest.releaseNotes.take(450),
                        style = CailinTextStyles.body,
                        color = palette.foreground
                    )
                }
            }

            if (downloadState.status != UpdateTransferStatus.IDLE) {
                Text(
                    text = "${downloadState.status.label.replaceFirstChar { it.uppercase() }}: ${downloadState.message.ifBlank { downloadState.error }}",
                    style = CailinTextStyles.statusMono,
                    color = if (downloadState.status == UpdateTransferStatus.FAILED) palette.sakuraPink else palette.accent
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
                Text(lastCheckError, style = CailinTextStyles.statusMono, color = palette.sakuraPink)
            }
            if (installStatus.message.isNotBlank()) {
                Text(installStatus.message, style = CailinTextStyles.statusMono, color = palette.accent)
            }
            if (!canRequestPackageInstalls && updateAvailable) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .waterGlassPill(highlight = true)
                        .clickable { onOpenUnknownAppsSettings() }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Allow 'Install unknown apps' for in-place upgrade ->",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent
                    )
                }
            }

            // Action Buttons (Pixel Water-Glass Pills)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .waterGlassPill()
                        .clickable(enabled = !isChecking) { onCheckAgain() }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = if (isChecking) "Checking..." else "Check Now",
                        style = CailinTextStyles.actionMono,
                        color = palette.foreground
                    )
                }

                if (updateAvailable && latestManifest != null) {
                    when (downloadState.status) {
                        UpdateTransferStatus.READY_TO_INSTALL -> {
                            Box(
                                modifier = Modifier
                                    .waterGlassPill(highlight = true)
                                    .clickable { onInstallUpdate() }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Text("Install Update", style = CailinTextStyles.actionMono, color = palette.accent)
                            }
                        }
                        UpdateTransferStatus.DOWNLOADING -> {
                            Box(
                                modifier = Modifier
                                    .waterGlassPill(highlight = true)
                                    .clickable { onPauseDownload() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text("Pause", style = CailinTextStyles.actionMono, color = palette.accent)
                            }
                            Box(
                                modifier = Modifier
                                    .waterGlassPill()
                                    .clickable { onCancelDownload() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text("Cancel", style = CailinTextStyles.actionMono, color = palette.secondary)
                            }
                        }
                        UpdateTransferStatus.PAUSED -> {
                            Box(
                                modifier = Modifier
                                    .waterGlassPill(highlight = true)
                                    .clickable { onStartOrResumeDownload() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text("Resume", style = CailinTextStyles.actionMono, color = palette.accent)
                            }
                            Box(
                                modifier = Modifier
                                    .waterGlassPill()
                                    .clickable { onCancelDownload() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text("Cancel", style = CailinTextStyles.actionMono, color = palette.secondary)
                            }
                        }
                        else -> {
                            Box(
                                modifier = Modifier
                                    .waterGlassPill(highlight = true)
                                    .clickable { onStartOrResumeDownload() }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Text("Download & Verify", style = CailinTextStyles.actionMono, color = palette.accent)
                            }
                        }
                    }

                    if (!mandatoryUpdate) {
                        Box(
                            modifier = Modifier
                                .waterGlassPill()
                                .clickable { onRemindLater() }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text("Later", style = CailinTextStyles.statusMono, color = palette.secondary)
                        }
                    }
                }
            }
        }

        // Update Settings Card
        SectionLabel("Update Settings")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToggleLine("Automatic update check", updateSettings.autoCheckEnabled) {
                onToggleAutoCheck(!updateSettings.autoCheckEnabled)
            }
            ToggleLine("Wi-Fi only download", updateSettings.wifiOnlyDownload) {
                onToggleWifiOnly(!updateSettings.wifiOnlyDownload)
            }
            ToggleLine("Update notifications", updateSettings.notificationsEnabled) {
                onToggleNotifications(!updateSettings.notificationsEnabled)
            }

            Text("Check interval", style = CailinTextStyles.statusMono, color = palette.secondary)
            ChipSelectorRow(
                options = listOf("6h", "12h", "24h", "72h"),
                selected = "${updateSettings.checkIntervalHours}h",
                onSelect = { lbl ->
                    val hrs = lbl.removeSuffix("h").toIntOrNull() ?: 12
                    onSetCheckIntervalHours(hrs)
                }
            )

            Spacer(modifier = Modifier.height(4.dp))
            Text("Update source", style = CailinTextStyles.statusMono, color = palette.secondary)
            ChipSelectorRow(
                options = UpdateSourceType.entries.map { it.label },
                selected = updateSettings.sourceType.label,
                onSelect = { lbl ->
                    onSelectSourceType(UpdateSourceType.entries.first { it.label == lbl })
                }
            )

            if (updateSettings.sourceType == UpdateSourceType.GITHUB_RELEASES) {
                Spacer(modifier = Modifier.height(4.dp))
                Text("GitHub repository", style = CailinTextStyles.statusMono, color = palette.secondary)
                MinimalInputField(
                    value = githubRepoInput,
                    onValueChange = { githubRepoInput = it },
                    placeholder = "owner/repo (e.g. sakshamvish4321-png/SakshamAssistant)"
                )
                Text(
                    text = if (updateSettings.hasGithubToken) {
                        "GitHub token (saved · paste to replace)"
                    } else {
                        "Optional GitHub token (for private repos)"
                    },
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                MinimalInputField(
                    value = githubTokenInput,
                    onValueChange = { githubTokenInput = it; tokenStatusNote = "" },
                    placeholder = "ghp_... / github_pat_... (leave blank if public)"
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tokenStatusNote,
                        style = CailinTextStyles.statusMono,
                        color = palette.accent
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .waterGlassPill()
                                .clickable {
                                    onSaveGithubRepo(githubRepoInput)
                                    if (githubTokenInput.isNotBlank()) {
                                        onSaveGithubToken(githubTokenInput)
                                        githubTokenInput = ""
                                    }
                                    tokenStatusNote = "Saved"
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Save GitHub Config", style = CailinTextStyles.actionMono, color = palette.accent)
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(4.dp))
                MinimalInputField(
                    value = customUrlInput,
                    onValueChange = { customUrlInput = it },
                    placeholder = "https://your-server.example/cailin-manifest.json"
                )
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                    Box(
                        modifier = Modifier
                            .waterGlassPill()
                            .clickable { onSaveCustomUrl(customUrlInput) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("Save HTTPS URL", style = CailinTextStyles.actionMono, color = palette.accent)
                    }
                }
            }

            Hairline(hairline)
            Text("Download directory: $downloadDirectoryPath", style = CailinTextStyles.statusMono, color = palette.secondary)
            val checkedTime = if (updateSettings.lastCheckedAtMs > 0L) {
                SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(updateSettings.lastCheckedAtMs))
            } else {
                "never"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Last checked: $checkedTime", style = CailinTextStyles.statusMono, color = palette.secondary)
                Text(
                    text = "Clear Cache",
                    style = CailinTextStyles.actionMono,
                    color = palette.secondary,
                    modifier = Modifier.clickable { onClearDownloadCache() }
                )
            }
        }

        // Update History Card
        SectionLabel("Update History (${updateHistory.size})")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (updateHistory.isEmpty()) {
                Text("No update events recorded yet.", style = CailinTextStyles.statusMono, color = palette.secondary)
            } else {
                updateHistory.take(10).forEachIndexed { idx, entry ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "v${entry.versionName} (${entry.versionCode}) · ${entry.status}",
                            style = CailinTextStyles.rowTitle,
                            color = palette.foreground
                        )
                        Text(entry.details, style = CailinTextStyles.statusMono, color = palette.secondary)
                    }
                    if (idx < updateHistory.take(10).lastIndex) {
                        Hairline(hairline)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val palette = LocalCailinPalette.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = CailinTextStyles.statusMono, color = palette.secondary)
        Text(value, style = CailinTextStyles.statusMono, color = palette.foreground)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return "%.1f MB".format(mb)
}
