package gadgetlab.app.data

import android.content.Context
import android.util.AtomicFile
import gadgetlab.app.core.Check
import gadgetlab.app.core.ChecksFile
import gadgetlab.app.core.Entry
import gadgetlab.app.core.ListFile
import java.io.File

/** The app's own files. Writes go to a second file first, so a crash cannot leave half a list. */
class Store(context: Context) {
    private val dir = context.filesDir
    private val list = File(dir, "apps.json")
    private val previous = File(dir, "apps.previous.json")
    private val checks = File(dir, "checks.json")

    /** Set when the saved list could not be read; the damaged file is kept beside the new one. */
    var damaged: String? = null
        private set

    private fun write(file: File, text: String) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(text.toByteArray())
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    private fun read(file: File): String? = if (file.exists()) AtomicFile(file).readFully().toString(Charsets.UTF_8) else null

    fun loadList(): List<Entry> {
        return try {
            read(list)?.let(ListFile::load) ?: emptyList()
        } catch (e: Exception) {
            val aside = File(dir, "apps.damaged-${System.currentTimeMillis()}.json")
            list.renameTo(aside)
            damaged = "The saved list could not be read. It was put aside as ${aside.name}; import your last export."
            emptyList()
        }
    }

    fun saveList(entries: List<Entry>) = write(list, ListFile.save(entries))

    fun hasPrevious(): Boolean = previous.exists()
    fun savePrevious(entries: List<Entry>) = write(previous, ListFile.save(entries))
    fun loadPrevious(): List<Entry>? = runCatching { read(previous)?.let(ListFile::load) }.getOrNull()
    fun dropPrevious() { previous.delete() }

    fun loadChecks(): Map<String, Check> = runCatching { read(checks)?.let(ChecksFile::load) }.getOrNull() ?: emptyMap()
    fun saveChecks(map: Map<String, Check>) = write(checks, ChecksFile.save(map))
}

/** Small switches. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var askedFirstQuestions: Boolean
        get() = prefs.getBoolean("asked", false)
        set(v) = prefs.edit().putBoolean("asked", v).apply()

    var dailyCheck: Boolean
        get() = prefs.getBoolean("daily", false)
        set(v) = prefs.edit().putBoolean("daily", v).apply()

    /** Whether programs on GitLab servers may be asked. Off until the user turns it on. */
    var gitLab: Boolean
        get() = prefs.getBoolean("gitlab", false)
        set(v) = prefs.edit().putBoolean("gitlab", v).apply()

    /** What the last notifications were about, so the same news is not told twice. */
    var toldNews: Set<String>
        get() = prefs.getStringSet("told", emptySet()).orEmpty().toSet()
        set(v) = prefs.edit().putStringSet("told", v).apply()
}
