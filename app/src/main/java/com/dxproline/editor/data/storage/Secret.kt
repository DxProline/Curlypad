package com.dxproline.editor.data.storage

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One short text that only this app on this phone can read. The key to it never leaves the keystore of
 * Android. On some phones that fails with errors that are no GeneralSecurityException, so every one is caught. */
class Secret(private val stored: SharedPreferences, private val name: String) {
    private val alias = "curlypad.$name"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    val kept get() = stored.contains(name)

    /** Empty when there is none or when it cannot be read anymore. */
    fun read(): String = try {
        val parts = stored.getString(name, null)?.split(' ')?.map { Base64.decode(it, Base64.NO_WRAP) }
        val key = store().getKey(alias, null) as? SecretKey
        if (parts?.size != 2 || key == null) "" else Cipher.getInstance(WAY).run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, parts[0]))
            doFinal(parts[1]).decodeToString()
        }
    } catch (_: Exception) { "" }

    fun write(text: String): Boolean = try {
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        val cipher = Cipher.getInstance(WAY).apply { init(Cipher.ENCRYPT_MODE, key) }
        val hidden = cipher.doFinal(text.encodeToByteArray())
        stored.edit { putString(name, listOf(cipher.iv, hidden).joinToString(" ") { Base64.encodeToString(it, Base64.NO_WRAP) }) }
        true
    } catch (_: Exception) { false }

    fun forget() {
        stored.edit { remove(name) }
        try { store().deleteEntry(alias) } catch (_: Exception) { }
    }

    private companion object { const val WAY = "AES/GCM/NoPadding" }
}
