package com.gravityassist.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gravityassist.app.memory.ContactAlias
import com.gravityassist.app.memory.JarvisPrompt
import com.gravityassist.app.memory.LogEntry
import com.gravityassist.app.memory.LogRole
import com.gravityassist.app.memory.MemoryFact
import com.gravityassist.app.memory.MemoryStore
import com.gravityassist.app.ui.theme.CoralError
import com.gravityassist.app.ui.theme.ElectricBlue
import com.gravityassist.app.ui.theme.SurfaceCard
import com.gravityassist.app.ui.theme.TextMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class MemoryContents(
    val facts: List<MemoryFact> = emptyList(),
    val aliases: List<ContactAlias> = emptyList(),
    val log: List<LogEntry> = emptyList()
)

/** Shows everything Jarvis remembers, and lets the user correct or erase it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemorySheet(memory: MemoryStore, onDismiss: () -> Unit) {
    val version by memory.version.collectAsState()
    var query by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun change(block: () -> Unit) {
        scope.launch(Dispatchers.IO) { block() }
    }

    val contents by produceState(MemoryContents(), version, query) {
        value = withContext(Dispatchers.IO) {
            MemoryContents(
                facts = memory.facts(),
                aliases = memory.aliases(),
                log = if (query.isBlank()) memory.recentLog(300).asReversed() else memory.searchLog(query, 100)
            )
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { SectionTitle("What Jarvis knows about you") }
            if (contents.facts.isEmpty()) {
                item { Hint("Nothing yet. Tell Jarvis something, like \"remember I'm vegetarian\".") }
            }
            items(contents.facts, key = { "fact-${it.id}" }) { fact ->
                DeletableRow(fact.text) { change { memory.deleteFact(fact.id) } }
            }

            item { SectionTitle("What you call people") }
            if (contents.aliases.isEmpty()) {
                item { Hint("Nothing yet. Jarvis fills this in as you mention people.") }
            }
            items(contents.aliases, key = { "alias-${it.alias}" }) { alias ->
                DeletableRow("\"${alias.alias}\" is ${alias.contactName}") { change { memory.deleteAlias(alias.alias) } }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { SectionTitle("Conversations") }
                    TextButton(onClick = { confirmClear = true }) { Text("Clear", color = CoralError) }
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search conversations") },
                    shape = RoundedCornerShape(14.dp)
                )
            }
            if (contents.log.isEmpty()) {
                item { Hint(if (query.isBlank()) "No conversations yet." else "Nothing found.") }
            }
            items(contents.log, key = { "log-${it.id}" }) { entry -> LogRow(entry) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all conversations?") },
            text = { Text("This can't be undone. What Jarvis knows about you and the people you mention is kept.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; change { memory.clearLog() } }) { Text("Clear", color = CoralError) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 12.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
}

@Composable
private fun DeletableRow(text: String, onDelete: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text = text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Forget: $text", tint = TextMuted)
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val who = when (entry.role) {
        LogRole.USER -> "You"
        LogRole.JARVIS -> "Jarvis"
        LogRole.ACTION -> "Action"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$who, ${JarvisPrompt.formatTime(entry.timestampMs)}",
            style = MaterialTheme.typography.labelSmall,
            color = if (entry.role == LogRole.JARVIS) ElectricBlue else TextMuted
        )
        Text(text = entry.text, style = MaterialTheme.typography.bodyMedium)
    }
}
