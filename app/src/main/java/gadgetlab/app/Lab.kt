package gadgetlab.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import gadgetlab.app.core.Asset
import gadgetlab.app.core.Check
import gadgetlab.app.core.Checks
import gadgetlab.app.core.Decide
import gadgetlab.app.core.Entry
import gadgetlab.app.core.Importer
import gadgetlab.app.core.ImportProblem
import gadgetlab.app.core.Imported
import gadgetlab.app.core.Installed
import gadgetlab.app.core.ListFile
import gadgetlab.app.core.Merge
import gadgetlab.app.core.Repos
import gadgetlab.app.core.Verdict
import gadgetlab.app.data.GitHub
import gadgetlab.app.data.NetProblem
import gadgetlab.app.data.Settings
import gadgetlab.app.data.Store
import gadgetlab.app.data.TokenStore
import gadgetlab.app.data.Http
import gadgetlab.app.phone.CheckJob
import gadgetlab.app.phone.Downloads
import gadgetlab.app.phone.Installer
import gadgetlab.app.phone.Packages
import gadgetlab.app.phone.ReadyApk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

/** One screen of the app. */
sealed interface Screen {
    data object Main : Screen
    data class Detail(val id: String) : Screen
    data object Edit : Screen
    data object Import : Screen
    data object SettingsPage : Screen
}

/** A download that is running: how much of how much. */
data class Work(val text: String, val done: Long, val total: Long)

/** An APK that waits for the user's answer to a question. */
class Question(val entryId: String, val name: String, val apk: ReadyApk)

