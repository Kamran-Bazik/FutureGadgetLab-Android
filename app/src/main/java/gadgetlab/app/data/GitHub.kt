package gadgetlab.app.data

import gadgetlab.app.core.Asset
import gadgetlab.app.core.Check
import gadgetlab.app.core.ChecksFile
import gadgetlab.app.core.Entry
import gadgetlab.app.core.NetRules
import gadgetlab.app.core.Release
import gadgetlab.app.core.Sums
import gadgetlab.app.core.objects
import gadgetlab.app.core.text
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

private const val JSON = "application/vnd.github+json"

private class NotFound : IOException("not found")

/** Reads releases. Everything here blocks, so it runs on a background thread. */
class GitHub(private val tokens: TokenStore, cacheDir: File) {
    private val cache = File(cacheDir, "answers").apply { mkdirs() }

    /** When GitHub said "no more requests", until when; per token owner, "" for no token. */
    private val pause = ConcurrentHashMap<String, Long>()

    fun forgetAnswers() {
        cache.listFiles()?.forEach { it.delete() }
        pause.clear()
    }

    fun check(e: Entry, gitLabOn: Boolean): Check {
        var c = Check(at = System.currentTimeMillis())
        if (e.build.isNotBlank()) {
            c = try {
                c.copy(ours = ourReleases(e))
            } catch (x: Exception) {
                c.copy(oursError = explain(x, e.build, e.buildOwner))
            }
        }
        if (e.repo.isNotBlank()) {
            c = try {
                upstream(e, gitLabOn, c)
            } catch (x: Exception) {
                c.copy(upstreamError = explain(x, e.repo, e.repoOwner))
            }
        }
        return c
    }

    private fun explain(x: Exception, repo: String, owner: String): String = when (x) {
        is NotFound ->
            if (tokens.owners().any { it.equals(owner, true) }) "$repo was not found, or the token for $owner may not read it."
            else "$repo was not found. If it is private, add a token for $owner in Settings."
        is NetProblem -> x.message.orEmpty()
        is UnknownHostException -> "No internet connection."
        is JSONException -> "The answer could not be understood."
        is IOException -> "The connection failed."
        else -> "Something went wrong (${x.javaClass.simpleName})."
    }

    private fun ourReleases(e: Entry): List<Release> {
        val pattern = e.tag.takeIf { it.isNotBlank() }?.let { Regex(it) }
        return JSONArray(api("repos/${e.build}/releases?per_page=20", e.buildOwner)).objects()
            .filterNot { it.optBoolean("draft") }
            .filter { o ->
                val tag = o.text("tag_name")
                if (pattern != null) pattern.containsMatchIn(tag)
                else !o.optBoolean("prerelease") || tag.startsWith("okabe-", true) || tag.startsWith("tutturu-", true)
            }
            .map(ChecksFile::release)
            .sortedByDescending { it.published }
            .take(6)
    }

    private fun upstream(e: Entry, gitLabOn: Boolean, c: Check): Check {
        val owner = e.repoOwner
        val hasDigit = Regex("\\d")
        val pattern = e.upstreamTag.takeIf { it.isNotBlank() }?.let { Regex(it) }
        fun fits(tag: String) = if (pattern != null) pattern.containsMatchIn(tag) else hasDigit.containsMatchIn(tag)
        fun of(r: Release) = c.copy(upstream = r.tag, upstreamPage = r.page, upstreamNotes = r.notes, upstreamDate = r.published)
        fun fromList(early: Boolean): Release? =
            JSONArray(api("repos/${e.repo}/releases?per_page=30", owner)).objects()
                .filter { !it.optBoolean("draft") && (early || !it.optBoolean("prerelease")) }
                .map(ChecksFile::release).firstOrNull { fits(it.tag) }

        fun fromTags(): Check {
            val count = if (pattern == null) 1 else 100
            val tag = JSONArray(api("repos/${e.repo}/tags?per_page=$count", owner)).objects()
                .map { it.text("name") }.firstOrNull { pattern == null || fits(it) }
                ?: throw NetProblem("The developer has no release or tag that fits.")
            return c.copy(upstream = tag, upstreamPage = "https://github.com/${e.repo}/tags")
        }

        return when (e.kindOrDefault) {
            "commit" -> {
                val o = JSONArray(api("repos/${e.repo}/commits?per_page=1", owner)).optJSONObject(0)
                    ?: throw NetProblem("The repository has no commits.")
                val commit = o.optJSONObject("commit")
                c.copy(
                    upstream = o.text("sha").take(8),
                    upstreamPage = "https://github.com/${e.repo}/commits",
                    upstreamNotes = commit?.text("message").orEmpty(),
                    upstreamDate = commit?.optJSONObject("committer")?.text("date").orEmpty(),
                )
            }
            "github-tags" -> fromTags()
            "gitlab-tags" -> gitLab(e, gitLabOn, c)
            else -> {
                if (pattern != null) {
                    return of(fromList(early = true) ?: throw NetProblem("None of the developer's releases fits the tag pattern."))
                }
                val latest = try {
                    ChecksFile.release(JSONObject(api("repos/${e.repo}/releases/latest", owner)))
                } catch (x: NotFound) {
                    null
                }
                when {
                    latest != null && fits(latest.tag) -> of(latest)
                    latest != null -> of(fromList(early = false) ?: latest)
                    else -> fromList(early = true)?.let(::of) ?: fromTags()
                }
            }
        }
    }

