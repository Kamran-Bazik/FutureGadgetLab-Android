package gadgetlab.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One GitHub token per account, encrypted with a key that lives in Android's Keystore and
 * cannot leave the phone. Tokens are never logged, exported or shown again.
 */
class TokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("tokens", Context.MODE_PRIVATE)

    fun owners(): List<String> = prefs.all.keys.sorted()

    @Synchronized
    fun save(owner: String, token: String) {
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(owner.toByteArray())
        val sealed = cipher.doFinal(token.toByteArray())
        val packed = Base64.encodeToString(cipher.iv + sealed, Base64.NO_WRAP)
        prefs.edit().putString(owner, packed).apply()
    }

    /** Null when there is none, or when the phone can no longer open it (then it has to be typed in again). */
    @Synchronized
    fun read(owner: String): String? {
        val packed = prefs.getString(owner, null) ?: return null
        return try {
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(MODE)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LENGTH))
            cipher.updateAAD(owner.toByteArray())
            String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH))
        } catch (e: Exception) {
            null
        }
    }

    fun remove(owner: String) {
        prefs.edit().remove(owner).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "lab-tokens"
        const val MODE = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
