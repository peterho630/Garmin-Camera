package com.peter.garmin.camera

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class InstallationCredentials(
    val installationId: String,
    val installationToken: String
)

internal class InstallationCredentialStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun load(): InstallationCredentials? = runCatching {
        val installationId = preferences.getString(KEY_INSTALLATION_ID, null)
            ?: return null
        val encrypted = Base64.decode(
            preferences.getString(KEY_ENCRYPTED_TOKEN, null) ?: return null,
            Base64.NO_WRAP
        )
        val iv = Base64.decode(
            preferences.getString(KEY_IV, null) ?: return null,
            Base64.NO_WRAP
        )
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, iv))
        }
        val token = cipher.doFinal(encrypted).toString(Charsets.UTF_8)
        InstallationCredentials(installationId, token)
    }.getOrElse {
        clear()
        null
    }

    fun save(credentials: InstallationCredentials) {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, encryptionKey())
        }
        val encrypted = cipher.doFinal(credentials.installationToken.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString(KEY_INSTALLATION_ID, credentials.installationId)
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_ENCRYPTED_TOKEN, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun encryptionKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    private companion object {
        const val PREFERENCES = "gcamera_installation_credentials"
        const val KEY_INSTALLATION_ID = "installation_id"
        const val KEY_ENCRYPTED_TOKEN = "encrypted_token"
        const val KEY_IV = "token_iv"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "gcamera_installation_key_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
