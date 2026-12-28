package gadgetlab.app.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class ImportProblem(message: String) : Exception(message)

/** A file that was read but not used yet. */
data class Imported(
    val source: Source,
    val entries: List<Entry>,
    /** Programs in the file that could not be taken over, with the reason. */
    val leftOut: List<String>,
    /** Things about taken-over programs that have no place in this app. */
    val notes: List<String>,
) {
    enum class Source(val label: String) {
        OWN("Future Gadget Lab export"),
        TRACKER("tracker.json of the Windows program"),
        OBTAINIUM("Obtainium export"),
    }
}

object Importer {
    const val MAX_BYTES = 5 * 1024 * 1024

    fun read(text: String): Imported {
        val clean = text.removePrefix("\uFEFF").trim()
        if (clean.isEmpty()) throw ImportProblem("The file is empty.")
        val root: JSONObject = try {
            if (clean.startsWith("[")) JSONObject().put("apps", JSONArray(clean)) else JSONObject(clean)
        } catch (e: JSONException) {
            throw ImportProblem("This is not a JSON file, or it is damaged.")
        }
        val apps = root.optJSONArray("apps")
            ?: throw ImportProblem("The file has no \"apps\" list, so it is none of the three kinds this app reads.")
        val objects = apps.objects()
        if (root.text("format") == ListFile.FORMAT) {
            if (root.optInt("version", 1) > ListFile.VERSION) {
                throw ImportProblem("This file was made by a newer version of the app. Update the app first.")
            }
            return list(objects, Imported.Source.OWN)
        }
        if (Obtainium.looksLike(root, objects)) return finish(Obtainium.read(objects))
        if (objects.any { it.has("repo") || it.has("build") }) return list(objects, Imported.Source.TRACKER)
        if (objects.isEmpty()) throw ImportProblem("The list in the file is empty.")
        throw ImportProblem("The file is none of the three kinds this app reads.")
    }

    private fun list(objects: List<JSONObject>, source: Imported.Source): Imported =
        finish(Imported(source, objects.map { EntryJson.read(it).copy(id = "") }, emptyList(), emptyList()))

    /** Drops unusable and double entries, and says so. */
    private fun finish(raw: Imported): Imported {
        val leftOut = raw.leftOut.toMutableList()
        val good = mutableListOf<Entry>()
        for (e in raw.entries) {
            val problem = Repos.problem(e)
            when {
                problem != null -> leftOut += "${e.name.ifBlank { "(no name)" }}: $problem"
                good.any { Merge.sameProgram(it, e) } -> leftOut += "${e.name}: it is in the file twice."
                else -> good += e
            }
        }
        return raw.copy(entries = good, leftOut = leftOut)
    }
}

object Merge {
    enum class Mode { MERGE, REPLACE }
    enum class What(val label: String) {
        NEW("New"), CHANGED("Changed"), REMOVED("Will be removed"), SAME("No change"), KEPT("Only on this phone, stays"),
    }

    data class Change(val what: What, val old: Entry?, val new: Entry?, val differences: List<String> = emptyList()) {
        val name: String get() = (new ?: old)?.name.orEmpty()
        val canBeSkipped: Boolean get() = what == What.NEW || what == What.CHANGED || what == What.REMOVED
    }

    private fun eq(a: String, b: String) = a.equals(b, ignoreCase = true)

    private fun sameUpstream(a: Entry, b: Entry): Boolean =
        a.repo.isNotBlank() && eq(a.repo, b.repo) && eq(if (a.isGitLab) a.host else "", if (b.isGitLab) b.host else "")

    fun sameProgram(a: Entry, b: Entry): Boolean =
        eq(a.name, b.name) && eq(a.build, b.build) && (sameUpstream(a, b) || (a.repo.isBlank() && b.repo.isBlank()))

    private fun match(new: Entry, pool: List<Entry>): Entry? {
        val near = pool.filter { sameUpstream(it, new) }
        return pool.firstOrNull { sameProgram(it, new) }
            ?: pool.firstOrNull { new.build.isNotBlank() && eq(it.build, new.build) }
            ?: near.firstOrNull { eq(it.name, new.name) }
            ?: near.singleOrNull()?.takeIf { it.build.isBlank() || new.build.isBlank() }
            ?: pool.firstOrNull { new.repo.isBlank() && it.repo.isBlank() && eq(it.name, new.name) }
    }

