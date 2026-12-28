package gadgetlab.app.core

import org.json.JSONArray
import org.json.JSONObject

/** Text of a field; "" for a missing field and for JSON null (Android's optString says "null"). */
fun JSONObject.text(key: String): String {
    val v = opt(key)
    return if (v == null || v == JSONObject.NULL) "" else v.toString()
}

fun JSONObject.keyList(): List<String> = keys().asSequence().toList()

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONArray.texts(): List<String> =
    (0 until length()).mapNotNull { i -> opt(i)?.takeIf { it != JSONObject.NULL }?.toString() }

object EntryJson {
    private val known = setOf(
        "id", "name", "repo", "kind", "host", "ours", "built", "updates", "platform", "note",
        "build", "zip", "exe", "apk", "package", "tag", "upstreamTag", "have",
    )

    fun read(o: JSONObject): Entry {
        val exe = o.opt("exe")
        return Entry(
            id = o.text("id"),
            name = o.text("name").trim(),
            repo = o.text("repo").trim(),
            kind = o.text("kind").trim(),
            host = o.text("host").trim(),
            ours = o.text("ours").trim(),
            built = o.text("built").trim(),
            updates = o.text("updates"),
            platform = o.text("platform").trim(),
            note = o.text("note"),
            build = o.text("build").trim(),
            zip = o.text("zip"),
            exe = when (exe) {
                is JSONArray -> exe.texts()
                is String -> listOf(exe)
                else -> emptyList()
            },
            apk = o.text("apk"),
            pkg = o.text("package").trim(),
            tag = o.text("tag"),
            upstreamTag = o.text("upstreamTag"),
            have = o.text("have"),
            extra = o.keyList().filter { it !in known && !Secrets.secretField(it) }.sorted()
                .associateWith { wrap(o.get(it)) },
        )
    }

    /** One value as JSON text, kept inside an array so that any type can be read back. */
    private fun wrap(value: Any): String = JSONArray().put(value).toString()

    fun write(e: Entry, withId: Boolean): JSONObject {
        val o = JSONObject()
        if (withId) o.put("id", e.id)
        // The Windows program needs these three, so they are always there.
        o.put("name", e.name)
        o.put("repo", e.repo)
        fun add(key: String, value: String) { if (value.isNotEmpty()) o.put(key, value) }
        add("kind", e.kind)
        add("host", e.host)
        o.put("ours", e.ours)
        add("built", e.built)
        add("updates", e.updates)
        add("platform", e.platform)
        add("note", e.note)
        add("build", e.build)
        add("zip", e.zip)
        if (e.exe.isNotEmpty()) o.put("exe", JSONArray(e.exe))
        add("apk", e.apk)
        add("package", e.pkg)
        add("tag", e.tag)
        add("upstreamTag", e.upstreamTag)
        add("have", e.have)
        for ((key, value) in e.extra) o.put(key, JSONArray(value).get(0))
        return o
    }
}

object ListFile {
    const val FORMAT = "future-gadget-lab"
    const val VERSION = 1

    /** The export file. Holds the list and nothing else; never a token. */
    fun export(entries: List<Entry>, exportedAt: String, appVersion: String): String {
        val o = JSONObject()
        o.put("format", FORMAT)
        o.put("version", VERSION)
        o.put("exportedAt", exportedAt)
        o.put("app", "Future Gadget Lab for Android $appVersion")
        o.put("_help", "The list of programs only. GitHub tokens are never part of this file.")
        val list = JSONArray()
        entries.forEach { list.put(EntryJson.write(it, withId = false)) }
        o.put("apps", list)
        return Secrets.scrub(o.toString(2))
    }

    /** The app's own private copy, with the ids. */
    fun save(entries: List<Entry>): String {
        val list = JSONArray()
        entries.forEach { list.put(EntryJson.write(it, withId = true)) }
        return JSONObject().put("apps", list).toString()
    }

    fun load(text: String): List<Entry> =
        JSONObject(text).getJSONArray("apps").objects().map(EntryJson::read)

    /** FutureGadgetLab_2026-12-27_1630.json; [stamp] is "2026-12-27_1630". */
    fun fileName(stamp: String): String = "FutureGadgetLab_$stamp.json"
}

object ChecksFile {
    private const val NOTES_LIMIT = 8000

    private fun short(text: String): String =
        if (text.length > NOTES_LIMIT) text.take(NOTES_LIMIT) + "\n[...]" else text

    fun release(o: JSONObject): Release = Release(
        tag = o.text("tag_name"),
        title = o.text("name"),
        notes = short(o.text("body")),
        page = o.text("html_url"),
        published = o.text("published_at"),
        assets = (o.optJSONArray("assets") ?: JSONArray()).objects().map {
            Asset(it.text("name"), it.text("url"), it.optLong("size", 0L), it.text("digest"))
        },
    )

    private fun write(r: Release): JSONObject {
        val assets = JSONArray()
        r.assets.forEach {
            assets.put(JSONObject().put("name", it.name).put("url", it.url).put("size", it.size).put("digest", it.digest))
        }
        return JSONObject().put("tag_name", r.tag).put("name", r.title).put("body", r.notes)
            .put("html_url", r.page).put("published_at", r.published).put("assets", assets)
    }

    fun save(checks: Map<String, Check>): String {
        val o = JSONObject()
        for ((id, c) in checks) {
            val ours = JSONArray()
            c.ours.forEach { ours.put(write(it)) }
            o.put(
                id,
                JSONObject().put("at", c.at).put("upstream", c.upstream).put("upstreamPage", c.upstreamPage)
                    .put("upstreamNotes", c.upstreamNotes).put("upstreamDate", c.upstreamDate)
                    .put("upstreamError", c.upstreamError).put("ours", ours).put("oursError", c.oursError),
            )
        }
        return o.toString()
    }

    fun load(text: String): Map<String, Check> {
        val o = JSONObject(text)
        return o.keyList().mapNotNull { id ->
            val c = o.optJSONObject(id) ?: return@mapNotNull null
            id to Check(
                at = c.optLong("at", 0L),
                upstream = c.text("upstream"),
                upstreamPage = c.text("upstreamPage"),
                upstreamNotes = short(c.text("upstreamNotes")),
                upstreamDate = c.text("upstreamDate"),
                upstreamError = c.text("upstreamError"),
                ours = (c.optJSONArray("ours") ?: JSONArray()).objects().map(::release),
                oursError = c.text("oursError"),
            )
        }.toMap()
    }
}
