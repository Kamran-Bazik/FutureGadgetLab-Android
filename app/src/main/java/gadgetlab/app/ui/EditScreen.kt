@file:OptIn(ExperimentalLayoutApi::class)

package gadgetlab.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import gadgetlab.app.Lab
import gadgetlab.app.core.Entry

private val kinds = listOf(
    "github" to "GitHub releases",
    "github-tags" to "GitHub tags",
    "commit" to "GitHub commits",
    "gitlab-tags" to "GitLab tags",
)

@Composable
fun EditScreen(lab: Lab) {
    val d = lab.draft
    var problem by remember { mutableStateOf<String?>(null) }
    fun set(e: Entry) {
        lab.draft = e
        problem = null
    }

    Page(title = if (d.id.isEmpty()) "Add a program" else "Edit ${d.name}", onBack = lab::back) { inner ->
        Column(
            Modifier.padding(inner).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Field("Name", d.name, "") { set(d.copy(name = it)) }
            Field("Our repository", d.build, "owner/name, or paste the GitHub address. May stay empty.") { set(d.copy(build = it)) }
            Field("Developer's repository", d.repo, "owner/name, or paste the GitHub address") { set(d.copy(repo = it)) }

            Heading("Where the developer publishes")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEach { (key, label) ->
                    FilterChip(selected = d.kindOrDefault == key, onClick = { set(d.copy(kind = key)) }, label = { Text(label) })
                }
            }
            if (d.isGitLab) Field("GitLab server", d.host, "Such as gitlab.com") { set(d.copy(host = it)) }

            Heading("Runs on")
            val chosen = d.platformOrDefault.split('+').map { it.trim() }.filter { it.isNotEmpty() }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("Android", "Windows", "Linux", "Obsidian") + chosen).distinct().forEach { p ->
                    FilterChip(
                        selected = p in chosen,
                        onClick = {
                            val next = if (p in chosen) chosen - p else chosen + p
                            if (next.isNotEmpty()) set(d.copy(platform = next.joinToString(" + ")))
                        },
                        label = { Text(p) },
                    )
                }
            }

            Heading("Version")
            Field("Our build was made from", d.ours, "The developer's version, such as v1.2.3") { set(d.copy(ours = it)) }

            Heading("Patterns, only if needed")
            Quiet("Regular expressions. Leave them empty to take the newest release and the APK for this phone.")
            Field("Our release tag", d.tag, "Such as ^okabe-") { set(d.copy(tag = it)) }
            Field("Developer's release tag", d.upstreamTag, "Such as ^v") { set(d.copy(upstreamTag = it)) }
            if (d.isAndroid) {
                Field("APK name", d.apk, "Such as arm64-v8a\\.apk$") { set(d.copy(apk = it)) }
                Field("Package name", d.pkg, "Such as com.example.app. Filled in by itself at the first install.") { set(d.copy(pkg = it)) }
            }
            if (!d.isAndroid || d.zip.isNotEmpty()) Field("PC file name", d.zip, "Such as portable\\.zip$") { set(d.copy(zip = it)) }
            Field("Note", d.note, "") { set(d.copy(note = it)) }

            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
            Button(onClick = { problem = lab.saveDraft() }, modifier = Modifier.padding(top = 16.dp)) { Text("Save") }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Field(label: String, value: String, help: String, change: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        label = { Text(label) },
        supportingText = if (help.isEmpty()) null else ({ Text(help) }),
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}
