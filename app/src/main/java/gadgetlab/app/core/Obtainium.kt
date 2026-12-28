package gadgetlab.app.core

import org.json.JSONArray
import org.json.JSONObject

/** Reads the app list of an Obtainium export. Its settings part, which can hold tokens, is not looked at. */
object Obtainium {
    fun looksLike(root: JSONObject, apps: List<JSONObject>): Boolean =
        apps.any { it.has("url") && (it.has("additionalSettings") || it.has("installedVersion") || it.has("apkUrls")) } ||
            (root.has("schemaVersion") && apps.any { it.has("url") })

    /** Settings that change which release or file is taken, and that this app cannot follow. */
    private val notCarried = linkedMapOf(
        "filterReleaseTitlesByRegEx" to "release title filter",
        "filterReleaseNotesByRegEx" to "release notes filter",
        "versionExtractionRegEx" to "version extraction pattern",
        "invertAPKFilter" to "inverted APK filter",
        "includePrereleases" to "include pre-releases",
        "verifyLatestTag" to "verify the latest tag",
        "releaseTitleAsVersion" to "release title as version",
        "includeZips" to "look inside ZIP files",
        "zippedApkFilterRegEx" to "filter inside ZIP files",
    )

    private fun set(o: JSONObject, key: String): Boolean = o.text(key).let { it.isNotBlank() && it != "false" }

    fun read(apps: List<JSONObject>): Imported {
        val entries = mutableListOf<Entry>()
        val leftOut = mutableListOf<String>()
        val notes = mutableListOf<String>()
        for (o in apps) {
            val extra = when (val raw = o.opt("additionalSettings")) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                else -> JSONObject()
            }
            val url = o.text("url").trim()
            val name = extra.text("appName").ifBlank { o.text("name") }.ifBlank { o.text("id") }.ifBlank { url }
            val source = o.text("overrideSource")
            val host = NetRules.host(url).removePrefix("www.")
            val path = url.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#').trim('/')
            val isGitLab = host == "gitlab.com" || (source == "GitLab" && host.isNotBlank())

            if (host != "github.com" && !isGitLab) {
                leftOut += "$name: it comes from ${host.ifBlank { url.ifBlank { "nowhere" } }}. Only GitHub and GitLab fit this app."
                continue
            }
            val repo = if (isGitLab) path.substringBefore("/-/").removeSuffix(".git") else Repos.gitHub(url).orEmpty()
            if (!Repos.validPath(repo, if (isGitLab) 2..6 else 2..2)) {
                leftOut += "$name: its address ($url) is not a repository."
                continue
            }

            val trackOnly = extra.text("trackOnly") == "true"
            val categories = when (val c = o.opt("categories")) {
                is JSONArray -> c.texts()
                is String -> listOf(c)
                else -> emptyList()
            }
            val forPc = trackOnly || categories.any { it.contains("PC", ignoreCase = false) }
            val id = o.text("id")
            val isOurs = !isGitLab && repo.endsWith("-Okabe", ignoreCase = true)
            val inverted = set(extra, "invertAPKFilter")
            val filter = extra.text("apkFilterRegEx")
            entries += Entry(
                name = name,
                repo = if (isOurs) "" else repo,
                build = if (isOurs) repo else "",
                kind = if (isGitLab) "gitlab-tags" else "",
                host = if (isGitLab) host else "",
                ours = o.text("installedVersion").ifBlank { o.text("latestVersion") },
                platform = if (forPc) "Windows" else "Android",
                note = extra.text("about"),
                apk = if (inverted || Repos.regexProblem(filter)) "" else filter,
                pkg = if (!trackOnly && Repos.validPackage(id)) id else "",
            )
            val lost = notCarried.filterKeys { set(extra, it) }.values.toMutableList()
            if (Repos.regexProblem(filter)) lost += "APK filter (not readable here)"
            if (lost.isNotEmpty()) notes += "$name: ${lost.joinToString()}"
        }
        return Imported(Imported.Source.OBTAINIUM, entries, leftOut, notes)
    }
}
