package com.jstar.g1companion.utils

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted storage for the API key.
 *
 * The key used to live as plain text in `g1_settings.xml`, which is readable by any root/backup
 * extraction (the file is now excluded from backups, but that only covers the backup path). Values are
 * sealed with an AES-256-GCM key that never leaves the Android Keystore.
 *
 * The prefs file is new (`g1_secure`); the plan's invariant is about not renaming existing files, and
 * [migrateLegacyApiKey] removes the plaintext from `g1_settings` on first use.
 */
object SecureSecrets {
    private const val TAG = "SecureSecrets"

    /** New prefs file, separate from `g1_settings` so a plaintext key cannot linger there. */
    private const val PREFS = "g1_secure"
    private const val CIPHER_FIELD = "api_key_cipher"
    private const val DEEPSEEK_CIPHER_FIELD = "deepseek_key_cipher"

    private const val KEY_ALIAS = "g1_api_key_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    /**
     * Reads and decrypts the stored API key, or null when absent/unreadable.
     *
     * Every entry point is `@Synchronized`: the Keystore/`Cipher` objects are not thread-safe, and
     * the settings UI, the note transcriber and the benchmark runner all read or write this store
     * from different threads.
     */
    @Synchronized
    fun getApiKey(context: Context): String? = getStored(context, CIPHER_FIELD)

    /** Reads the stored DeepSeek key, or null when absent/unreadable. */
    @Synchronized
    fun getDeepSeekKey(context: Context): String? = getStored(context, DEEPSEEK_CIPHER_FIELD)

    @Synchronized
    private fun getStored(context: Context, field: String): String? {
        val stored = prefs(context).getString(field, null) ?: return null
        return runCatching { decrypt(stored) }.getOrElse { error ->
            // A key that cannot be decrypted (ROM restore, cleared keystore) is treated as absent so
            // the app asks for a new one instead of crashing on every launch.
            Log.w(TAG, "Could not decrypt the stored API key: ${error.message}")
            null
        }
    }

    /**
     * Encrypts and stores the API key. Returns true when the value is durably stored (or was cleared
     * by an empty [value]).
     *
     * Callers must not delete a plaintext copy when this returns false: without a working keystore
     * the key would otherwise be lost entirely.
     */
    @Synchronized
    fun setApiKey(context: Context, value: String): Boolean = setStored(context, CIPHER_FIELD, value)

    /** Encrypts and stores the DeepSeek key (same guarantees as [setApiKey]). */
    @Synchronized
    fun setDeepSeekKey(context: Context, value: String): Boolean =
        setStored(context, DEEPSEEK_CIPHER_FIELD, value)

    @Synchronized
    private fun setStored(context: Context, field: String, value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return clearStored(context, field)
        val sealed = runCatching { encrypt(trimmed) }.getOrElse { error ->
            // Never fall back to plaintext: without a working keystore the key simply is not stored.
            Log.e(TAG, "Could not encrypt the API key: ${error.message}")
            return false
        }
        return persist(context, field, sealed)
    }

    /** Removes the stored API key. Returns true when nothing is left behind. */
    @Synchronized
    fun clearApiKey(context: Context): Boolean = clearStored(context, CIPHER_FIELD)

    /** Removes the stored DeepSeek key. */
    @Synchronized
    fun clearDeepSeekKey(context: Context): Boolean = clearStored(context, DEEPSEEK_CIPHER_FIELD)

    @Synchronized
    private fun clearStored(context: Context, field: String): Boolean = runCatching {
        prefs(context).edit().remove(field).commit()
    }.getOrElse { error ->
        Log.e(TAG, "Could not clear the stored API key: ${error.message}")
        false
    }

    /**
     * Moves a plaintext `api_key` out of [legacyPrefsName] into encrypted storage.
     *
     * Returns the key that should be used afterwards (the encrypted one, the migrated one, or the
     * [fallback] embedded at build time).
     */
    @Synchronized
    fun migrateLegacyApiKey(
        context: Context,
        legacyPrefsName: String,
        legacyField: String = "api_key",
        fallback: String = ""
    ): String {
        val encrypted = getApiKey(context)
        if (encrypted != null) {
            // Already migrated: still scrub a plaintext copy left behind by an older build.
            removeLegacy(context, legacyPrefsName, legacyField)
            return encrypted
        }

        val legacyPrefs = context.getSharedPreferences(legacyPrefsName, Context.MODE_PRIVATE)
        val legacy = legacyPrefs.getString(legacyField, null)?.trim().orEmpty()
        if (legacy.isEmpty()) return fallback

        // Only delete the plaintext once the encrypted write is confirmed: if the Keystore is
        // temporarily unavailable, keeping the plaintext is better than losing the user's key.
        if (!setApiKey(context, legacy)) {
            Log.w(TAG, "Encrypted write failed; keeping the plaintext key in $legacyPrefsName")
            return legacy
        }
        removeLegacy(context, legacyPrefsName, legacyField)
        Log.i(TAG, "Migrated the plaintext API key into encrypted storage")
        return getApiKey(context) ?: legacy
    }

    /** Writes the sealed value and reports whether the commit actually landed. */
    private fun persist(context: Context, field: String, sealed: String): Boolean = runCatching {
        // commit(), not apply(): the caller may delete a plaintext copy immediately after this
        // returns, and that must never happen before the encrypted value is on disk.
        prefs(context).edit().putString(field, sealed).commit()
    }.getOrElse { error ->
        Log.e(TAG, "Could not persist the encrypted API key: ${error.message}")
        false
    }

    private fun removeLegacy(context: Context, prefsName: String, field: String) {
        val legacyPrefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        if (legacyPrefs.contains(field)) {
            legacyPrefs.edit().remove(field).apply()
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val body = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(body, Base64.NO_WRAP)
    }

    @Synchronized
    private fun decrypt(sealed: String): String {
        val separator = sealed.indexOf(':')
        require(separator > 0) { "Malformed sealed value" }
        val iv = Base64.decode(sealed.substring(0, separator), Base64.NO_WRAP)
        val body = Base64.decode(sealed.substring(separator + 1), Base64.NO_WRAP)
        require(iv.size == IV_BYTES) { "Unexpected IV length ${iv.size}" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }

    /** Loads the Keystore-backed AES key, generating it on first use. */
    @Synchronized
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // No user-authentication requirement: the key must be readable by the foreground
                // service and by WorkManager-driven transcription without an unlock prompt.
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }
}
