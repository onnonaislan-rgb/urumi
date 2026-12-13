package com.urumi.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.urumi.app.UrumiApp
import com.urumi.core.memory.Memory

@Composable
fun MemoryScreen(app: UrumiApp, onBack: () -> Unit) {
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    var items by remember { mutableStateOf(app.memory.all()) }
    var draft by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Memory?>(null) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    fun reload() { items = app.memory.all() }

    Page("Memory", onBack) {
        Note("Stored only on this phone. Say “remember that …” in a chat, or add items here.")
        SwitchRow("Use memories in answers", settings.useMemory) { on -> app.settings.update { it.copy(useMemory = on) } }
        SwitchRow("Suggest things to remember", settings.suggestMemories) { on -> app.settings.update { it.copy(suggestMemories = on) } }
        SwitchRow("Save suggestions without asking", settings.autoSaveMemories) { on -> app.settings.update { it.copy(autoSaveMemories = on) } }
        OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text("New memory") })
        Button({ app.memory.add(draft, System.currentTimeMillis()); draft = ""; reload() }, enabled = draft.isNotBlank()) {
            Text("Add")
        }
        Section("Saved (${items.size})")
        items.asReversed().forEach { memory ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(memory.text)
                    Row {
                        TextButton({ editing = memory }) { Text("Edit") }
                        TextButton({ app.memory.delete(memory.id); reload() }) { Text("Delete") }
                    }
                }
            }
        }
        if (items.isNotEmpty()) OutlinedButton({ clearing = true }) { Text("Delete all memories") }
    }

    editing?.let { memory ->
        var text by remember(memory.id) { mutableStateOf(memory.text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit memory") },
            text = { OutlinedTextField(text, { text = it }) },
            confirmButton = { TextButton({ app.memory.update(memory.id, text); editing = null; reload() }) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
    if (clearing) {
        Confirm("Delete all memories?", "This cannot be undone.", "Delete", { clearing = false }) { app.memory.clear(); reload() }
    }
}