    /** The phone's entry with every filled-in field of the file on top. */
    private fun over(old: Entry, new: Entry): Entry {
        fun f(a: String, b: String) = b.ifBlank { a }
        return Entry(
            id = old.id, name = f(old.name, new.name), repo = f(old.repo, new.repo), kind = f(old.kind, new.kind),
            host = f(old.host, new.host), ours = f(old.ours, new.ours), built = f(old.built, new.built),
            updates = f(old.updates, new.updates), platform = f(old.platform, new.platform), note = f(old.note, new.note),
            build = f(old.build, new.build), zip = f(old.zip, new.zip), exe = new.exe.ifEmpty { old.exe },
            apk = f(old.apk, new.apk), pkg = f(old.pkg, new.pkg), tag = f(old.tag, new.tag),
            upstreamTag = f(old.upstreamTag, new.upstreamTag), have = f(old.have, new.have),
            extra = old.extra + new.extra,
        )
    }

    fun differences(old: Entry, new: Entry): List<String> {
        val out = mutableListOf<String>()
        fun d(label: String, a: String, b: String) {
            if (a != b) out += "$label: ${a.ifBlank { "(empty)" }} -> ${b.ifBlank { "(empty)" }}"
        }
        d("Name", old.name, new.name)
        d("Developer's repository", old.repo, new.repo)
        d("Kind", old.kind, new.kind)
        d("Server", old.host, new.host)
        d("Our version", old.ours, new.ours)
        d("Built", old.built, new.built)
        d("Updates", old.updates, new.updates)
        d("Platform", old.platform, new.platform)
        d("Note", old.note, new.note)
        d("Our repository", old.build, new.build)
        d("PC file pattern", old.zip, new.zip)
        d("Program files", old.exe.joinToString(), new.exe.joinToString())
        d("APK pattern", old.apk, new.apk)
        d("Package", old.pkg, new.pkg)
        d("Our tag pattern", old.tag, new.tag)
        d("Developer's tag pattern", old.upstreamTag, new.upstreamTag)
        d("Release you have", old.have, new.have)
        if (old.extra != new.extra) out += "Other fields differ"
        return out
    }

    /**
     * What an import would do, without doing it. An Obtainium file only fills empty fields of
     * programs that are already here: its versions are about the developer's app, not our build.
     */
    fun plan(current: List<Entry>, file: Imported, mode: Mode): List<Change> {
        val pool = current.toMutableList()
        val changes = mutableListOf<Change>()
        for (new in file.entries) {
            val old = match(new, pool)
            if (old == null) {
                changes += Change(What.NEW, null, new)
                continue
            }
            pool.remove(old)
            val result = when {
                mode == Mode.REPLACE -> new.copy(id = old.id)
                file.source == Imported.Source.OBTAINIUM -> over(new, old).copy(id = old.id)
                else -> over(old, new)
            }
            val differences = differences(old, result)
            changes += if (differences.isEmpty()) Change(What.SAME, old, old) else Change(What.CHANGED, old, result, differences)
        }
        pool.forEach { changes += if (mode == Mode.REPLACE) Change(What.REMOVED, it, null) else Change(What.KEPT, it, it) }
        return changes.sortedBy { it.what.ordinal }
    }

    /** The new list. A change whose index is in [skipped] is left undone. */
    fun apply(current: List<Entry>, plan: List<Change>, skipped: Set<Int>, newId: () -> String): List<Entry> {
        val byId = plan.withIndex().filter { it.value.old != null }.associateBy { it.value.old!!.id }
        val kept = current.mapNotNull { e ->
            val (index, change) = byId[e.id] ?: return@mapNotNull e
            if (index in skipped) e else change.new
        }
        val added = plan.withIndex()
            .filter { it.value.what == What.NEW && it.index !in skipped }
            .mapNotNull { it.value.new?.copy(id = newId()) }
        return kept + added
    }
}
