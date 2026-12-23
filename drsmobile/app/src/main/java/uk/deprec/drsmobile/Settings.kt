package uk.deprec.drsmobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Credentials(val baseUrl: String, val clientId: String, val clientSecret: String) {
    val complete get() = baseUrl.isNotBlank() && clientId.isNotBlank() && clientSecret.isNotBlank()
}

/**
 * Server URL + Cloudflare Access service token. The secret is encrypted with an
 * AES-GCM key held in the Android Keystore; nothing is compiled into the APK.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _creds = MutableStateFlow(load())
    val credentials: StateFlow<Credentials> = _creds

    private fun load() = Credentials(
        baseUrl = prefs.getString("baseUrl", DEFAULT_URL) ?: DEFAULT_URL,
        clientId = prefs.getString("clientId", "") ?: "",
        clientSecret = prefs.getString("secret", null)?.let { runCatching { decrypt(it) }.getOrNull() } ?: "",
    )

    fun save(c: Credentials) {
        val clean = c.copy(baseUrl = c.baseUrl.trim().trimEnd('/'), clientId = c.clientId.trim(), clientSecret = c.clientSecret.trim())
        prefs.edit()
            .putString("baseUrl", clean.baseUrl)
            .putString("clientId", clean.clientId)
            .putString("secret", encrypt(clean.clientSecret))
            .apply()
        _creds.value = clean
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(plain.toByteArray())
        return Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
    }

    private fun decrypt(enc: String): String {
        val all = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        return String(c.doFinal(all, 12, all.size - 12))
    }

    companion object {
        const val DEFAULT_URL = "https://drsdown.deprec.uk"
        private const val ALIAS = "drsmobile-cf"
    }
}
