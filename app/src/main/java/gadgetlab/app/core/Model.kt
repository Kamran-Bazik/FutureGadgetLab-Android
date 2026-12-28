package gadgetlab.app.core

/**
 * One program on the list. Field names in the files follow the Windows program's tracker.json.
 * [id] only exists on this phone and is never exported.
 */
data class Entry(
    val id: String = "",
    val name: String = "",
    /** The developer's repository, "owner/name". Empty for a program that has no upstream. */
    val repo: String = "",
    /** github (default), github-tags, gitlab-tags or commit. */
    val kind: String = "",
    /** Only for gitlab-tags: the server's name. */
    val host: String = "",
    /** The upstream version our build was made from. */
    val ours: String = "",
    val built: String = "",
    val updates: String = "",
    val platform: String = "",
    val note: String = "",
    /** The repository with our own builds. */
    val build: String = "",
    val zip: String = "",
    val exe: List<String> = emptyList(),
    /** Which APK of our release to take (regular expression). */
    val apk: String = "",
    /** Android package name, for comparing with what is installed. */
    val pkg: String = "",
    /** Only our releases whose tag matches count (regular expression). */
    val tag: String = "",
    /** Only the developer's releases whose tag matches count (regular expression). */
    val upstreamTag: String = "",
    /** The release tag the user said he already has (PC programs). */
    val have: String = "",
    /** Fields this app does not know, kept as they came: field name to JSON text. */
    val extra: Map<String, String> = emptyMap(),
) {
    val kindOrDefault: String get() = kind.ifBlank { "github" }
    val platformOrDefault: String get() = platform.ifBlank { "Windows" }
    val isAndroid: Boolean get() = platformOrDefault.contains("Android", ignoreCase = true)
    val isGitLab: Boolean get() = kindOrDefault == "gitlab-tags"
    val buildOwner: String get() = build.substringBefore('/')
    val repoOwner: String get() = repo.substringBefore('/')

    /** True when both would ask the same questions, so an earlier check still fits. */
    fun asksTheSame(o: Entry): Boolean =
        repo == o.repo && kindOrDefault == o.kindOrDefault && host == o.host && build == o.build &&
            tag == o.tag && upstreamTag == o.upstreamTag
}

data class Asset(val name: String, val url: String, val size: Long, val digest: String) {
    /** The SHA-256 GitHub states for the file, or "" when it states none. */
    val sha256: String
        get() = digest.lowercase().removePrefix("sha256:").takeIf { it != digest.lowercase() && Sums.isSha256(it) } ?: ""
}

data class Release(
    val tag: String,
    val title: String,
    val notes: String,
    val page: String,
    val published: String,
    val assets: List<Asset>,
)

/** What the last look at GitHub found. Old findings stay when a new look fails. */
data class Check(
    val at: Long = 0L,
    val upstream: String = "",
    val upstreamPage: String = "",
    val upstreamNotes: String = "",
    val upstreamDate: String = "",
    val upstreamError: String = "",
    val ours: List<Release> = emptyList(),
    val oursError: String = "",
)

/** The app as it is on the phone right now. */
data class Installed(
    val versionName: String,
    val versionCode: Long,
    val sha256: String,
    val updatedAt: Long,
    val signedByUs: Boolean,
)

object Checks {
    /** Keeps the last known answer for a side that could not be read this time. */
    fun merge(old: Check?, new: Check): Check {
        if (old == null) return new
        var out = new
        if (new.upstreamError.isNotBlank()) {
            out = out.copy(
                upstream = old.upstream, upstreamPage = old.upstreamPage,
                upstreamNotes = old.upstreamNotes, upstreamDate = old.upstreamDate,
            )
        }
        if (new.oursError.isNotBlank()) out = out.copy(ours = old.ours)
        return out
    }
}

object Repos {
    private val part = Regex("[A-Za-z0-9._-]+")
    private val hostName = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")

    /** Turns "https://github.com/a/b/releases" or "a/b.git" into "a/b"; null when it is not a repository. */
    fun gitHub(text: String): String? {
        var t = text.trim().removeSuffix("/")
        if (t.isEmpty()) return null
        t = t.replace(Regex("^(https?://)?(www\\.)?github\\.com/", RegexOption.IGNORE_CASE), "")
        if (t.contains("://")) return null
        val bits = t.substringBefore('?').substringBefore('#').split('/')
        if (bits.size < 2) return null
        val name = "${bits[0]}/${bits[1].removeSuffix(".git")}"
        return name.takeIf { validPath(it, 2..2) }
    }

    fun validPath(path: String, count: IntRange = 2..6): Boolean {
        val bits = path.split('/')
        return bits.size in count && bits.all { part.matches(it) && it != "." && it != ".." }
    }

    fun validHost(host: String): Boolean = hostName.matches(host)

    fun regexProblem(pattern: String): Boolean =
        pattern.isNotBlank() && runCatching { Regex(pattern) }.isFailure

    /** Null when the entry can be used, otherwise what is wrong with it, in plain words. */
    fun problem(e: Entry): String? = when {
        e.name.isBlank() -> "It has no name."
        e.repo.isBlank() && e.build.isBlank() -> "It has neither our repository nor the developer's."
        e.build.isNotBlank() && !validPath(e.build, 2..2) -> "Our repository must look like owner/name."
        e.kindOrDefault !in KINDS -> "Unknown kind \"${e.kind}\"."
        e.isGitLab && !validHost(e.host) -> "A GitLab program needs its server's name, such as gitlab.com."
        e.repo.isNotBlank() && !validPath(e.repo, if (e.isGitLab) 2..6 else 2..2) ->
            "The developer's repository must look like owner/name."
        regexProblem(e.tag) || regexProblem(e.upstreamTag) || regexProblem(e.apk) || regexProblem(e.zip) ->
            "One of the patterns is not a valid regular expression."
        e.pkg.isNotBlank() && !validPackage(e.pkg) -> "The package name must look like com.example.app."
        else -> null
    }

    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    fun validPackage(name: String): Boolean = packageName.matches(name)

    val KINDS = listOf("github", "github-tags", "commit", "gitlab-tags")
}
