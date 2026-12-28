package gadgetlab.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import gadgetlab.app.Lab
import gadgetlab.app.R
import gadgetlab.app.core.Check
import gadgetlab.app.core.Entry
import gadgetlab.app.core.NetRules
import gadgetlab.app.core.Pick
import gadgetlab.app.core.Release
import gadgetlab.app.core.Versions
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun openLink(context: Context, url: String) {
    if (!NetRules.safeLink(url)) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun day(iso: String): String = runCatching {
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(Instant.parse(iso))
}.getOrDefault("")

private fun moment(millis: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(millis))

private fun withDay(text: String, iso: String): String = day(iso).let { if (it.isEmpty()) text else "$text ($it)" }

private fun upstreamHome(e: Entry): String = when {
    e.repo.isBlank() -> ""
    e.isGitLab -> "https://${e.host}/${e.repo}"
    else -> "https://github.com/${e.repo}"
}

@Composable
fun DetailScreen(lab: Lab, id: String) {
    val e = lab.entry(id)
    if (e == null) {
        LaunchedEffect(id) { lab.back() }
        return
    }
    val context = LocalContext.current
    val v = lab.verdict(e)
    val c = lab.checks[id]
    val app = lab.installed[id]
    val newest = c?.ours?.firstOrNull()
    val work = lab.work[id]
    var removing by remember { mutableStateOf(false) }

    Page(
        title = e.name,
        onBack = lab::back,
        actions = {
            IconAction(R.drawable.ic_refresh, "Check this one") { if (!lab.checking) lab.refresh(id) }
        },
    ) { inner ->
        Column(
            Modifier.padding(inner).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgramIcon(lab, e, 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    StateLine(v.state)
                    Text(v.line, style = MaterialTheme.typography.bodyLarge)
                }
            }
            v.notes.forEach { Quiet(it, Modifier.padding(vertical = 2.dp)) }
            if (lab.checking) Quiet("Checking...", Modifier.padding(vertical = 2.dp))
            if (work != null) WorkBar(work.text, work.done, work.total, lab::stop)

            if (newest != null) OurFiles(lab, e, newest, work == null)

            Heading("Versions")
            if (newest != null) Fact("Our newest build", withDay(newest.tag, newest.published))
            Fact("Our build was made from", e.ours)
            Fact("Developer's newest", c?.upstream.orEmpty().let { if (it.isEmpty()) "" else withDay(it, c?.upstreamDate.orEmpty()) })
            if (app != null) Fact("Installed on this phone", "${app.versionName} (${app.versionCode})")
            if (app == null && e.have.isNotBlank()) Fact("The one you have", Versions.shown(e.have))
            Fact("Platform", e.platformOrDefault)
            Fact("Updates inside the program", e.updates)
            Fact("Note", e.note)
            Fact("Last checked", c?.at?.takeIf { it > 0 }?.let(::moment).orEmpty())

            Links(context, e, c, newest)

            if (newest != null && newest.notes.isNotBlank()) Notes("Notes for our build ${Versions.shown(newest.tag)}", newest.notes)
            if (c != null && c.upstreamNotes.isNotBlank()) Notes("Developer's notes for ${c.upstream}", c.upstreamNotes)

            Heading("This entry")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { lab.startEdit(e) }) { Text("Edit") }
                TextButton(onClick = { removing = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove ${e.name} from the list?") },
            text = { Text("Only the entry goes away. Installed apps and the repositories on GitHub stay as they are.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = false
                    lab.back()
                    lab.remove(id)
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun OurFiles(lab: Lab, e: Entry, newest: Release, free: Boolean) {
    val context = LocalContext.current
    var permission by remember { mutableStateOf(false) }
    val pick = Pick.apk(newest.assets, e.apk)
    val apk = pick.asset
    val files = Pick.files(e, newest.assets)
    val app = lab.installed[e.id]

    Heading("Our build ${Versions.shown(newest.tag)}")
    if (e.isAndroid) {
        if (apk != null) {
            val same = app != null && apk.sha256.isNotBlank() && apk.sha256 == app.sha256
            if (same) {
                Quiet("Exactly this build is installed.")
            } else {
                Button(
                    enabled = free,
                    onClick = {
                        permission = !lab.canInstall()
                        if (!permission) lab.install(e, apk, newest.assets)
                    },
                ) { Text("${if (app == null) "Install" else "Update"} (${fileSize(apk.size)})") }
                Quiet("The app checks SHA-256, package name and signature first. Then Android asks you.")
            }
        } else if (files.isEmpty() || newest.assets.any { it.name.endsWith(".apk", true) }) {
            Quiet(pick.problem)
        }
    }
    val others = files.filterNot { it.name.endsWith(".apk", true) }
    if (others.isNotEmpty()) {
        Quiet("Files for the PC. A download goes to Downloads/FutureGadgetLab on this phone.")
        others.take(12).forEach { a ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = MaterialTheme.typography.bodyMedium)
                    Quiet(fileSize(a.size))
                }
                TextButton(enabled = free, onClick = { lab.download(e, a, newest.assets) }) { Text("Download") }
            }
        }
        if (others.size > 12) Quiet("${others.size - 12} more on the release page.")
        if (app == null && e.have != newest.tag) {
            OutlinedButton(onClick = { lab.iHaveThis(e.id) }) { Text("I have this one now") }
        }
    }

    if (permission) {
        AlertDialog(
            onDismissRequest = { permission = false },
            title = { Text("Allow installing") },
            text = {
                Text(
                    "Android has to know that this app may install others. Switch it on in the next screen, come back and tap the button again. " +
                        "If Samsung's Auto Blocker is on, it stops this too (Settings, Security and privacy).",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    permission = false
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                        )
                    }
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { permission = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Links(context: Context, e: Entry, c: Check?, newest: Release?) {
    Heading("On the web")
    if (e.build.isNotBlank()) {
        val url = newest?.page.orEmpty().ifBlank { "https://github.com/${e.build}/releases" }
        TextButton(onClick = { openLink(context, url) }) { Text("Our release: ${e.build}") }
    }
    if (e.repo.isNotBlank()) {
        val url = c?.upstreamPage.orEmpty().ifBlank { upstreamHome(e) }
        TextButton(onClick = { openLink(context, url) }) { Text("Developer: ${e.repo}") }
    }
}

@Composable
private fun Notes(title: String, text: String) {
    var open by remember(title) { mutableStateOf(false) }
    val long = text.length > 600
    Heading(title)
    SelectionContainer {
        Text(if (long && !open) text.take(600) + "..." else text, style = MaterialTheme.typography.bodyMedium)
    }
    if (long) TextButton(onClick = { open = !open }) { Text(if (open) "Show less" else "Show all") }
}
