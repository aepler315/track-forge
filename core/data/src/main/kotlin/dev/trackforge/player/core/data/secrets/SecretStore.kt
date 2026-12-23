package dev.trackforge.player.core.data.secrets

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.settings.CredentialPresence
import dev.trackforge.player.core.settings.SettingsRegistry
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §19 `secret` settings store ([R4-15], [R19-04], [R15-05], [R19.10-01]): Discogs token,
 * Musixmatch key and the M4 scrobbler credentials.
 *
 * Values are AES-GCM ciphertext under an Android Keystore key, one file per key in
 * `noBackupFilesDir/secrets/` (never in the `settings` table, outside Android Auto Backup and
 * device transfer). They never appear in settings JSON export (only "credential present", via
 * [CredentialPresence]), `.wsbak`, logs or settings-search previews: nothing here logs a value.
 * Only registry keys declared `secret` and [SettingsRegistry.internalSecrets] are accepted.
 */
interface SecretStore : CredentialPresence {
    suspend fun get(key: String): String?

    /** Stores [value]; a null or blank value removes the secret. */
    suspend fun put(key: String, value: String?)

    suspend fun remove(key: String) = put(key, null)

    /** Presence only, for "key set" UI; never the value. */
    fun observePresent(key: String): Flow<Boolean>

    /**
     * One-time move of M1 plaintext values out of the settings table (R4-15; §4.1 R4.1-08 "move
     * secrets into the Keystore store"): each non-empty legacy value is encrypted here first,
     * then its settings row is erased. Returns the keys moved. Safe to run on every launch.
     */
    suspend fun migrateFromSettings(settings: SettingsRepository): Set<String>
}

/** Supplies the AES key; production uses the Android Keystore, JVM tests a software key. */
fun interface SecretKeyProvider {
    fun key(): SecretKey
}

/** Non-exportable AES-256-GCM key in the AndroidKeyStore (alias [ALIAS]), created on first use. */
@Singleton
class AndroidKeystoreKeyProvider @Inject constructor() : SecretKeyProvider {
    @Volatile private var cached: SecretKey? = null

    override fun key(): SecretKey = cached ?: synchronized(this) {
        cached ?: load().also { cached = it }
    }

    private fun load(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "trackforge.secrets.v1"
    }
}

@Singleton
class KeystoreSecretStore internal constructor(
    private val dir: File,
    private val keys: SecretKeyProvider,
) : SecretStore {

    @Inject
    constructor(@ApplicationContext context: Context, keys: SecretKeyProvider) :
        this(File(context.noBackupFilesDir, DIR), keys)

    private val lock = Mutex()
    private val present = MutableStateFlow<Set<String>?>(null)

    override suspend fun isPresent(key: String): Boolean = key in presentKeys()

    override fun observePresent(key: String): Flow<Boolean> {
        checkKey(key)
        return present.map { set -> set?.contains(key) ?: fileFor(key).exists() }.distinctUntilChanged()
    }

    override suspend fun get(key: String): String? {
        checkKey(key)
        return withContext(Dispatchers.IO) {
            lock.withLock {
                val file = fileFor(key)
                if (!file.exists()) return@withLock null
                try {
                    decrypt(key, file.readBytes())
                } catch (e: Exception) {
                    // Drop it only when it can never be read again, so the user re-enters it. The
                    // Keystore also fails transiently, and a kept file is readable next time.
                    val lost = isPermanent(e)
                    Timber.w("secret %s unreadable (%s), removed: %b", key, e.javaClass.simpleName, lost)
                    if (lost) {
                        file.delete()
                        refreshPresent()
                    }
                    null
                }
            }
        }
    }

    override suspend fun put(key: String, value: String?) {
        checkKey(key)
        withContext(Dispatchers.IO) {
            lock.withLock {
                val file = fileFor(key)
                if (value.isNullOrBlank()) {
                    file.delete()
                } else {
                    dir.mkdirs()
                    val tmp = File(dir, file.name + ".tmp")
                    tmp.writeBytes(encrypt(key, value.trim()))
                    if (!tmp.renameTo(file)) {
                        file.delete()
                        check(tmp.renameTo(file)) { "secret write failed" }
                    }
                }
                refreshPresent()
            }
        }
    }

    override suspend fun migrateFromSettings(settings: SettingsRepository): Set<String> {
        val moved = mutableSetOf<String>()
        for ((key, value) in settings.legacySecretValues()) {
            if (!SettingsRegistry.isSecret(key)) continue
            // Never overwrite a value already entered through the secure path.
            if (!isPresent(key)) put(key, value)
            if (isPresent(key)) {
                settings.eraseLegacySecret(key)
                moved += key
            }
        }
        if (moved.isNotEmpty()) Timber.i("moved %d legacy secret(s) out of the settings table", moved.size)
        return moved
    }

    private suspend fun presentKeys(): Set<String> =
        present.value ?: withContext(Dispatchers.IO) { lock.withLock { refreshPresent() } }

    /** Call with [lock] held. */
    private fun refreshPresent(): Set<String> {
        val set = (SettingsRegistry.secretKeys + SettingsRegistry.internalSecrets).filterTo(mutableSetOf()) { fileFor(it).exists() }
        present.value = set
        return set
    }

    private fun checkKey(key: String) {
        require(SettingsRegistry.isSecret(key) || key in SettingsRegistry.internalSecrets) { "not a secret setting: $key" }
    }

    private fun fileFor(key: String) = File(dir, "$key.bin")

    /** Wrong or replaced key, tampered or truncated file: no retry can succeed. */
    private fun isPermanent(e: Exception): Boolean =
        e is AEADBadTagException || e is KeyPermanentlyInvalidatedException || e is IllegalArgumentException

    /** Layout: version byte, IV length byte, IV, GCM ciphertext+tag. The key name is the AAD. */
    private fun encrypt(key: String, value: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keys.key())
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return byteArrayOf(FORMAT_VERSION, iv.size.toByte()) + iv + ct
    }

    private fun decrypt(key: String, bytes: ByteArray): String {
        require(bytes.size > 2 && bytes[0] == FORMAT_VERSION) { "unknown secret format" }
        val ivLen = bytes[1].toInt()
        require(ivLen > 0 && bytes.size > 2 + ivLen) { "truncated secret" }
        val iv = bytes.copyOfRange(2, 2 + ivLen)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keys.key(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(bytes, 2 + ivLen, bytes.size - 2 - ivLen), Charsets.UTF_8)
    }

    companion object {
        const val DIR = "secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val FORMAT_VERSION: Byte = 1
    }
}
