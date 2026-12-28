package gadgetlab.app.core

/** SHA256SUMS files: "hash  name" lines, as sha256sum writes them. */
object Sums {
    private val hash = Regex("[0-9a-fA-F]{64}")
    private val line = Regex("""^\\?([0-9a-fA-F]{64})(?:\s+\*?(.+))?$""")

    fun isSha256(text: String): Boolean = hash.matches(text)

    fun parse(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (raw in text.removePrefix("\uFEFF").lines()) {
            val m = line.find(raw.trim()) ?: continue
            val name = m.groupValues[2].trim().replace('\\', '/').substringAfterLast('/')
            out[name] = m.groupValues[1].lowercase()
        }
        return out
    }

    /** The release file that lists the checksums for [assetName], if there is one. */
    fun listFor(assets: List<Asset>, assetName: String): Asset? =
        assets.firstOrNull { it.name.equals("$assetName.sha256", true) }
            ?: assets.firstOrNull { isList(it.name) }

    fun isList(name: String): Boolean {
        val n = name.lowercase()
        return n == "sha256sums" || n == "sha256sums.txt" || n == "checksums.txt" || n.endsWith(".sha256")
    }

    sealed interface Expected {
        data class Hash(val sha256: String) : Expected
        data class Refuse(val why: String) : Expected
    }

    /**
     * The hash a download must have. Takes GitHub's own digest and the SHA256SUMS entry;
     * refuses when there is none, and when the two disagree.
     */
    fun expected(asset: Asset, sumsText: String?): Expected {
        val stated = asset.sha256
        val sums = sumsText?.let(::parse).orEmpty()
        val listed = sums[asset.name] ?: sums[""].orEmpty()
        return when {
            stated.isBlank() && listed.isBlank() ->
                Expected.Refuse("The release states no SHA-256 for this file, so it cannot be checked.")
            stated.isNotBlank() && listed.isNotBlank() && stated != listed ->
                Expected.Refuse("GitHub's SHA-256 and the one in the release's checksum file are different.")
            else -> Expected.Hash(stated.ifBlank { listed })
        }
    }
}

object Pick {
    data class Result(val asset: Asset?, val problem: String)

    /** The one APK of a release this phone (arm64) should get. */
    fun apk(assets: List<Asset>, pattern: String): Result {
        var found = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (found.isEmpty()) return Result(null, "This release has no APK.")
        if (pattern.isNotBlank()) {
            val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                ?: return Result(null, "The APK pattern is not a valid regular expression.")
            found = found.filter { regex.containsMatchIn(it.name) }
            if (found.isEmpty()) return Result(null, "No APK of this release matches the APK pattern.")
        }
        if (found.size > 1) {
            val arm = found.filter { it.name.contains("arm64", true) || it.name.contains("aarch64", true) }
            if (arm.isNotEmpty()) found = arm
        }
        if (found.size > 1) {
            val universal = found.filter { it.name.contains("universal", true) }
            if (universal.isNotEmpty()) found = universal
        }
        return if (found.size == 1) Result(found[0], "")
        else Result(null, "Several APKs fit (${found.joinToString { it.name }}). Set an APK pattern for this program.")
    }

    /** All files worth offering, with the ones that fit the entry's patterns first. */
    fun files(e: Entry, assets: List<Asset>): List<Asset> {
        val patterns = listOf(e.apk, e.zip).filter { it.isNotBlank() }
            .mapNotNull { runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() }
        return assets.filterNot { Sums.isList(it.name) }
            .sortedBy { a -> if (patterns.any { it.containsMatchIn(a.name) }) 0 else 1 }
    }
}
