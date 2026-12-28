package gadgetlab.app.phone

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import gadgetlab.app.core.Asset
import gadgetlab.app.data.GitHub
import gadgetlab.app.data.NetProblem

/** Saves a release file to Downloads/FutureGadgetLab. A file with a wrong hash is deleted again. */
class Downloads(private val context: Context, private val gitHub: GitHub) {
    fun save(asset: Asset, all: List<Asset>, owner: String, progress: (Long) -> Unit): String {
        val expected = gitHub.expectedHash(asset, all, owner)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, asset.name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FutureGadgetLab")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw NetProblem("Android did not allow a file in Downloads.")
        try {
            val sha = gitHub.openAsset(asset, owner) { c ->
                val out = resolver.openOutputStream(uri) ?: throw NetProblem("The file in Downloads could not be opened.")
                out.use { o -> c.inputStream.use { copyHashed(it, o, asset.size, progress) } }
            }
            if (sha != expected) throw NetProblem("The SHA-256 of the download is wrong. It was deleted.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return "Saved to Downloads/FutureGadgetLab, SHA-256 checked."
        } catch (x: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw x
        }
    }
}
