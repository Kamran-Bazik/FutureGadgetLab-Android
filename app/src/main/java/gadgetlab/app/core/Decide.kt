package gadgetlab.app.core

import java.time.Instant

enum class LabState(val label: String) {
    READY("Our new build is ready"),
    NEED_BUILD("Developer is ahead, we need to build"),
    COULD_NOT_CHECK("Could not check"),
    NOT_CHECKED("Not checked yet"),
    UP_TO_DATE("Up to date"),
}

data class Verdict(val state: LabState, val line: String, val notes: List<String> = emptyList())

object Decide {
    fun millis(iso: String): Long = runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)

    /** The newest version of ours anywhere: the noted one, the noted build, or the newest release. */
    private fun ourVersions(e: Entry, c: Check?): List<String> =
        listOf(e.ours, e.built, c?.ours?.firstOrNull()?.tag.orEmpty()).filter { it.isNotBlank() }

    private fun developerAhead(e: Entry, c: Check): Boolean {
        if (c.upstream.isBlank()) return false
        if (e.kindOrDefault == "commit") return e.ours.isNotBlank() && !Versions.sameCommit(c.upstream, e.ours)
        val mine = ourVersions(e, c)
        if (Versions.parse(c.upstream) == null) return e.ours.isNotBlank() && Versions.newer(c.upstream, e.ours)
        val comparable = mine.filter { Versions.parse(it) != null }
        if (comparable.isEmpty()) return e.ours.isNotBlank() && Versions.newer(c.upstream, e.ours)
        return comparable.all { Versions.newer(c.upstream, it) }
    }

    /** What to show as "our version". */
    fun ourShown(e: Entry, c: Check?): String {
        val tag = c?.ours?.firstOrNull()?.tag
        return when {
            tag != null -> Versions.shown(tag)
            e.ours.isNotBlank() -> e.ours
            else -> "?"
        }
    }

    private class Ready(val yes: Boolean, val line: String = "", val notes: List<String> = emptyList())

    private fun forPhone(e: Entry, newest: Release, older: List<Release>, app: Installed): Ready {
        val asset = Pick.apk(newest.assets, e.apk).asset
            ?: return forPc(e, newest)
        if (!app.signedByUs) {
            return Ready(false, notes = listOf("The installed ${app.versionName} is not our build (other signature)."))
        }
        val version = Versions.shown(newest.tag)
        val ready = Ready(true, "Installed ${app.versionName}, our newest is $version")
        val sha = asset.sha256
        if (sha.isNotBlank() && sha == app.sha256) return Ready(false)
        val isOlderOne = app.sha256.isNotBlank() &&
            older.any { r -> r.assets.any { it.sha256.isNotBlank() && it.sha256 == app.sha256 } }
        if (isOlderOne) return ready
        val c = Versions.compare(newest.tag, app.versionName)
        return when {
            c == null -> Ready(false, notes = listOf("The installed version (${app.versionName}) cannot be compared."))
            c > 0 -> ready
            c < 0 -> Ready(false, notes = listOf("The installed ${app.versionName} is newer than our newest release."))
            sha.isNotBlank() && app.sha256.isNotBlank() && millis(newest.published) > app.updatedAt -> ready
            else -> Ready(false)
        }
    }

    private fun forPc(e: Entry, newest: Release): Ready {
        val version = Versions.shown(newest.tag)
        if (e.have.isNotBlank()) {
            return if (e.have == newest.tag) Ready(false) else Ready(true, "You have ${Versions.shown(e.have)}, our newest is $version")
        }
        if (e.ours.isNotBlank() && Versions.newer(newest.tag, e.ours)) return Ready(true, "Our newest is $version")
        return Ready(false)
    }

    fun verdict(e: Entry, c: Check?, app: Installed?): Verdict {
        if (c == null || c.at == 0L) return Verdict(LabState.NOT_CHECKED, "Pull down to check")
        val notes = mutableListOf<String>()
        if (c.oursError.isNotBlank()) notes += "Our releases: ${c.oursError}"
        if (c.upstreamError.isNotBlank()) notes += "Developer: ${c.upstreamError}"

        val newest = c.ours.firstOrNull()
        val ready = when {
            newest == null -> Ready(false)
            app != null -> forPhone(e, newest, c.ours.drop(1), app)
            else -> forPc(e, newest)
        }
        notes += ready.notes
        if (e.isAndroid && e.pkg.isNotBlank() && app == null) notes += "Not installed on this phone."

        val ahead = developerAhead(e, c)
        if (ready.yes) {
            if (ahead) notes += "The developer already has ${c.upstream}, newer than our build."
            return Verdict(LabState.READY, ready.line, notes)
        }
        if (ahead) {
            val line = if (e.build.isBlank() && e.isAndroid.not() && e.ours.isBlank()) "Developer has ${c.upstream}"
            else "Developer has ${c.upstream}, ours is ${ourShown(e, c)}"
            return Verdict(LabState.NEED_BUILD, line, notes)
        }
        if (c.oursError.isNotBlank() || c.upstreamError.isNotBlank()) {
            return Verdict(LabState.COULD_NOT_CHECK, notes.first(), notes.drop(1))
        }
        if (ourVersions(e, c).isEmpty()) {
            return Verdict(LabState.COULD_NOT_CHECK, "No version of ours is noted. Edit the program to add it.", notes)
        }
        return Verdict(LabState.UP_TO_DATE, "Version ${ourShown(e, c)}", notes)
    }

    /**
     * First look at a PC program: when our newest release is the version on the list, take it as
     * the one the user has, so that a later rebuild of the same version shows up as new.
     */
    fun baseline(e: Entry, c: Check): Entry {
        val newest = c.ours.firstOrNull() ?: return e
        val phoneOnly = e.isAndroid && !e.platformOrDefault.contains("Windows", true) && !e.platformOrDefault.contains("Linux", true)
        if (phoneOnly || e.have.isNotBlank() || e.pkg.isNotBlank() || e.ours.isBlank()) return e
        return if (Versions.newer(newest.tag, e.ours)) e else e.copy(have = newest.tag)
    }

    /** Changes only when there is something new to tell, so the same news is told once. */
    fun newsKey(v: Verdict, e: Entry, c: Check?): String? = when (v.state) {
        LabState.READY -> "ready:${c?.ours?.firstOrNull()?.tag}"
        LabState.NEED_BUILD -> "build:${c?.upstream}"
        else -> null
    }
}
