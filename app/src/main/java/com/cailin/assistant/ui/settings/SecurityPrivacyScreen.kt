package com.cailin.assistant.ui.settings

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
import androidx.compose.foundation.verticalScroll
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
import com.cailin.assistant.data.DeletionScope
import com.cailin.assistant.data.SecuritySettings
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette

/**
 * Section 11: Security & Privacy screen covering Encryption status, Biometric App Lock,
 * API Key lock, Private Mode, Sensitive Action Confirmations, Permissions, Memories,
 * Data Export, and Data Deletion.
 */
@Composable
fun SecurityPrivacyScreen(
    encryptionReady: Boolean,
    biometricAvailable: Boolean,
    security: SecuritySettings,
    memoryCount: Int,
    maskedApiKey: String,
    exportStatus: String,
    onToggleBiometricLock: (Boolean) -> Unit,
    onSelectLockTimeout: (Int) -> Unit,
    onToggleApiKeyBiometric: (Boolean) -> Unit,
    onOpenApiKey: () -> Unit,
    onTogglePrivateMode: (Boolean) -> Unit,
    onToggleConfirmCalls: (Boolean) -> Unit,
    onToggleConfirmMessages: (Boolean) -> Unit,
    onToggleConfirmRiskyTaps: (Boolean) -> Unit,
    onToggleConfirmSystem: (Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenMemories: () -> Unit,
    onExportPlainJson: () -> Unit,
    onExportEncrypted: (String) -> Unit,
    onRestorePlainJson: () -> Unit = {},
    onRestoreEncrypted: (String) -> Unit = {},
    onDeleteData: (DeletionScope) -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    var exportPassphrase by remember { mutableStateOf("") }
    var pendingDeleteScope by remember { mutableStateOf<DeletionScope?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("security & privacy", style = CailinTextStyles.statusMono, color = palette.secondary)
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

        // Local Data Encryption & API Key
        SectionLabel("encryption & key vault")
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("local data encryption", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (encryptionReady) "aes-256 active" else "unavailable",
                style = CailinTextStyles.statusMono,
                color = if (encryptionReady) palette.accent else palette.secondary
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenApiKey() }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("secure api key storage", style = CailinTextStyles.body, color = palette.foreground)
            Text(maskedApiKey, style = CailinTextStyles.statusMono, color = palette.secondary)
        }
        ToggleLine(
            label = "biometric check for api key",
            value = security.requireBiometricForApiKey,
            onToggle = { onToggleApiKeyBiometric(!security.requireBiometricForApiKey) }
        )
        Hairline(hairline)

        // Biometric App Lock
        SectionLabel("biometric app lock")
        ToggleLine(
            label = if (biometricAvailable) "lock app with biometrics" else "biometrics unavailable on device",
            value = security.biometricLockEnabled,
            onToggle = {
                if (biometricAvailable) onToggleBiometricLock(!security.biometricLockEnabled)
            }
        )
        if (security.biometricLockEnabled) {
            val timeoutLabel = when (security.biometricTimeoutSec) {
                60 -> "1 min"
                300 -> "5 min"
                else -> "immediate"
            }
            ChipSelectorRow(
                options = listOf("immediate", "1 min", "5 min"),
                selected = timeoutLabel,
                onSelect = { opt ->
                    val sec = when (opt) {
                        "1 min" -> 60
                        "5 min" -> 300
                        else -> 0
                    }
                    onSelectLockTimeout(sec)
                }
            )
        }
        Hairline(hairline)

        // Private Mode & Memory & Permissions
        SectionLabel("privacy & permissions")
        ToggleLine(
            label = "private conversation mode",
            value = security.privateMode,
            onToggle = { onTogglePrivateMode(!security.privateMode) }
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenMemories() }
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("memory management", style = CailinTextStyles.body, color = palette.foreground)
            Text("$memoryCount saved", style = CailinTextStyles.statusMono, color = palette.secondary)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenPermissions() }
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("permission management", style = CailinTextStyles.body, color = palette.foreground)
            Text("manage", style = CailinTextStyles.statusMono, color = palette.accent)
        }
        Hairline(hairline)

        // Sensitive Action Confirmation
        SectionLabel("sensitive action confirmation")
        ToggleLine(
            label = "confirm phone calls",
            value = security.confirmCalls,
            onToggle = { onToggleConfirmCalls(!security.confirmCalls) }
        )
        ToggleLine(
            label = "confirm sms messages",
            value = security.confirmMessages,
            onToggle = { onToggleConfirmMessages(!security.confirmMessages) }
        )
        ToggleLine(
            label = "confirm send / pay / delete taps",
            value = security.confirmRiskyTaps,
            onToggle = { onToggleConfirmRiskyTaps(!security.confirmRiskyTaps) }
        )
        ToggleLine(
            label = "confirm system changes (lock/ringer)",
            value = security.confirmSystemActions,
            onToggle = { onToggleConfirmSystem(!security.confirmSystemActions) }
        )
        Hairline(hairline)

        // Data Export & Restore
        SectionLabel("data export & restore (api key excluded)")
        MinimalInputField(
            value = exportPassphrase,
            onValueChange = { exportPassphrase = it },
            placeholder = "passphrase (required for encrypted export/restore)"
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "export json",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable { onExportPlainJson() }
            )
            Text(
                text = "export encrypted",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (exportPassphrase.isNotBlank()) {
                        onExportEncrypted(exportPassphrase)
                    }
                }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "restore json",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier.clickable { onRestorePlainJson() }
            )
            Text(
                text = "restore encrypted",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (exportPassphrase.isNotBlank()) {
                        onRestoreEncrypted(exportPassphrase)
                    }
                }
            )
        }
        if (exportStatus.isNotBlank()) {
            Text(
                text = exportStatus.lowercase(),
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Hairline(hairline)

        // Data Deletion
        SectionLabel("data deletion")
        DeletionScope.entries.forEach { scope ->
            val confirming = pendingDeleteScope == scope
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (confirming) {
                            onDeleteData(scope)
                            pendingDeleteScope = null
                        } else {
                            pendingDeleteScope = scope
                        }
                    }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (confirming) "tap again to confirm: ${scope.label}" else "delete ${scope.label}",
                    style = CailinTextStyles.body,
                    color = if (confirming) palette.accent else palette.foreground
                )
                Text(
                    text = if (confirming) "confirm" else "wipe",
                    style = CailinTextStyles.statusMono,
                    color = if (confirming) palette.accent else palette.secondary
                )
            }
        }
        Spacer(modifier = Modifier.height(40.dp))
    }
}
