package xyz.chromedao.smartssi.hub

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small secrets, sealed with a key that never leaves this phone's Keystore: no backup and no other phone can read them. */
internal class Vault(context: Context) {
    private val shelf = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    fun read(name: String): String? {
        val (iv, sealed) = shelf.getString(name, null)?.split(":")?.takeIf { it.size == 2 } ?: return null
        return try {
            Cipher.getInstance(KIND).run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
                updateAAD(name.toByteArray())
                doFinal(Base64.decode(sealed, Base64.NO_WRAP)).decodeToString()
            }
        } catch (e: GeneralSecurityException) {
            lost(name, e)
        } catch (e: IllegalArgumentException) {
            lost(name, e)
        }
    }

    /** False when the phone could not keep it. */
    fun write(name: String, secret: String?): Boolean {
        if (secret == null) return shelf.edit().remove(name).commit()
        return try {
            val text = Cipher.getInstance(KIND).run {
                init(Cipher.ENCRYPT_MODE, key())
                updateAAD(name.toByteArray())
                Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(doFinal(secret.toByteArray()), Base64.NO_WRAP)
            }
            shelf.edit().putString(name, text).commit()
        } catch (e: GeneralSecurityException) {
            Log.w("chrome", "the vault is shut", e)
            false
        }
    }

    /** The phone forgot its key: the player signs in again. */
    private fun lost(name: String, why: Exception): String? {
        Log.w("chrome", "the vault cannot read $name", why)
        shelf.edit().remove(name).apply()
        return null
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    private companion object {
        const val ALIAS = "xyz.chromedao.companion.hub"
        const val KIND = "AES/GCM/NoPadding"
    }
}
