package gadgetlab.app.core

import java.net.URI

/** Which addresses the app may talk to, and when the token may go along. */
object NetRules {
    const val API = "api.github.com"

    private fun parse(url: String): URI? = runCatching { URI(url) }.getOrNull()
        ?.takeIf { it.scheme.equals("https", true) && it.host != null && it.userInfo == null && (it.port == -1 || it.port == 443) }

    fun host(url: String): String = parse(url)?.host?.lowercase().orEmpty()

    /** GitHub only, plus the GitLab servers the user switched on ([gitLab]). Always https. */
    fun allowed(url: String, gitLab: Set<String> = emptySet()): Boolean {
        val h = host(url)
        if (h.isEmpty()) return false
        return h == API || h == "github.com" || h.endsWith(".githubusercontent.com") || h in gitLab
    }

    /** The Authorization header exists for api.github.com only; every other host gets none. */
    fun authorization(url: String, token: String?): String? =
        if (!token.isNullOrBlank() && host(url) == API) "Bearer $token" else null

    /** Where a redirect leads, or null when the address is broken. */
    fun redirect(from: String, location: String?): String? =
        location?.takeIf { it.isNotBlank() }?.let { runCatching { URI(from).resolve(it).toString() }.getOrNull() }

    /** Links the app opens in the browser. */
    fun safeLink(url: String): Boolean = parse(url) != null

    /**
     * Fine-grained tokens belong to one account. The token of [owner] is best; any other
     * still helps with public repositories, because it lifts the hourly limit.
     */
    fun tokenOwnerFor(owner: String, owners: Collection<String>): String? =
        owners.firstOrNull { it.equals(owner, ignoreCase = true) } ?: owners.minOrNull()
}

/** Finds and removes anything that looks like a GitHub or GitLab token. */
object Secrets {
    private val token = Regex("""(github_pat_|gh[pousr]_|glpat-)[A-Za-z0-9_\-]{10,}""")
    private val secretName = Regex("""token|secret|password|passwd|credential|creds|authorization|(^|[_-])(pat|key)$""", RegexOption.IGNORE_CASE)
    private val fineGrained = Regex("""github_pat_[A-Za-z0-9_]{20,}""")

    fun secretField(name: String): Boolean = secretName.containsMatchIn(name)
    fun scrub(text: String): String = token.replace(text, "[token removed]")
    fun contains(text: String): Boolean = token.containsMatchIn(text)
    fun isFineGrained(text: String): Boolean = fineGrained.matches(text)
}
