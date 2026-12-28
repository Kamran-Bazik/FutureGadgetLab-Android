package gadgetlab.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import gadgetlab.app.BuildConfig
import gadgetlab.app.Lab
import gadgetlab.app.core.Secrets

@Composable
fun SettingsScreen(lab: Lab) {
    val context = LocalContext.current
    var daily by remember { mutableStateOf(lab.settings.dailyCheck) }
    var gitLab by remember { mutableStateOf(lab.settings.gitLab) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) lab.message = "Without permission for notifications you only see the result in the app."
    }

    Page(title = "Settings", onBack = lab::back) { inner ->
        Column(
            Modifier.padding(inner).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Heading("Checking")
            Choice("Check once a day", "Sends a notification when there is news. Needs internet and a battery that is not low.", daily) {
                daily = it
                lab.setDaily(it)
                if (it) permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            Choice("Ask GitLab servers too", "Off: the app talks to GitHub only. On: programs kept on a GitLab server are asked there, without any token.", gitLab) {
                gitLab = it
                lab.settings.gitLab = it
            }

            Heading("GitHub tokens")
            Quiet(
                "Public repositories work without a token, but GitHub then allows only 60 questions an hour, and every program needs one or two. " +
                    "Private repositories need a token of the account that owns them.",
            )
            lab.tokenOwners.forEach { owner ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$owner: saved", Modifier.weight(1f))
                    TextButton(onClick = { lab.removeToken(owner) }) { Text("Forget") }
                }
            }
            TokenForm(lab)

            Heading("How to make a token")
            Quiet(
                "1. Open the page below and sign in with the account that owns the repositories.\n" +
                    "2. Name: anything, such as \"Lab on my phone\". Expiration: 90 days or a year.\n" +
                    "3. Repository access: \"All repositories\", or choose our build repositories.\n" +
                    "4. Permissions, Repository permissions: set Contents to Read-only. Metadata switches on by itself. Leave all the rest alone.\n" +
                    "5. Generate it, copy it, and paste it here with the account's name.\n\n" +
                    "A token covers one account. For repositories of two accounts, make one in each.",
                Modifier.padding(bottom = 8.dp),
            )
            OutlinedButton(onClick = { openLink(context, "https://github.com/settings/personal-access-tokens/new") }) { Text("Open GitHub's token page") }
            Quiet(
                "The token is encrypted with a key that cannot leave this phone. It goes to api.github.com and nowhere else, and it is never " +
                    "part of an export. After removing the app or changing phones you type it in again.",
                Modifier.padding(top = 8.dp),
            )

            Heading("Your list")
            Quiet("Import and export are in the menu of the main page. An export holds the list only, never a token.")
            if (lab.canUndoImport) {
                OutlinedButton(onClick = lab::undoImport, modifier = Modifier.padding(top = 8.dp)) { Text("Undo the last import") }
            }

            Heading("About")
            Quiet("Future Gadget Lab for Android ${BuildConfig.VERSION_NAME}. No statistics, no ads, no other servers.")
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun TokenForm(lab: Lab) {
    // Kept in plain remember on purpose: a saved screen state would write the token to disk.
    var owner by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    OutlinedTextField(
        value = owner, onValueChange = { owner = it; problem = null }, singleLine = true,
        label = { Text("Account that owns the repositories") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    OutlinedTextField(
        value = token, onValueChange = { token = it; problem = null }, singleLine = true,
        label = { Text("Token") }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(
        modifier = Modifier.padding(vertical = 8.dp),
        onClick = {
            val name = owner.trim()
            val text = token.trim()
            problem = when {
                !Regex("[A-Za-z0-9-]{1,39}").matches(name) -> "Type the account's name, such as the part before the slash in owner/name."
                !Secrets.isFineGrained(text) -> "This is not a fine-grained token. It starts with github_pat_. Older kinds can do far too much, so the app does not take them."
                else -> null
            }
            if (problem == null) {
                lab.saveToken(name, text)
                owner = ""
                token = ""
            }
        },
    ) { Text("Save token") }
}

@Composable
private fun Choice(title: String, help: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Quiet(help)
        }
        Switch(checked = on, onCheckedChange = set)
    }
}
