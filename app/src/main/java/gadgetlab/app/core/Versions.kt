package gadgetlab.app.core

/** Reads version numbers out of release tags such as "v1.2", "release-5.3.1" or "okabe-0.6.8-run3". */
object Versions {
    private val dotted = Regex("""\d+(?:\.\d+)+""")
    private val single = Regex("""\d+""")
    private val ourPrefix = Regex("""^(okabe|tutturu)-""", RegexOption.IGNORE_CASE)
    private val early = Regex("""^[-_. ]?(alpha|beta|rc|dev|preview|pre|[ab](?=\d))[-_. ]?(\d*)""", RegexOption.IGNORE_CASE)

    data class Version(val parts: List<Long>, val stage: Int, val stageNumber: Long)

    private const val FINISHED = 100

    fun clean(tag: String): String = tag.trim().replace(ourPrefix, "")

    fun parse(tag: String): Version? {
        val text = clean(tag)
        val match = dotted.find(text) ?: single.find(text) ?: return null
        val parts = match.value.split('.').map { it.toLongOrNull() ?: Long.MAX_VALUE }
        val suffix = early.find(text.substring(match.range.last + 1))
        val stage = when (suffix?.groupValues?.get(1)?.lowercase()) {
            null -> FINISHED
            "dev" -> 0
            "pre", "preview" -> 1
            "alpha", "a" -> 2
            "beta", "b" -> 3
            else -> 4
        }
        return Version(parts, stage, suffix?.groupValues?.get(2)?.toLongOrNull() ?: 0L)
    }

    /** Negative, zero or positive as usual; null when one of the two holds no number. */
    fun compare(a: String, b: String): Int? {
        val x = parse(a) ?: return null
        val y = parse(b) ?: return null
        for (i in 0 until maxOf(x.parts.size, y.parts.size)) {
            val c = (x.parts.getOrNull(i) ?: 0L).compareTo(y.parts.getOrNull(i) ?: 0L)
            if (c != 0) return c
        }
        val c = x.stage.compareTo(y.stage)
        return if (c != 0) c else x.stageNumber.compareTo(y.stageNumber)
    }

    /** True when [a] is newer than [b]. Without numbers to compare, any difference counts as newer. */
    fun newer(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        return compare(a, b)?.let { it > 0 } ?: !clean(a).equals(clean(b), ignoreCase = true)
    }

    fun sameCommit(a: String, b: String): Boolean {
        val x = a.trim().lowercase()
        val y = b.trim().lowercase()
        if (minOf(x.length, y.length) < 7) return x == y
        return x.startsWith(y) || y.startsWith(x)
    }

    /** The tag without its prefix, for showing: "okabe-0.6.8-run3" becomes "0.6.8-run3". */
    fun shown(tag: String): String = clean(tag).ifBlank { "?" }
}