    private fun gitLab(e: Entry, on: Boolean, c: Check): Check {
        if (!on) throw NetProblem("It lives on ${e.host}, a GitLab server. Allow that in Settings to check it.")
        val url = "https://${e.host}/api/v4/projects/${URLEncoder.encode(e.repo, "UTF-8")}/repository/tags?per_page=50"
        val answer = Http.get(url, "application/json", token = null, etag = "", gitLab = setOf(e.host.lowercase()))
        if (answer.code == 404) throw NetProblem("${e.repo} was not found on ${e.host}.")
        if (answer.code != 200) throw NetProblem("${e.host} answered with error ${answer.code}.")
        val pattern = e.upstreamTag.takeIf { it.isNotBlank() }?.let { Regex(it) }
        val early = Regex("rc|dev|beta|alpha", RegexOption.IGNORE_CASE)
        val tag = JSONArray(answer.text).objects().map { it.text("name") }.firstOrNull {
            if (pattern != null) pattern.containsMatchIn(it) else !early.containsMatchIn(it) && it.any(Char::isDigit)
        } ?: throw NetProblem("The developer has no tag that fits.")
        return c.copy(upstream = tag, upstreamPage = "https://${e.host}/${e.repo}/-/tags")
    }

    /** One question to api.github.com, answered from the cache when GitHub says nothing changed. */
    private fun api(path: String, owner: String): String {
        val url = "https://${NetRules.API}/$path"
        val tokenOwner = NetRules.tokenOwnerFor(owner, tokens.owners())
        val token = tokenOwner?.let { tokens.read(it) }
        if (tokenOwner != null && token == null && tokenOwner.equals(owner, true)) {
            throw NetProblem("The saved token for $tokenOwner can no longer be opened. Type it in again in Settings.")
        }
        val own = tokenOwner.equals(owner, ignoreCase = true)
        val answer = ask(url, if (token == null) "" else tokenOwner.orEmpty(), token)
        // Another account's token may be refused where nobody at all would be let in.
        val last = if (token != null && !own && answer.first in setOf(401, 403)) ask(url, "", null) else answer
        return when (last.first) {
            200 -> last.second
            404 -> throw NotFound()
            401 -> throw NetProblem("GitHub refused the token for $tokenOwner. It may have run out; make a new one.")
            403 -> throw NetProblem("GitHub does not allow this token to read $path.".substringBefore("?"))
            else -> throw NetProblem("GitHub answered with error ${last.first}.")
        }
    }

    private fun ask(url: String, who: String, token: String?): Pair<Int, String> {
        pause[who]?.let { if (System.currentTimeMillis() < it) throw limitProblem(it, who) else pause.remove(who) }
        val file = File(cache, sha256("$who $url".toByteArray()))
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
        val answer = Http.get(url, JSON, token, saved?.text("etag").orEmpty())
        if (answer.limitLeft == 0 && answer.limitReset > System.currentTimeMillis()) pause[who] = answer.limitReset
        if (answer.code == 304 && saved != null) return 200 to saved.text("body")
        if (answer.code == 429 || (answer.code == 403 && (answer.limitLeft == 0 || answer.retryAfter > 0))) {
            val until = maxOf(answer.limitReset.takeIf { answer.limitLeft == 0 } ?: 0L, System.currentTimeMillis() + maxOf(60L, answer.retryAfter) * 1000L)
            pause[who] = until
            throw limitProblem(until, who)
        }
        if (answer.code == 200 && answer.etag.isNotBlank()) {
            runCatching { file.writeText(JSONObject().put("etag", answer.etag).put("body", answer.text).toString()) }
        }
        return answer.code to answer.text
    }

    private fun limitProblem(until: Long, who: String): NetProblem {
        val time = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(until + 59_000))
        val tip = if (who.isEmpty()) " A token in Settings raises the limit from 60 to 5000 an hour." else ""
        return NetProblem("GitHub's hourly limit is used up. Try again after $time.$tip")
    }

    /** The checksum the download of [asset] must have, or an error that says why there is none. */
    fun expectedHash(asset: Asset, assets: List<Asset>, owner: String): String {
        val list = Sums.listFor(assets, asset.name)
        val text = list?.let { l ->
            openAsset(l, owner) { c -> Http.limited(c.inputStream, 1024 * 1024).toString(Charsets.UTF_8) }
        }
        return when (val r = Sums.expected(asset, text)) {
            is Sums.Expected.Hash -> r.sha256
            is Sums.Expected.Refuse -> throw NetProblem(r.why)
        }
    }

    /** Opens a release file. Works for private repositories too; the token stays at the first hop. */
    fun <T> openAsset(asset: Asset, owner: String, use: (java.net.HttpURLConnection) -> T): T {
        if (NetRules.host(asset.url) != NetRules.API) throw NetProblem("The file's address is not GitHub's.")
        val token = NetRules.tokenOwnerFor(owner, tokens.owners())?.let { tokens.read(it) }
        return Http.open(asset.url, "application/octet-stream", token) { c ->
            when (val code = c.responseCode) {
                200 -> use(c)
                401, 403, 404 -> throw NetProblem("GitHub does not hand out this file (error $code). Check the token for $owner.")
                else -> throw NetProblem("The download failed with error $code.")
            }
        }
    }

    companion object {
        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
        fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }
}
