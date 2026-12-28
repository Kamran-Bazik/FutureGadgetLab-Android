package gadgetlab.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    // Made up, so that no real token is ever in the code.
    private val token = "github_pat_" + "x".repeat(30)

    @Test fun tokenGoesToTheApiOnly() {
        assertEquals("Bearer $token", NetRules.authorization("https://api.github.com/repos/a/b", token))
        assertEquals("Bearer $token", NetRules.authorization("https://API.github.com/repos/a/b", token))
        for (url in listOf(
            "http://api.github.com/x", "https://github.com/a/b", "https://api.github.com.evil.example/x",
            "https://release-assets.githubusercontent.com/x", "https://api.github.com:8443/x",
            "https://api.github.com@evil.example/x", "https://user@api.github.com/x", "https://code.videolan.org/x", "nonsense",
        )) assertNull(url, NetRules.authorization(url, token))
        assertNull(NetRules.authorization("https://api.github.com/x", ""))
        assertNull(NetRules.authorization("https://api.github.com/x", null))
    }

    @Test fun redirectOfADownloadLosesTheToken() {
        val next = NetRules.redirect("https://api.github.com/repos/a/b/releases/assets/1", "https://release-assets.githubusercontent.com/f?sig=1")!!
        assertTrue(NetRules.allowed(next))
        assertNull(NetRules.authorization(next, token))
    }

    @Test fun redirectInsideTheApiKeepsIt() {
        val next = NetRules.redirect("https://api.github.com/repos/a/b/releases", "/repositories/5/releases")!!
        assertEquals("https://api.github.com/repositories/5/releases", next)
        assertEquals("Bearer $token", NetRules.authorization(next, token))
    }

    @Test fun onlyKnownHosts() {
        assertTrue(NetRules.allowed("https://api.github.com/x"))
        assertTrue(NetRules.allowed("https://objects.githubusercontent.com/x"))
        assertFalse(NetRules.allowed("https://evilgithubusercontent.com/x"))
        assertFalse(NetRules.allowed("http://github.com/x"))
        assertFalse(NetRules.allowed("https://code.videolan.org/x"))
        assertTrue(NetRules.allowed("https://code.videolan.org/x", setOf("code.videolan.org")))
        assertNull(NetRules.redirect("https://github.com/x", null))
    }

    @Test fun theOwnersTokenFirst() {
        assertEquals("Bob", NetRules.tokenOwnerFor("bob", listOf("Alice", "Bob")))
        assertEquals("Alice", NetRules.tokenOwnerFor("carol", listOf("Bob", "Alice")))
        assertNull(NetRules.tokenOwnerFor("bob", emptyList()))
    }

    @Test fun checksumFiles() {
        val h = "0123456789abcdef".repeat(4)
        val sums = Sums.parse("\uFEFF${h.uppercase()}  app.apk\r\n$h *dir/b.zip\nnot a line\n")
        assertEquals(mapOf("app.apk" to h, "b.zip" to h), sums)
    }

    @Test fun theHashADownloadMustHave() {
        val h = "a".repeat(64)
        val other = "b".repeat(64)
        fun asset(digest: String) = Asset("app.apk", "", 1, digest)
        assertEquals(Sums.Expected.Hash(h), Sums.expected(asset("sha256:$h"), null))
        assertEquals(Sums.Expected.Hash(h), Sums.expected(asset(""), "$h  app.apk"))
        assertEquals(Sums.Expected.Hash(h), Sums.expected(asset(""), h))
        assertEquals(Sums.Expected.Hash(h), Sums.expected(asset("sha256:$h"), "$h  app.apk"))
        assertTrue(Sums.expected(asset("sha256:$h"), "$other  app.apk") is Sums.Expected.Refuse)
        assertTrue(Sums.expected(asset(""), null) is Sums.Expected.Refuse)
        assertTrue(Sums.expected(asset("md5:$h"), "$h  else.apk") is Sums.Expected.Refuse)
    }

    @Test fun picksOneApk() {
        fun assets(vararg n: String) = n.map { Asset(it, "", 1, "") }
        assertEquals("a-arm64-v8a.apk", Pick.apk(assets("a-x86.apk", "a-arm64-v8a.apk", "SHA256SUMS.txt"), "").asset?.name)
        assertEquals("a.apk", Pick.apk(assets("a.apk", "a.zip"), "").asset?.name)
        assertEquals("a-en.apk", Pick.apk(assets("a-en.apk", "a-de.apk"), "en\\.apk$").asset?.name)
        assertNull(Pick.apk(assets("a-en.apk", "a-de.apk"), "").asset)
        assertNull(Pick.apk(assets("a.zip"), "").asset)
        assertNull(Pick.apk(assets("a.apk"), "(").asset)
    }

    @Test fun repositoryNames() {
        assertEquals("a/b", Repos.gitHub("https://github.com/a/b/releases/tag/v1"))
        assertEquals("a/b", Repos.gitHub(" a/b.git "))
        assertNull(Repos.gitHub("https://example.org/a/b"))
        assertNull(Repos.gitHub("a"))
        assertNull(Repos.gitHub("a/.."))
        assertNull(Repos.gitHub("a/b c"))
    }

    @Test fun findsTokens() {
        assertTrue(Secrets.isFineGrained(token))
        assertFalse(Secrets.isFineGrained("ghp_" + "x".repeat(36)))
        assertEquals("x [token removed] y", Secrets.scrub("x $token y"))
        assertTrue(Secrets.secretField("github-creds"))
        assertFalse(Secrets.secretField("description"))
    }
}