/** Everything the screens show and do. Lives as long as the app; changed on the main thread only. */
class Lab(private val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val disk = Dispatchers.IO.limitedParallelism(1)

    val settings = Settings(app)
    val tokens = TokenStore(app)
    val packages = Packages(app)
    private val store = Store(app)
    private val gitHub = GitHub(tokens, app.cacheDir)
    private val installer = Installer(app, gitHub, packages)
    private val downloads = Downloads(app, gitHub)

    var entries by mutableStateOf(store.loadList())
        private set
    var checks by mutableStateOf(store.loadChecks())
        private set
    var installed by mutableStateOf<Map<String, Installed>>(emptyMap())
        private set
    var checking by mutableStateOf(false)
        private set
    var message by mutableStateOf(store.damaged)
    var tokenOwners by mutableStateOf(tokens.owners())
        private set
    var canUndoImport by mutableStateOf(store.hasPrevious())
        private set
    var question by mutableStateOf<Question?>(null)
        private set
    /** Android's own install question, waiting for the app to be in front. */
    var androidQuestion by mutableStateOf<Intent?>(null)
    val work = mutableStateMapOf<String, Work>()

    val screens = mutableStateListOf<Screen>(Screen.Main)
    var draft by mutableStateOf(Entry())
    var imported by mutableStateOf<Imported?>(null)
        private set

    private val checkLock = Mutex()
    private var running: Job? = null

    init {
        CheckJob.schedule(app, settings.dailyCheck)
    }

    fun go(screen: Screen) { screens.add(screen) }
    fun back() { if (screens.size > 1) screens.removeAt(screens.lastIndex) }

    fun entry(id: String): Entry? = entries.firstOrNull { it.id == id }
    fun verdict(e: Entry): Verdict = Decide.verdict(e, checks[e.id], installed[e.id])

    private fun newId(): String = UUID.randomUUID().toString()

    private fun saveList() {
        val now = entries
        scope.launch(disk) { runCatching { store.saveList(now) }.onFailure { tell("The list could not be saved: no space?") } }
    }

    private fun saveChecks() {
        val now = checks
        scope.launch(disk) { runCatching { store.saveChecks(now) } }
    }

    fun tell(text: String) { scope.launch { message = text } }

    // ---- checking ----

    /** Looks again at what is installed; needs no internet. */
    suspend fun readInstalled() {
        val names = entries.filter { it.pkg.isNotBlank() }.map { it.id to it.pkg }
        installed = withContext(Dispatchers.IO) {
            names.mapNotNull { (id, pkg) -> packages.installed(pkg)?.let { id to it } }.toMap()
        }
    }

    fun refresh(only: String? = null) {
        scope.launch { checkNow(only) }
    }

    /** Asks GitHub about every program, or about one. A second call waits for the first. */
    suspend fun checkNow(only: String? = null) = checkLock.withLock {
        checking = true
        try {
            readInstalled()
            // Longest unseen first, so that a used-up hourly limit does not always hit the same ones.
            val todo = entries.filter { only == null || it.id == only }.sortedBy { checks[it.id]?.at ?: 0L }
            val gitLabOn = settings.gitLab
            val gate = Semaphore(4)
            coroutineScope {
                todo.map { e ->
                    async {
                        gate.withPermit {
                            val found = withContext(Dispatchers.IO) { gitHub.check(e, gitLabOn) }
                            take(e, found)
                        }
                    }
                }.awaitAll()
            }
        } finally {
            checking = false
            saveChecks()
            saveList()
        }
    }

    private fun take(asked: Entry, found: Check) {
        val now = entry(asked.id) ?: return
        if (!now.asksTheSame(asked)) return
        val merged = Checks.merge(checks[now.id], found)
        checks = checks + (now.id to merged)
        val noted = Decide.baseline(now, merged)
        if (noted != now) entries = entries.map { if (it.id == now.id) noted else it }
    }

    /** Lines for a notification: only news that was not told before. */
    fun freshNews(): List<String> {
        val news = entries.mapNotNull { e ->
            val v = verdict(e)
            Decide.newsKey(v, e, checks[e.id])?.let { "${e.id}:$it" to "${e.name}: ${v.state.label}" }
        }
        val told = settings.toldNews
        settings.toldNews = news.map { it.first }.toSet()
        return news.filter { it.first !in told }.map { it.second }
    }

    fun setDaily(on: Boolean) {
        settings.dailyCheck = on
        CheckJob.schedule(app, on)
        // What is on the screen now is not news any more.
        if (on) freshNews()
    }

    // ---- the list ----

    fun startEdit(e: Entry?) {
        draft = e ?: Entry(platform = "Android")
        go(Screen.Edit)
    }

    /** Saves the draft; returns what is wrong with it, or null. */
    fun saveDraft(): String? {
        val d = draft
        val cleaned = d.copy(
            name = d.name.trim(),
            build = Repos.gitHub(d.build) ?: d.build.trim(),
            repo = if (d.isGitLab) d.repo.trim().trim('/') else Repos.gitHub(d.repo) ?: d.repo.trim(),
            host = if (d.isGitLab) d.host.trim().removePrefix("https://").trim('/') else "",
            ours = d.ours.trim(),
            pkg = d.pkg.trim(),
        )
        Repos.problem(cleaned)?.let { return it }
        val old = entry(cleaned.id)
        val saved = if (old == null) cleaned.copy(id = newId()) else cleaned
        entries = if (old == null) entries + saved else entries.map { if (it.id == saved.id) saved else it }
        if (old != null && !old.asksTheSame(saved)) checks = checks - saved.id
        saveList()
        saveChecks()
        back()
        refresh(saved.id)
        return null
    }

    fun remove(id: String) {
        entries = entries.filterNot { it.id == id }
        checks = checks - id
        installed = installed - id
        saveList()
        saveChecks()
    }

    fun iHaveThis(id: String) {
        val tag = checks[id]?.ours?.firstOrNull()?.tag ?: return
        entries = entries.map { if (it.id == id) it.copy(have = tag) else it }
        saveList()
    }

    // ---- import and export ----

    fun openImport(uri: Uri) {
        scope.launch {
            try {
                imported = withContext(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri) ?: throw ImportProblem("The file could not be opened.")
                    Importer.read(input.use { Http.limited(it, Importer.MAX_BYTES) }.toString(Charsets.UTF_8))
                }
                if (screens.lastOrNull() != Screen.Import) go(Screen.Import)
            } catch (e: ImportProblem) {
                message = e.message
            } catch (e: NetProblem) {
                message = "The file is too large for a list of programs."
            } catch (e: IOException) {
                message = "The file could not be read."
            } catch (e: SecurityException) {
                message = "Android did not let the app read this file."
            }
        }
    }

    fun applyImport(plan: List<Merge.Change>, skipped: Set<Int>) {
        val before = entries
        entries = Merge.apply(before, plan, skipped, ::newId)
        val byId = entries.associateBy { it.id }
        checks = checks.filterKeys { id ->
            val new = byId[id]
            val old = before.firstOrNull { it.id == id }
            new != null && old != null && new.asksTheSame(old)
        }
        scope.launch(disk) { runCatching { store.savePrevious(before) } }
        canUndoImport = true
        saveList()
        saveChecks()
        endImport()
        message = "Done. ${entries.size} programs on the list. Settings can undo this import."
        refresh()
    }

    fun endImport() {
        imported = null
        screens.removeAll { it == Screen.Import }
    }

    fun undoImport() {
        scope.launch {
            val old = withContext(disk) { store.loadPrevious() }
            if (old == null) {
                message = "The earlier list could not be read."
            } else {
                entries = old
                checks = checks.filterKeys { id -> old.any { it.id == id } }
                withContext(disk) { store.dropPrevious() }
                canUndoImport = false
                saveList()
                saveChecks()
                message = "The list from before the import is back."
                refresh()
            }
        }
    }

    fun exportName(): String =
        ListFile.fileName(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")))

    private fun exportText(): String =
        ListFile.export(entries, OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(), BuildConfig.VERSION_NAME)

    fun exportTo(uri: Uri) {
        val text = exportText()
        scope.launch {
            val problem = withContext(Dispatchers.IO) {
                runCatching {
                    val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("closed")
                    out.use { it.write(text.toByteArray()) }
                }.exceptionOrNull()
            }
            message = if (problem == null) "Saved ${nameOf(uri)}. It holds the list only, no tokens." else "The file could not be written."
        }
    }

    private suspend fun nameOf(uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "the file"
    }

    /** Writes the export to the cache and opens the share sheet. */
    fun share(start: (Intent) -> Unit) {
        val text = exportText()
        val name = exportName()
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "export").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File(dir, name).apply { writeText(text) }
                    FileProvider.getUriForFile(app, "${app.packageName}.share", file)
                }
                val send = Intent(Intent.ACTION_SEND).setType("application/json")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, name)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = android.content.ClipData.newRawUri(name, uri)
                start(Intent.createChooser(send, null))
            } catch (e: IOException) {
                message = "The file could not be written."
            }
        }
    }

    // ---- tokens ----

    fun saveToken(owner: String, token: String) {
        scope.launch {
            val problem = withContext(Dispatchers.IO) { runCatching { tokens.save(owner, token) }.exceptionOrNull() }
            withContext(Dispatchers.IO) { gitHub.forgetAnswers() }
            tokenOwners = tokens.owners()
            message = if (problem == null) "Token for $owner saved, encrypted on this phone." else "Android's Keystore did not accept the token."
            if (problem == null) refresh()
        }
    }

    fun removeToken(owner: String) {
        tokens.remove(owner)
        tokenOwners = tokens.owners()
        // Answers read with that token may be about private repositories.
        scope.launch(Dispatchers.IO) { gitHub.forgetAnswers() }
    }

    // ---- downloads and installing ----

    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    private fun begin(id: String, text: String, total: Long): Boolean {
        if (work.isNotEmpty()) {
            message = "One download at a time, please."
            return false
        }
        work[id] = Work(text, 0L, total)
        return true
    }

    private fun meter(id: String): (Long) -> Unit {
        var last = 0L
        return { done ->
            if (done - last >= 1_000_000L) {
                last = done
                scope.launch { work[id]?.let { work[id] = it.copy(done = done) } }
            }
        }
    }

    private fun words(e: Exception): String = when (e) {
        is NetProblem -> e.message.orEmpty()
        is IOException -> "The download stopped: connection lost or no space. Nothing was changed."
        else -> "That did not work (${e.javaClass.simpleName}). Nothing was changed."
    }

    fun install(e: Entry, asset: Asset, all: List<Asset>) {
        if (!begin(e.id, "Downloading and checking", asset.size)) return
        running = scope.launch {
            try {
                val apk = runInterruptible(Dispatchers.IO) { installer.prepare(e, asset, all, meter(e.id)) }
                work.remove(e.id)
                if (e.pkg.isBlank()) {
                    entries = entries.map { if (it.id == e.id) it.copy(pkg = apk.pkg) else it }
                    saveList()
                }
                if (apk.question.isBlank()) {
                    handOver(e.id, apk)
                } else {
                    question = Question(e.id, e.name, apk)
                }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                message = words(x)
            } finally {
                work.remove(e.id)
            }
        }
    }

    /** Stops the running download; what was downloaded so far is deleted. */
    fun stop() { running?.cancel() }

    fun answer(yes: Boolean) {
        val q = question ?: return
        question = null
        if (yes) {
            scope.launch { handOver(q.entryId, q.apk) }
        } else {
            scope.launch(Dispatchers.IO) { q.apk.file.delete() }
        }
    }

    private suspend fun handOver(id: String, apk: ReadyApk) {
        work[id] = Work("Handing over to Android", 0L, 0L)
        try {
            withContext(Dispatchers.IO) { installer.handOver(id, apk) }
        } catch (x: CancellationException) {
            throw x
        } catch (x: Exception) {
            message = words(x)
        } finally {
            work.remove(id)
        }
    }

    fun androidAsks(id: String, ask: Intent) {
        work.remove(id)
        androidQuestion = ask
    }

    fun installEnded(id: String, text: String) {
        work.remove(id)
        message = "${entry(id)?.name?.let { "$it: " }.orEmpty()}${text.trim()}"
        scope.launch { readInstalled() }
    }

    fun download(e: Entry, asset: Asset, all: List<Asset>) {
        if (!begin(e.id, "Downloading ${asset.name}", asset.size)) return
        running = scope.launch {
            try {
                message = runInterruptible(Dispatchers.IO) { downloads.save(asset, all, e.buildOwner, meter(e.id)) }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                message = words(x)
            } finally {
                work.remove(e.id)
            }
        }
    }
}
