package gadgetlab.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecideTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)

    private fun release(tag: String, sha: String = a, published: String = "2026-12-06T10:00:00Z", file: String = "app-arm64-v8a.apk") =
        Release(tag, tag, "", "", published, listOf(Asset(file, "https://api.github.com/x", 10, "sha256:$sha")))

    private fun app(version: String, sha: String, updated: String = "2026-12-01T10:00:00Z", ours: Boolean = true) =
        Installed(version, 1, sha, Decide.millis(updated), ours)

    private val phone = Entry(id = "1", name = "Keys", repo = "dev/keys", build = "me/keys-Okabe", ours = "v0.6.8", platform = "Android", pkg = "x.y")
    private val pc = Entry(id = "2", name = "Tool", repo = "dev/tool", build = "me/tool-Okabe", ours = "v1.0", platform = "Windows")

    private fun check(upstream: String, vararg ours: Release, upstreamError: String = "", oursError: String = "") =
        Check(at = 1, upstream = upstream, ours = ours.toList(), upstreamError = upstreamError, oursError = oursError)

    private fun state(e: Entry, c: Check?, i: Installed? = null) = Decide.verdict(e, c, i).state

    @Test fun nothingKnownYet() = assertEquals(LabState.NOT_CHECKED, state(pc, null))

    @Test fun pcStates() {
        assertEquals(LabState.UP_TO_DATE, state(pc, check("v1.0", release("okabe-1.0-run1"))))
        assertEquals(LabState.READY, state(pc, check("v1.1", release("okabe-1.1-run1"))))
        assertEquals(LabState.NEED_BUILD, state(pc, check("v1.1", release("okabe-1.0-run1"))))
    }

    @Test fun aRebuildOfTheSameVersionIsNewOnceWeKnowWhichOneHeHas() {
        val first = check("v1.0", release("okabe-1.0-run1"))
        val noted = Decide.baseline(pc, first)
        assertEquals("okabe-1.0-run1", noted.have)
        assertEquals(LabState.UP_TO_DATE, state(noted, first))
        assertEquals(LabState.READY, state(noted, check("v1.0", release("okabe-1.0-run2"), release("okabe-1.0-run1"))))
    }

    @Test fun noBaselineForNewerBuildsAndPhoneApps() {
        assertEquals("", Decide.baseline(pc, check("v1.1", release("okabe-1.1-run1"))).have)
        assertEquals("", Decide.baseline(phone, check("v0.6.8", release("okabe-0.6.8-run3"))).have)
        assertEquals("", Decide.baseline(phone.copy(pkg = ""), check("v0.6.8", release("okabe-0.6.8-run3"))).have)
    }

    @Test fun phoneSameFile() =
        assertEquals(LabState.UP_TO_DATE, state(phone, check("v0.6.8", release("okabe-0.6.8-run3")), app("0.6.8", a)))

    @Test fun phoneOlderRunOfTheSameVersion() = assertEquals(
        LabState.READY,
        state(phone, check("v0.6.8", release("okabe-0.6.8-run3", a), release("okabe-0.6.8-run2", b)), app("0.6.8", b, "2026-12-20T00:00:00Z")),
    )

    @Test fun phoneOtherFileOfTheSameVersion() {
        val c = check("v0.6.8", release("okabe-0.6.8-run3", a))
        assertEquals(LabState.READY, state(phone, c, app("0.6.8", b, "2026-12-01T00:00:00Z")))
        assertEquals(LabState.UP_TO_DATE, state(phone, c, app("0.6.8", b, "2026-12-07T00:00:00Z")))
    }

    @Test fun phoneOlderAndNewerVersion() {
        val c = check("v0.6.9", release("okabe-0.6.9-run1", a))
        assertEquals(LabState.READY, state(phone, c, app("0.6.8", b)))
        assertEquals(LabState.UP_TO_DATE, state(phone, c, app("0.7.0", b)))
    }

    @Test fun phoneAppSignedBySomebodyElse() {
        val v = Decide.verdict(phone, check("v0.6.8", release("okabe-0.6.8-run3")), app("0.6.7", b, ours = false))
        assertEquals(LabState.UP_TO_DATE, v.state)
        assertTrue(v.notes.any { it.contains("not our build") })
    }

    @Test fun ourBuildNewerThanTheirRelease() {
        val ditto = pc.copy(ours = "3.25.113.0", built = "3.25.146 (newer than their last release)")
        assertEquals(LabState.UP_TO_DATE, state(ditto.copy(have = "okabe-3.25.146-run2"), check("3.25.113.0", release("okabe-3.25.146-run2"))))
        assertEquals(LabState.UP_TO_DATE, state(ditto, check("3.25.120.0")))
        assertEquals(LabState.NEED_BUILD, state(ditto, check("3.26.0")))
    }

    @Test fun commits() {
        val e = Entry(id = "3", name = "Board", repo = "dev/board", kind = "commit", ours = "f2d25da0", platform = "Obsidian")
        assertEquals(LabState.UP_TO_DATE, state(e, check("f2d25da0")))
        assertEquals(LabState.NEED_BUILD, state(e, check("aaaaaaaa")))
    }

    @Test fun failures() {
        assertEquals(LabState.COULD_NOT_CHECK, state(pc, check("", release("okabe-1.0-run1"), upstreamError = "x")))
        assertEquals(LabState.COULD_NOT_CHECK, state(pc, check("v1.0", oursError = "x")))
        assertEquals(LabState.NEED_BUILD, state(pc, check("v1.1", oursError = "x")))
        assertEquals(LabState.READY, state(pc, check("", release("okabe-1.1-run1"), upstreamError = "x")))
    }

    @Test fun aFailedLookKeepsTheOldAnswer() {
        val old = check("v1.1", release("okabe-1.0-run1"))
        val merged = Checks.merge(old, Check(at = 2, upstreamError = "limit", oursError = "limit"))
        assertEquals("v1.1", merged.upstream)
        assertEquals(1, merged.ours.size)
        assertEquals(2L, merged.at)
        assertEquals(LabState.NEED_BUILD, state(pc, merged))
    }

    @Test fun newsIsToldOnlyForTheTwoStatesThatMatter() {
        val c = check("v1.0", release("okabe-1.0-run1"))
        assertNull(Decide.newsKey(Decide.verdict(pc, c, null), pc, c))
        val d = check("v1.1", release("okabe-1.0-run1"))
        assertEquals("build:v1.1", Decide.newsKey(Decide.verdict(pc, d, null), pc, d))
    }
}
