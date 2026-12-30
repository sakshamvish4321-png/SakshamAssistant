package com.cailin.assistant.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.JsonParser
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed AES-256-GCM encrypted storage vault for personalization,
 * memories, security settings, and passphrase-encrypted portable backups.
 */
class EncryptedVault(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            VAULT_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun isEncryptionReady(): Boolean = runCatching {
        prefs.contains("__probe__") || true
    }.getOrDefault(false)

    fun getString(key: String, default: String = ""): String = runCatching {
        prefs.getString(key, default) ?: default
    }.getOrDefault(default)

    fun putString(key: String, value: String) {
        runCatching {
            prefs.edit().putString(key, value).apply()
        }
    }

    fun getBoolean(key: String, default: Boolean): Boolean = runCatching {
        prefs.getBoolean(key, default)
    }.getOrDefault(default)

    fun putBoolean(key: String, value: Boolean) {
        runCatching {
            prefs.edit().putBoolean(key, value).apply()
        }
    }

    fun getInt(key: String, default: Int): Int = runCatching {
        prefs.getInt(key, default)
    }.getOrDefault(default)

    fun putInt(key: String, value: Int) {
        runCatching {
            prefs.edit().putInt(key, value).apply()
        }
    }

    fun getFloat(key: String, default: Float): Float = runCatching {
        prefs.getFloat(key, default)
    }.getOrDefault(default)

    fun putFloat(key: String, value: Float) {
        runCatching {
            prefs.edit().putFloat(key, value).apply()
        }
    }

    fun remove(key: String) {
        runCatching {
            prefs.edit().remove(key).apply()
        }
    }

    fun clearAll() {
        runCatching {
            prefs.edit().clear().apply()
        }
    }

    companion object {
        private const val VAULT_FILE = "cailin_encrypted_vault"
        private const val PBKDF2_ITERATIONS = 120_000
        private const val KEY_LENGTH_BITS = 256
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12

        fun encryptWithPassphrase(plainText: String, passphrase: String): String {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            val key = deriveKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

            val b64 = { bytes: ByteArray -> Base64.encodeToString(bytes, Base64.NO_WRAP) }
            return """{"format":"cailin_encrypted_backup_v1","kdf":"PBKDF2WithHmacSHA256","iter":$PBKDF2_ITERATIONS,"salt":"${b64(salt)}","iv":"${b64(iv)}","ciphertext":"${b64(encrypted)}"}"""
        }

        fun decryptWithPassphrase(rawJson: String, passphrase: String): String {
            val obj = JsonParser.parseString(rawJson).asJsonObject
            val format = obj.get("format")?.asString.orEmpty()
            require(format == "cailin_encrypted_backup_v1") { "Unsupported backup format" }
            val iter = obj.get("iter")?.asInt?.coerceIn(10_000, 500_000) ?: PBKDF2_ITERATIONS
            val salt = Base64.decode(obj.get("salt")?.asString.orEmpty(), Base64.DEFAULT)
            val iv = Base64.decode(obj.get("iv")?.asString.orEmpty(), Base64.DEFAULT)
            val ciphertext = Base64.decode(obj.get("ciphertext")?.asString.orEmpty(), Base64.DEFAULT)

            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = PBEKeySpec(passphrase.toCharArray(), salt, iter, KEY_LENGTH_BITS)
            val key = SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }

        private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
            val bytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        }
    }
}
