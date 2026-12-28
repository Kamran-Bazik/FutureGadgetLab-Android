package gadgetlab.app.data

import gadgetlab.app.core.NetRules
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A failure with a message that can be shown as it is. Never contains a token. */
class NetProblem(message: String) : IOException(message)

class Answer(val code: Int, val etag: String, val limitLeft: Int?, val limitReset: Long, val retryAfter: Long, val body: ByteArray) {
    val text: String get() = body.toString(Charsets.UTF_8)
}

/** Plain HTTPS with redirects followed by hand, so that every hop is checked and the token stays with GitHub's API. */
object Http {
    private const val MAX_JSON = 12 * 1024 * 1024
    private const val HOPS = 6

    fun <T> open(
        url: String,
        accept: String,
        token: String? = null,
        etag: String = "",
        gitLab: Set<String> = emptySet(),
        use: (HttpURLConnection) -> T,
    ): T {
        var here = url
        for (hop in 0 until HOPS) {
            if (!NetRules.allowed(here, gitLab)) {
                throw NetProblem("The address leads to ${NetRules.host(here).ifBlank { "an unknown place" }}, which this app does not talk to.")
            }
            val c = URL(here).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 20_000
                c.readTimeout = 60_000
                c.useCaches = false
                c.setRequestProperty("Accept", accept)
                c.setRequestProperty("User-Agent", "FutureGadgetLab-Android")
                if (NetRules.host(here) == NetRules.API) c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                NetRules.authorization(here, token)?.let { c.setRequestProperty("Authorization", it) }
                if (etag.isNotBlank() && hop == 0) c.setRequestProperty("If-None-Match", etag)
                val code = c.responseCode
                if (code !in REDIRECTS) return use(c)
                here = NetRules.redirect(here, c.getHeaderField("Location")) ?: throw NetProblem("Broken redirect.")
            } finally {
                c.disconnect()
            }
        }
        throw NetProblem("Too many redirects.")
    }

    private val REDIRECTS = setOf(301, 302, 303, 307, 308)

    fun get(url: String, accept: String, token: String?, etag: String, gitLab: Set<String> = emptySet()): Answer =
        open(url, accept, token, etag, gitLab) { c ->
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else if (code == 304) null else c.inputStream
            Answer(
                code = code,
                etag = c.getHeaderField("ETag").orEmpty(),
                limitLeft = c.getHeaderField("x-ratelimit-remaining")?.toIntOrNull(),
                limitReset = (c.getHeaderField("x-ratelimit-reset")?.toLongOrNull() ?: 0L) * 1000L,
                retryAfter = c.getHeaderField("Retry-After")?.toLongOrNull() ?: 0L,
                body = stream?.use { limited(it, MAX_JSON) } ?: ByteArray(0),
            )
        }

    fun limited(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) throw NetProblem("The answer is too large.")
            out.write(buffer, 0, n)
        }
    }
}
