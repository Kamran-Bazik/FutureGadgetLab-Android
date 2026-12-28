package gadgetlab.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTest {
    private val fakeToken = "github_pat_" + "z".repeat(30)

    private val tracker = """{
      "_help": "text",
      "apps": [
        {"name": "Tool", "repo": "dev/tool", "ours": "v1.0", "updates": "off", "platform": "Windows", "note": "Tool.md",
         "build": "me/tool-Okabe", "zip": "portable\\.zip$", "exe": ["Tool-Okabe.exe", "Tool.exe"]},
        {"name": "Player", "repo": "group/player", "kind": "gitlab-tags", "host": "code.example.org", "ours": "3.0", "platform": "Windows", "note": "P.md"},
        {"name": "Keys", "repo": "dev/keys", "ours": "v0.6.8", "platform": "Android", "note": "K.md", "future": {"a": [1, null]}}
      ]}"""

    private val obtainium = """{
      "schemaVersion": 2,
      "apps": [
        {"id": "org.dev.keys", "url": "https://github.com/dev/keys", "name": "Keys", "installedVersion": "v0.6.7", "latestVersion": "v0.6.8",
         "additionalSettings": "{\"trackOnly\":false,\"apkFilterRegEx\":\"arm64\",\"includePrereleases\":true,\"appName\":\"\",\"about\":\"nice\"}",
         "categories": [], "overrideSource": null},
        {"id": "123", "url": "https://github.com/dev/pcthing", "name": "pcthing", "installedVersion": null, "latestVersion": "2.0",
         "additionalSettings": "{\"trackOnly\":true,\"appName\":\"PC Thing\"}", "categories": ["PC-Tracking-only"]},
        {"id": "org.lab", "url": "https://gitlab.com/group/sub/app", "name": "Labbed", "latestVersion": "1", "additionalSettings": "{}", "categories": []},
        {"id": "org.droid", "url": "https://f-droid.org/packages/org.droid", "name": "Droid", "additionalSettings": "{}", "categories": []},
        {"id": "org.ours", "url": "https://github.com/me/thing-Okabe", "name": "Ours", "latestVersion": "okabe-1.0-run1", "additionalSettings": "{}"}
      ],
      "settings": {"github-creds": "$fakeToken"}}"""

    private var counter = 0
    private fun id() = "id${++counter}"
    private fun listFrom(text: String): List<Entry> {
        val plan = Merge.plan(emptyList(), Importer.read(text), Merge.Mode.MERGE)
        return Merge.apply(emptyList(), plan, emptySet(), ::id)
    }

    @Test fun readsTheWindowsList() {
        val got = Importer.read("\uFEFF$tracker")
        assertEquals(Imported.Source.TRACKER, got.source)
        assertEquals(listOf("Tool", "Player", "Keys"), got.entries.map { it.name })
        assertEquals(listOf("Tool-Okabe.exe", "Tool.exe"), got.entries[0].exe)
        assertEquals("code.example.org", got.entries[1].host)
        assertTrue(got.leftOut.isEmpty())
    }

    @Test fun exportAndImportGiveTheSameList() {
        val list = listFrom(tracker).map { it.copy(apk = "x\\.apk$", pkg = "a.b.c", tag = "^okabe-", upstreamTag = "^v", have = "t") }
        val text = ListFile.export(list, "2026-12-27T16:30:00+05:00", "1.0.0")
        val back = Importer.read(text)
        assertEquals(Imported.Source.OWN, back.source)
        assertEquals(list.map { it.copy(id = "") }, back.entries)
        assertTrue(Merge.plan(list, back, Merge.Mode.REPLACE).all { it.what == Merge.What.SAME })
        assertFalse(text.contains("\"id\""))
    }

    @Test fun ownFileKeepsIds() {
        val list = listFrom(tracker)
        assertEquals(list, ListFile.load(ListFile.save(list)))
    }

    @Test fun exportNeverHoldsAToken() {
        val list = listFrom(
            """{"apps": [{"name": "A", "repo": "a/b", "ours": "1", "note": "my $fakeToken", "token": "$fakeToken", "github-creds": "abc"}]}""",
        )
        val text = ListFile.export(list, "now", "1.0.0")
        assertFalse(Secrets.contains(text))
        assertFalse(text.contains("abc"))
        assertFalse(text.contains("\"token\""))
    }

    @Test fun readsObtainium() {
        val got = Importer.read(obtainium)
        assertEquals(Imported.Source.OBTAINIUM, got.source)
        val byName = got.entries.associateBy { it.name }
        val keys = byName.getValue("Keys")
        assertEquals(listOf("dev/keys", "v0.6.7", "Android", "arm64", "org.dev.keys", "nice"), listOf(keys.repo, keys.ours, keys.platform, keys.apk, keys.pkg, keys.note))
        val pc = byName.getValue("PC Thing")
        assertEquals(listOf("Windows", "2.0", ""), listOf(pc.platform, pc.ours, pc.pkg))
        val lab = byName.getValue("Labbed")
        assertEquals(listOf("gitlab-tags", "gitlab.com", "group/sub/app"), listOf(lab.kind, lab.host, lab.repo))
        assertEquals(listOf("", "me/thing-Okabe"), listOf(byName.getValue("Ours").repo, byName.getValue("Ours").build))
        assertEquals(1, got.leftOut.size)
        assertTrue(got.leftOut[0].startsWith("Droid"))
        assertEquals(listOf("Keys: include pre-releases"), got.notes)
        assertFalse(got.toString().contains(fakeToken))
    }

    @Test fun obtainiumOnlyFillsGaps() {
        val phone = listFrom(tracker)
        val plan = Merge.plan(phone, Importer.read(obtainium), Merge.Mode.MERGE)
        val keys = plan.single { it.name == "Keys" }
        assertEquals(Merge.What.CHANGED, keys.what)
        assertEquals("v0.6.8", keys.new?.ours)
        assertEquals("K.md", keys.new?.note)
        assertEquals("org.dev.keys", keys.new?.pkg)
    }

    @Test fun mergeKeepsWhatTheFileDoesNotSay() {
        val phone = listFrom(tracker).map { if (it.name == "Tool") it.copy(have = "okabe-1.0-run1", tag = "^okabe-") else it }
        val newer = """{"apps": [{"name": "Tool", "repo": "DEV/tool", "ours": "v1.1", "build": "me/tool-Okabe"}, {"name": "Fresh", "repo": "dev/fresh", "ours": "1"}]}"""
        val plan = Merge.plan(phone, Importer.read(newer), Merge.Mode.MERGE)
        assertEquals(listOf(Merge.What.NEW, Merge.What.CHANGED, Merge.What.KEPT, Merge.What.KEPT), plan.map { it.what })
        val list = Merge.apply(phone, plan, emptySet(), ::id)
        val tool = list.single { it.name == "Tool" }
        assertEquals(listOf("v1.1", "okabe-1.0-run1", "^okabe-"), listOf(tool.ours, tool.have, tool.tag))
        assertEquals(phone.single { it.name == "Tool" }.id, tool.id)
        assertEquals(4, list.size)
    }

    @Test fun replaceRemovesButOnlyWhatIsTicked() {
        val phone = listFrom(tracker)
        val file = Importer.read("""{"apps": [{"name": "Tool", "repo": "dev/tool", "ours": "v1.1", "build": "me/tool-Okabe"}]}""")
        val plan = Merge.plan(phone, file, Merge.Mode.REPLACE)
        assertEquals(1, Merge.apply(phone, plan, emptySet(), ::id).size)
        val player = plan.indexOfFirst { it.name == "Player" }
        assertEquals(setOf("Tool", "Player"), Merge.apply(phone, plan, setOf(player), ::id).map { it.name }.toSet())
        val everything = plan.indices.toSet()
        assertEquals(phone, Merge.apply(phone, plan, everything, ::id))
    }

    @Test fun twoProgramsOfOneDeveloperStayTwo() {
        val list = listFrom(
            """{"apps": [
              {"name": "Duo (PC + phone)", "repo": "dev/duo", "ours": "2", "build": "me/Duo_PC-Okabe"},
              {"name": "Duo Companion", "repo": "dev/duo", "ours": "2", "build": "me/Duo-android-Okabe"}]}""",
        )
        assertEquals(2, list.size)
        val again = Importer.read("""{"apps": [{"name": "Duo (PC + phone)", "repo": "dev/duo", "ours": "3", "build": "me/Duo_PC-Okabe"}]}""")
        val after = Merge.apply(list, Merge.plan(list, again, Merge.Mode.MERGE), emptySet(), ::id)
        assertEquals(listOf("3", "2"), after.map { it.ours })
    }

    @Test fun badEntriesAreNamed() {
        val got = Importer.read(
            """{"apps": [{"name": "", "repo": "a/b"}, {"name": "X", "repo": "no slash"}, {"name": "Y", "repo": "a/b"}, {"name": "y", "repo": "A/b"}]}""",
        )
        assertEquals(listOf("Y"), got.entries.map { it.name })
        assertEquals(3, got.leftOut.size)
    }

    @Test fun otherFilesAreRefused() {
        for (text in listOf("", "hello", "{}", """{"apps": []}""", """{"apps": [{"x": 1}]}""", """{"format": "future-gadget-lab", "version": 2, "apps": []}""")) {
            assertThrows(text, ImportProblem::class.java) { Importer.read(text) }
        }
    }

    @Test fun checksSurviveSaving() {
        val release = Release("okabe-1", "One", "notes", "https://github.com/a/b", "2026-12-06T10:00:00Z", listOf(Asset("a.apk", "u", 5, "sha256:x")))
        val checks = mapOf("1" to Check(at = 7, upstream = "v1", upstreamError = "e", ours = listOf(release)))
        assertEquals(checks, ChecksFile.load(ChecksFile.save(checks)))
    }

    @Test fun fileName() = assertEquals("FutureGadgetLab_2026-12-27_1630.json", ListFile.fileName("2026-12-27_1630"))
}
