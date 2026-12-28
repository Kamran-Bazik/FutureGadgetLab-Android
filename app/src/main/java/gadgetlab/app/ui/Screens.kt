@file:OptIn(ExperimentalMaterial3Api::class)

package gadgetlab.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import gadgetlab.app.Lab
import gadgetlab.app.R
import gadgetlab.app.Screen
import gadgetlab.app.core.Decide
import gadgetlab.app.core.Entry
import gadgetlab.app.core.LabState

/** File types an export may have; some apps save JSON as plain text or as "unknown". */
val IMPORT_TYPES = arrayOf("application/json", "text/*", "application/octet-stream")

@Composable
fun LabScreens(lab: Lab, showAndroidQuestion: () -> Unit) {
    BackHandler(enabled = lab.screens.size > 1) {
        if (lab.screens.lastOrNull() == Screen.Import) lab.endImport() else lab.back()
    }

    // Large downloads would stop if the phone went to sleep.
    val view = LocalView.current
    val busy = lab.work.isNotEmpty()
    SideEffect { view.keepScreenOn = busy }

    when (val s = lab.screens.last()) {
        Screen.Main -> MainScreen(lab)
        is Screen.Detail -> DetailScreen(lab, s.id)
        Screen.Edit -> EditScreen(lab)
        Screen.Import -> ImportScreen(lab)
        Screen.SettingsPage -> SettingsScreen(lab)
    }

    val ask = lab.androidQuestion
    LaunchedEffect(ask) { if (ask != null) showAndroidQuestion() }

    lab.question?.let { q ->
        AlertDialog(
            onDismissRequest = { lab.answer(false) },
            title = { Text(q.name) },
            text = { Text(q.apk.question) },
            confirmButton = { TextButton(onClick = { lab.answer(true) }) { Text("Install anyway") } },
            dismissButton = { TextButton(onClick = { lab.answer(false) }) { Text("Cancel") } },
        )
    }

    lab.message?.let { text ->
        AlertDialog(
            onDismissRequest = { lab.message = null },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { lab.message = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun FirstQuestion(lab: Lab, done: () -> Unit) {
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        lab.setDaily(true)
        if (!allowed) lab.message = "The daily check is on, but without permission for notifications you only see the result in the app."
        done()
    }
    AlertDialog(
        onDismissRequest = { },
        title = { Text("Check once a day?") },
        text = {
            Text(
                "The app can look for new builds once a day and send a notification when there is news. " +
                    "It talks to GitHub only. You can change this in Settings.",
            )
        },
        confirmButton = {
            TextButton(onClick = { permission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }) { Text("Yes, daily") }
        },
        dismissButton = { TextButton(onClick = done) { Text("No, only when I pull down") } },
    )
}

private val platforms = listOf("Android", "Windows", "Linux", "Obsidian")

@Composable
private fun MainScreen(lab: Lab) {
    var platform by rememberSaveable { mutableStateOf("") }
    var state by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(lab.settings.askedFirstQuestions) }
    val context = LocalContext.current

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lab.openImport(uri)
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) lab.exportTo(uri)
    }

    if (!asked) {
        FirstQuestion(lab) {
            lab.settings.askedFirstQuestions = true
            asked = true
        }
    }

    val all = lab.entries.map { it to lab.verdict(it) }
    val shown = all.filter { (e, v) ->
        (platform.isEmpty() || e.platformOrDefault.contains(platform, true)) &&
            (state.isEmpty() || v.state.name == state) &&
            (search.isBlank() || listOf(e.name, e.repo, e.build, e.note, e.pkg).any { it.contains(search.trim(), true) })
    }.sortedWith(compareBy({ it.second.state.ordinal }, { it.first.name.lowercase() }))

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Future Gadget Lab", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    IconAction(if (searching) R.drawable.ic_close else R.drawable.ic_search, if (searching) "Close search" else "Search") {
                        searching = !searching
                        search = ""
                    }
                    IconAction(R.drawable.ic_add, "Add a program") { lab.startEdit(null) }
                    Box {
                        IconAction(R.drawable.ic_more, "More") { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            val close = { menu = false }
                            MenuLine("Check all now", !lab.checking, close) { lab.refresh() }
                            MenuLine("Import a list", true, close) { open.launch(IMPORT_TYPES) }
                            MenuLine("Export to a file", lab.entries.isNotEmpty(), close) { save.launch(lab.exportName()) }
                            MenuLine("Share the export", lab.entries.isNotEmpty(), close) { lab.share { context.startActivity(it) } }
                            MenuLine("Settings", true, close) { lab.go(Screen.SettingsPage) }
                        }
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            if (searching) {
                OutlinedTextField(
                    value = search, onValueChange = { search = it }, singleLine = true,
                    label = { Text("Search") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            if (lab.entries.isEmpty()) {
                Empty({ open.launch(IMPORT_TYPES) }, { lab.startEdit(null) }, { lab.go(Screen.SettingsPage) })
            } else {
                Chips(listOf("" to "All platforms") + platforms.filter { p -> all.any { it.first.platformOrDefault.contains(p, true) } }.map { it to it }, platform) { platform = it }
                Chips(
                    listOf("" to "Any state") + LabState.entries.mapNotNull { s ->
                        val n = all.count { it.second.state == s }
                        if (n == 0 && state != s.name) null else s.name to "${shortLabel(s)} ($n)"
                    },
                    state,
                ) { state = it }
                PullToRefreshBox(isRefreshing = lab.checking, onRefresh = { lab.refresh() }, modifier = Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(shown, key = { it.first.id }) { (e, v) ->
                            ProgramRow(lab, e, v.state, v.line) { lab.go(Screen.Detail(e.id)) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        if (shown.isEmpty()) {
                            item { Quiet("Nothing on the list fits this filter.", Modifier.padding(24.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuLine(text: String, on: Boolean, close: () -> Unit, act: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        enabled = on,
        onClick = {
            close()
            act()
        },
    )
}

private fun shortLabel(s: LabState): String = when (s) {
    LabState.READY -> "New build"
    LabState.NEED_BUILD -> "To build"
    LabState.COULD_NOT_CHECK -> "Could not check"
    LabState.NOT_CHECKED -> "Not checked"
    LabState.UP_TO_DATE -> "Up to date"
}

@Composable
private fun Chips(choices: List<Pair<String, String>>, chosen: String, choose: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        choices.forEach { (key, label) ->
            FilterChip(selected = key == chosen, onClick = { choose(key) }, label = { Text(label) })
        }
    }
}

@Composable
private fun Empty(load: () -> Unit, add: () -> Unit, settings: () -> Unit) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("The list is empty", style = MaterialTheme.typography.headlineSmall)
        Quiet(
            "Import your list: the tracker.json of the Windows program, an earlier export of this app, or an Obtainium export. " +
                "Nothing is changed before you have seen a preview.",
        )
        Button(onClick = load) { Text("Import a list") }
        OutlinedButton(onClick = add) { Text("Add one program by hand") }
        Quiet("Private repositories need a GitHub token. Settings explains how to make one.")
        TextButton(onClick = settings) { Text("Open Settings") }
    }
}

@Composable
private fun ProgramRow(lab: Lab, e: Entry, state: LabState, line: String, onClick: () -> Unit) {
    val c = lab.checks[e.id]
    val work = lab.work[e.id]
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ProgramIcon(lab, e)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    e.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(e.platformOrDefault, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StateLine(state, Modifier.padding(vertical = 2.dp))
            val ours = Decide.ourShown(e, c)
            Quiet("Ours $ours" + if (e.repo.isBlank()) "" else ", developer ${c?.upstream?.ifBlank { null } ?: "?"}")
            if (state == LabState.COULD_NOT_CHECK) Quiet(line)
            if (work != null) WorkBar(work.text, work.done, work.total, lab::stop)
        }
    }
}

@Composable
fun WorkBar(text: String, done: Long, total: Long, stop: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (total > 0) LinearProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Quiet(if (total > 0) "$text: ${fileSize(done)} of ${fileSize(total)}" else text, Modifier.weight(1f))
            if (total > 0) TextButton(onClick = stop) { Text("Stop") }
        }
    }
}

fun fileSize(bytes: Long): String = when {
    bytes >= 1_000_000L -> "${bytes / 1_000_000L} MB"
    bytes >= 1_000L -> "${bytes / 1_000L} KB"
    else -> "$bytes bytes"
}
