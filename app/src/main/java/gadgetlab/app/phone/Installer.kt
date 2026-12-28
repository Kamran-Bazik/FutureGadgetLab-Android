package gadgetlab.app.phone

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import gadgetlab.app.LabApp
import gadgetlab.app.core.Asset
import gadgetlab.app.core.Entry
import gadgetlab.app.data.GitHub
import gadgetlab.app.data.NetProblem
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** An APK that passed every check and only needs Android's own installer. */
class ReadyApk(
    val file: File,
    val sha256: String,
    val pkg: String,
    val versionName: String,
    /** Something the user has to agree to first, or "". */
    val question: String,
)

/** Copies while hashing; [progress] gets the number of bytes so far. */
fun copyHashed(input: InputStream, output: OutputStream, limit: Long, progress: (Long) -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    var done = 0L
    while (true) {
        if (Thread.currentThread().isInterrupted) throw NetProblem("Stopped.")
        val n = input.read(buffer)
        if (n < 0) break
        done += n
        if (limit > 0 && done > limit) throw NetProblem("The file is larger than GitHub said. Download stopped.")
        digest.update(buffer, 0, n)
        output.write(buffer, 0, n)
        progress(done)
    }
    return GitHub.hex(digest.digest())
}

class Installer(private val context: Context, private val gitHub: GitHub, private val packages: Packages) {
    private val dir = File(context.cacheDir, "apk")

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** Downloads the APK and checks hash, package name, signature and version. Blocks. */
    fun prepare(e: Entry, asset: Asset, all: List<Asset>, progress: (Long) -> Unit): ReadyApk {
        dir.mkdirs()
        clear()
        // Room for the download and for the copy Android's installer makes.
        if (asset.size > 0 && dir.usableSpace < asset.size * 2 + 50_000_000L) {
            throw NetProblem("Not enough free space: this needs about ${(asset.size * 2 + 50_000_000L) / 1_000_000L} MB.")
        }
        val expected = gitHub.expectedHash(asset, all, e.buildOwner)
        val file = File(dir, "download.apk")
        try {
            val sha = gitHub.openAsset(asset, e.buildOwner) { c ->
                file.outputStream().use { out -> c.inputStream.use { copyHashed(it, out, asset.size, progress) } }
            }
            if (sha != expected) throw NetProblem("The SHA-256 of the download is wrong. It was deleted.")
            return inspect(e, file, sha)
        } catch (x: Exception) {
            file.delete()
            throw x
        }
    }

    private fun inspect(e: Entry, file: File, sha: String): ReadyApk {
        val info = packages.archive(file) ?: throw NetProblem("Android cannot read this APK.")
        val pkg = info.packageName
        if (e.pkg.isNotBlank() && e.pkg != pkg) {
            throw NetProblem("The APK is \"$pkg\", but this program should be \"${e.pkg}\". Not installed.")
        }
        val signers = signersOf(info)
        if (signers.now.isEmpty()) throw NetProblem("The APK is not signed. Not installed.")
        val old = packages.info(pkg)
        var question = ""
        if (old != null) {
            if (!mayUpdate(signersOf(old), signers)) {
                throw NetProblem(
                    "The installed app is signed with another key, so Android will not update it. You would have to " +
                        "uninstall the installed one first, and that deletes its data. Nothing was changed.",
                )
            }
            if (info.longVersionCode < old.longVersionCode) {
                throw NetProblem("The installed app has a higher version code (${old.longVersionCode}) than this APK (${info.longVersionCode}). Android does not go back.")
            }
        }
        if (OUR_CERTIFICATE !in signers.now) {
            question = "This APK is not signed with our key. Its certificate is\n\n${signers.now.joinToString("\n")}\n\n" +
                "Install it only if you know why."
        }
        return ReadyApk(file, sha, pkg, info.versionName.orEmpty(), question)
    }

    /** Hands the APK to Android, which then asks the user itself. The bytes are hashed once more on the way. */
    fun handOver(entryId: String, apk: ReadyApk) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(apk.pkg)
            setSize(apk.file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                val sha = session.openWrite("base.apk", 0, apk.file.length()).use { out ->
                    val hash = apk.file.inputStream().use { copyHashed(it, out, 0) { } }
                    session.fsync(out)
                    hash
                }
                if (sha != apk.sha256) throw NetProblem("The file changed after it was checked. Not installed.")
                val back = Intent(context, InstallReceiver::class.java)
                    .setAction("${context.packageName}.INSTALL_RESULT")
                    .putExtra(InstallReceiver.ENTRY, entryId)
                // Android fills in the result, so this one has to be mutable; it names our own receiver.
                val pending = PendingIntent.getBroadcast(
                    context, id, back, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
            }
        } catch (x: Exception) {
            runCatching { installer.abandonSession(id) }
            throw x
        } finally {
            apk.file.delete()
        }
    }
}

/** Gets Android's answers about an installation. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val lab = (context.applicationContext as LabApp).lab
        val entry = intent.getStringExtra(ENTRY).orEmpty()
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (ask != null) lab.androidAsks(entry, ask)
                else lab.installEnded(entry, "Android did not show its install question.")
            }
            PackageInstaller.STATUS_SUCCESS -> lab.installEnded(entry, "Installed.")
            PackageInstaller.STATUS_FAILURE_ABORTED -> lab.installEnded(entry, "Not installed: cancelled.")
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                lab.installEnded(entry, "Android blocked the installation. On a Samsung, look at Auto Blocker. $detail")
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                lab.installEnded(entry, "Not installed: it clashes with an app that is already there. $detail")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                lab.installEnded(entry, "Not installed: this APK does not fit this phone. $detail")
            PackageInstaller.STATUS_FAILURE_STORAGE -> lab.installEnded(entry, "Not installed: not enough space.")
            else -> lab.installEnded(entry, "Not installed. $detail")
        }
    }

    companion object {
        const val ENTRY = "entry"
    }
}
