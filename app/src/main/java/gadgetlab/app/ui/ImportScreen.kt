package gadgetlab.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import gadgetlab.app.Lab
import gadgetlab.app.core.Imported
import gadgetlab.app.core.Merge

/** Shows what an import would change. Nothing happens before the button at the bottom. */
@Composable
fun ImportScreen(lab: Lab) {
    val file = lab.imported ?: return
    var mode by remember(file) { mutableStateOf(Merge.Mode.MERGE) }
    val entries = lab.entries
    val plan = remember(file, mode, entries) { Merge.plan(entries, file, mode) }
    var skipped by remember(file, mode, entries) { mutableStateOf(emptySet<Int>()) }
    val rows = plan.withIndex().toList()
    val active = rows.count { it.value.canBeSkipped && it.index !in skipped }

    Page(title = "Import preview", onBack = lab::endImport) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                item {
                    Text(file.source.label, style = MaterialTheme.typography.titleMedium)
                    Quiet("${file.entries.size} programs in the file. Nothing is changed yet.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = mode == Merge.Mode.MERGE, onClick = { mode = Merge.Mode.MERGE }, label = { Text("Merge") })
                        FilterChip(selected = mode == Merge.Mode.REPLACE, onClick = { mode = Merge.Mode.REPLACE }, label = { Text("Replace") })
                    }
                    Quiet(
                        when {
                            mode == Merge.Mode.REPLACE -> "The list becomes the one in the file. Programs that are not in it are removed from the list."
                            file.source == Imported.Source.OBTAINIUM -> "New programs are added. Programs you already have only get their empty fields filled."
                            else -> "New programs are added, changed ones take the file's values, the others stay."
                        },
                    )
                }
                Merge.What.entries.forEach { what ->
                    val part = rows.filter { it.value.what == what }
                    if (part.isNotEmpty()) {
                        item { Heading("${what.label} (${part.size})") }
                        items(part) { (index, change) ->
                            ChangeRow(change, index !in skipped) { on -> skipped = if (on) skipped - index else skipped + index }
                        }
                    }
                }
                if (file.leftOut.isNotEmpty()) {
                    item { Heading("Cannot be taken over (${file.leftOut.size})") }
                    items(file.leftOut) { Quiet(it, Modifier.padding(vertical = 3.dp)) }
                }
                if (file.notes.isNotEmpty()) {
                    item { Heading("Settings that get lost (${file.notes.size})") }
                    items(file.notes) { Quiet(it, Modifier.padding(vertical = 3.dp)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = active > 0, onClick = { lab.applyImport(plan, skipped) }) {
                    Text(if (active == 0) "Nothing to change" else "Apply $active ${if (active == 1) "change" else "changes"}")
                }
                TextButton(onClick = lab::endImport) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun ChangeRow(change: Merge.Change, on: Boolean, set: (Boolean) -> Unit) {
    if (!change.canBeSkipped) {
        Text(change.name, Modifier.padding(vertical = 4.dp))
        return
    }
    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.Top) {
        Checkbox(checked = on, onCheckedChange = set)
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(change.name)
            if (change.what == Merge.What.NEW) {
                val e = change.new
                if (e != null) Quiet(listOf(e.platformOrDefault, e.build, e.repo).filter { it.isNotBlank() }.joinToString(", "))
            }
            change.differences.forEach { Quiet(it) }
        }
    }
}
