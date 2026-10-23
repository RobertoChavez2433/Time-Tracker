package com.robertochavez.timetracker.core.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotionTokenStore @Inject constructor(@ApplicationContext context: Context) {
    private val preferences = context.getSharedPreferences("work_hub_credentials", Context.MODE_PRIVATE)

    fun save(token: String) = saveEncrypted(token, TOKEN, IV)

    fun saveReceiver(token: String, endpoint: String) = saveEncrypted(token, RECEIVER_TOKEN, RECEIVER_IV, endpoint)

    fun readReceiver(endpoint: String): String? = readEncrypted(RECEIVER_TOKEN, RECEIVER_IV, endpoint)

    private fun saveEncrypted(token: String, tokenKey: String, ivKey: String, endpoint: String? = null) {
        require(token.isNotBlank()) { "Connection credential cannot be blank." }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, key())
            endpoint?.let { updateAAD(it.toByteArray(Charsets.UTF_8)) }
        }
        check(
            preferences.edit()
                .putString(tokenKey, Base64.encodeToString(cipher.doFinal(token.trim().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
                .putString(ivKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .commit(),
        ) { "Could not save the connection credential" }
    }

    @Suppress("ReturnCount")
    fun read(): String? = readEncrypted(TOKEN, IV)

    private fun readEncrypted(tokenKey: String, ivKey: String, endpoint: String? = null): String? {
        val encrypted = preferences.getString(tokenKey, null) ?: return null
        val iv = preferences.getString(ivKey, null) ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            endpoint?.let { updateAAD(it.toByteArray(Charsets.UTF_8)) }
        }
        return String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)))
    }

    fun clear() = preferences.edit().clear().apply()

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val ALIAS = "time_tracker_work_hub_notion"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TOKEN = "token"
        const val IV = "iv"
        const val RECEIVER_TOKEN = "receiver_token"
        const val RECEIVER_IV = "receiver_iv"
    }
}
