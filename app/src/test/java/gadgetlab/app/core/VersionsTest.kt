package gadgetlab.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    private fun same(a: String, b: String) = assertEquals("$a = $b", 0, Versions.compare(a, b))
    private fun newer(a: String, b: String) {
        assertTrue("$a > $b", Versions.newer(a, b))
        assertFalse("$b < $a", Versions.newer(b, a))
    }

    @Test fun readsTheTagsWeReallyHave() {
        same("VeraCrypt_1.26.31", "okabe-1.26.31-run2")
        same("release/v2.9.3", "2.9.3")
        same("release-5.3.1", "v5.3.1")
        same("okabe-0.6.8-run3", "v0.6.8")
        same("okabe-0.1.30-22-run1", "0.1.30-22-ge9f169b2b-okabe")
        same("okabe-4.6.0-10-ga3cb412-run6", "4.6.0")
        same("okabe-2.3.1.0-look1", "v2.3.1.0")
        same("13.6.0.r1097.c598c80c", "v13.6.0")
        same("2.0.2-okabe", "v2.0.2")
        same("tutturu-1.2", "1.2.0")
    }

    @Test fun ordersNumbersNotText() {
        newer("v0.10.0", "v0.9.9")
        newer("3.25.146", "3.25.113.0")
        newer("1.2.0.1", "1.2")
        newer("2", "v1.9")
    }

    @Test fun earlyVersionsComeBeforeTheFinishedOne() {
        newer("1.2.0", "1.2.0-rc1")
        newer("1.2.0-rc2", "1.2.0-rc1")
        newer("1.2.0-rc1", "1.2.0-beta4")
        newer("1.2.0-b2", "1.2.0-alpha9")
        same("1.2.0-arm64", "1.2.0")
    }

    @Test fun withoutNumbersAnyDifferenceCounts() {
        assertNull(Versions.compare("nightly", "1.0"))
        assertTrue(Versions.newer("stable", "nightly"))
        assertFalse(Versions.newer("okabe-nightly", "Nightly"))
        assertFalse(Versions.newer("", "1.0"))
    }

    @Test fun commitsMatchByTheirStart() {
        assertTrue(Versions.sameCommit("f2d25da0", "F2D25DA0aabbccdd"))
        assertFalse(Versions.sameCommit("f2d25da0", "f23d0a9a"))
        assertFalse(Versions.sameCommit("f2", "f2d25da0"))
    }
}
