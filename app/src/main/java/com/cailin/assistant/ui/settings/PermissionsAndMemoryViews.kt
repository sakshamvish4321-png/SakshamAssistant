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
import com.cailin.assistant.data.MemoryEntry
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette

data class PermissionStatusItem(
    val title: String,
    val purpose: String,
    val granted: Boolean,
    val onManage: () -> Unit
)

/**
 * Permission Management screen showing live status for every Cailin permission.
 */
@Composable
fun PermissionManagerView(
    items: List<PermissionStatusItem>,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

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
            Text("permissions", style = CailinTextStyles.statusMono, color = palette.secondary)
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

        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { item.onManage() }
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(item.title, style = CailinTextStyles.body, color = palette.foreground)
                    Text(item.purpose, style = CailinTextStyles.statusMono, color = palette.secondary)
                }
                Text(
                    text = if (item.granted) "granted" else "allow",
                    style = CailinTextStyles.statusMono,
                    color = if (item.granted) palette.secondary else palette.accent
                )
            }
            Hairline(hairline)
        }
        Spacer(modifier = Modifier.height(32.dp))
    }
}

/**
 * Encrypted Memory Management screen: inspect, add, delete, or wipe local AI memories.
 */
@Composable
fun MemoryManagerView(
    memories: List<MemoryEntry>,
    autoMemoryEnabled: Boolean,
    privateMode: Boolean,
    onToggleAutoMemory: () -> Unit,
    onAddMemory: (String, String) -> Unit,
    onRemoveMemory: (String) -> Unit,
    onClearAllMemories: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var newFact by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("general") }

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
            Text("memory (${memories.size})", style = CailinTextStyles.statusMono, color = palette.secondary)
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

        if (privateMode) {
            Text(
                text = "private conversation mode is on — memories are paused",
                style = CailinTextStyles.statusMono,
                color = palette.accent,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }

        ToggleLine(
            label = "auto-save voice memories",
            value = autoMemoryEnabled,
            onToggle = onToggleAutoMemory
        )
        Hairline(hairline)

        SectionLabel("add encrypted memory")
        MinimalInputField(
            value = newFact,
            onValueChange = { newFact = it },
            placeholder = "e.g. prefer concise answers in hinglish"
        )
        Spacer(modifier = Modifier.height(8.dp))
        ChipSelectorRow(
            options = listOf("general", "preference", "personal", "routine"),
            selected = category,
            onSelect = { category = it }
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "clear all",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable { onClearAllMemories() }
            )
            Text(
                text = "+ save memory",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (newFact.isNotBlank()) {
                        onAddMemory(newFact, category)
                        newFact = ""
                    }
                }
            )
        }
        Hairline(hairline)

        SectionLabel("stored facts (aes-256)")
        if (memories.isEmpty()) {
            Text("no saved memories", style = CailinTextStyles.body, color = palette.secondary)
        } else {
            memories.forEach { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(entry.fact, style = CailinTextStyles.body, color = palette.foreground)
                        Text(entry.category, style = CailinTextStyles.statusMono, color = palette.secondary)
                    }
                    Text(
                        text = "forget",
                        style = CailinTextStyles.actionMono,
                        color = palette.secondary,
                        modifier = Modifier.clickable { onRemoveMemory(entry.id) }
                    )
                }
                Hairline(hairline)
            }
        }
        Spacer(modifier = Modifier.height(32.dp))
    }
}
