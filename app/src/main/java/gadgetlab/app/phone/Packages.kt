package gadgetlab.app.phone

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import gadgetlab.app.core.Installed
import gadgetlab.app.data.GitHub
import java.io.File
import java.security.MessageDigest

/** SHA-256 of the certificate all our Android builds are signed with. Public, like every certificate. */
const val OUR_CERTIFICATE = "5487bba655b75523bcbb0f235f5afeb76bc8c0cc85f0b212ad5fcfbbc436bd54"

/** Certificates of an app: who signs it now, and every key it was allowed to have before. */
class Signers(val now: Set<String>, val history: Set<String>)

fun signersOf(info: PackageInfo?): Signers {
    val s = info?.signingInfo ?: return Signers(emptySet(), emptySet())
    val now = s.apkContentsSigners.orEmpty().map { GitHub.sha256(it.toByteArray()) }.toSet()
    val history = if (s.hasMultipleSigners()) now
    else s.signingCertificateHistory.orEmpty().map { GitHub.sha256(it.toByteArray()) }.toSet() + now
    return Signers(now, history)
}

/** Android accepts an update when the key is the same, or when the new APK carries proof of a key change. */
fun mayUpdate(installed: Signers, apk: Signers): Boolean =
    installed.now.isNotEmpty() && (installed.now == apk.now || (installed.now.size == 1 && apk.history.containsAll(installed.now)))

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return GitHub.hex(digest.digest())
}

class Packages(private val context: Context) {
    private val pm: PackageManager = context.packageManager
    private val hashes = context.getSharedPreferences("hashes", Context.MODE_PRIVATE)
    private val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())

    fun info(name: String): PackageInfo? = try {
        pm.getPackageInfo(name, flags)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun archive(file: File): PackageInfo? = pm.getPackageArchiveInfo(file.path, flags)

    /** What is installed under [name]; null when it is not installed. Hashing is remembered per installed copy. */
    fun installed(name: String): Installed? {
        val info = info(name) ?: return null
        val apk = info.applicationInfo?.sourceDir?.let(::File)
        return Installed(
            versionName = info.versionName.orEmpty(),
            versionCode = info.longVersionCode,
            sha256 = apk?.let { hash(name, it, info.lastUpdateTime) }.orEmpty(),
            updatedAt = info.lastUpdateTime,
            signedByUs = OUR_CERTIFICATE in signersOf(info).now,
        )
    }

    private fun hash(name: String, apk: File, updated: Long): String {
        val key = "${apk.path}|$updated|${apk.length()}|"
        hashes.getString(name, null)?.takeIf { it.startsWith(key) }?.let { return it.removePrefix(key) }
        val sha = runCatching { sha256Of(apk) }.getOrNull() ?: return ""
        hashes.edit().putString(name, key + sha).apply()
        return sha
    }

    fun icon(name: String, pixels: Int): Bitmap? = runCatching {
        val drawable = pm.getApplicationIcon(name)
        val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, pixels, pixels)
        drawable.draw(Canvas(bitmap))
        bitmap
    }.getOrNull()
}
