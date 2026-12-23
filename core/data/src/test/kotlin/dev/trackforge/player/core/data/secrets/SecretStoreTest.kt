package dev.trackforge.player.core.data.secrets

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.SettingEntry
import dev.trackforge.player.core.settings.DefaultSettingsRepository
import dev.trackforge.player.core.settings.SettingsJson
import dev.trackforge.player.core.settings.SettingsKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * §4 [R4-15] / §15 [R15-05] / §19 [R19-04] / [R19.10-01]: secrets are AES-GCM ciphertext under
 * noBackupFilesDir, never in the settings table, export or logs; M1 plaintext values move out.
 *
 * Robolectric has no AndroidKeyStore, so a software AES key stands in for
 * [AndroidKeystoreKeyProvider]; the cipher path (AES/GCM, IV, AAD) is the production one.
 */
@RunWith(RobolectricTestRunner::class)
class SecretStoreTest {

    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.noBackupFilesDir, KeystoreSecretStore.DIR)
        dir.deleteRecursively()
    }

    @After
    fun tearDown() {
        db.close()
        dir.deleteRecursively()
    }

    private fun store(k: SecretKey = key) = KeystoreSecretStore(dir, { k })

    @Test
    fun `round trip stores ciphertext only under noBackupFilesDir`() = runBlocking {
        val store = store()
        assertThat(store.isPresent(SettingsKeys.MUSIXMATCH_KEY)).isFalse()
        store.put(SettingsKeys.MUSIXMATCH_KEY, "  mxm-secret-123  ")
        assertThat(store.get(SettingsKeys.MUSIXMATCH_KEY)).isEqualTo("mxm-secret-123")
        assertThat(store.isPresent(SettingsKeys.MUSIXMATCH_KEY)).isTrue()
        assertThat(store.observePresent(SettingsKeys.MUSIXMATCH_KEY).first()).isTrue()

        val file = File(dir, "${SettingsKeys.MUSIXMATCH_KEY}.bin")
        assertThat(file.exists()).isTrue()
        assertThat(file.canonicalPath).startsWith(
            ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir.canonicalPath,
        )
        assertThat(String(file.readBytes(), Charsets.ISO_8859_1)).doesNotContain("mxm-secret-123")

        // A fresh instance (process restart) reads the same value.
        assertThat(store().get(SettingsKeys.MUSIXMATCH_KEY)).isEqualTo("mxm-secret-123")

        store.put(SettingsKeys.MUSIXMATCH_KEY, " ")
        assertThat(store.get(SettingsKeys.MUSIXMATCH_KEY)).isNull()
        assertThat(file.exists()).isFalse()
        Unit
    }

    @Test
    fun `two encryptions of the same value differ (random IV)`() = runBlocking {
        val store = store()
        store.put(SettingsKeys.DISCOGS_TOKEN, "same")
        val a = File(dir, "${SettingsKeys.DISCOGS_TOKEN}.bin").readBytes()
        store.put(SettingsKeys.DISCOGS_TOKEN, "same")
        val b = File(dir, "${SettingsKeys.DISCOGS_TOKEN}.bin").readBytes()
        assertThat(a).isNotEqualTo(b)
        Unit
    }

    @Test
    fun `ciphertext is bound to its key name and to the encryption key`() = runBlocking {
        val store = store()
        store.put(SettingsKeys.DISCOGS_TOKEN, "tok")
        // Copying one secret's file over another must not decrypt (key name is the AAD).
        File(dir, "${SettingsKeys.DISCOGS_TOKEN}.bin").copyTo(File(dir, "${SettingsKeys.MUSIXMATCH_KEY}.bin"))
        assertThat(store().get(SettingsKeys.MUSIXMATCH_KEY)).isNull()
        // A lost Keystore key (new key) makes the value unreadable; it is dropped, not crashed on.
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThat(store(other).get(SettingsKeys.DISCOGS_TOKEN)).isNull()
        assertThat(File(dir, "${SettingsKeys.DISCOGS_TOKEN}.bin").exists()).isFalse()
        Unit
    }

    @Test
    fun `a transient keystore failure keeps the secret`() = runBlocking<Unit> {
        store().put(SettingsKeys.DISCOGS_TOKEN, "tok")
        val failing = KeystoreSecretStore(dir, { throw java.security.ProviderException("keystore busy") })
        assertThat(failing.get(SettingsKeys.DISCOGS_TOKEN)).isNull()
        assertThat(store().get(SettingsKeys.DISCOGS_TOKEN)).isEqualTo("tok")
    }

    @Test
    fun `a truncated file is dropped`() = runBlocking<Unit> {
        val file = File(dir.apply { mkdirs() }, "${SettingsKeys.DISCOGS_TOKEN}.bin")
        file.writeBytes(byteArrayOf(1, 12, 0))
        assertThat(store().get(SettingsKeys.DISCOGS_TOKEN)).isNull()
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun `only registry secret keys are accepted`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store().put("playback.gapless", "x") }
        }
    }

    @Test
    fun `legacy plaintext secrets move out of the settings table`() = runBlocking {
        db.settingsDao().upsert(SettingEntry(SettingsKeys.DISCOGS_TOKEN, "discogs-plain"))
        db.settingsDao().upsert(SettingEntry(SettingsKeys.MUSIXMATCH_KEY, "mxm-plain"))
        val settings = DefaultSettingsRepository(db.settingsDao())
        val store = store()

        val moved = store.migrateFromSettings(settings)

        assertThat(moved).containsExactly(SettingsKeys.DISCOGS_TOKEN, SettingsKeys.MUSIXMATCH_KEY)
        assertThat(store.get(SettingsKeys.DISCOGS_TOKEN)).isEqualTo("discogs-plain")
        assertThat(store.get(SettingsKeys.MUSIXMATCH_KEY)).isEqualTo("mxm-plain")
        // The settings rows no longer hold the values (BN-453).
        assertThat(db.settingsDao().observe(SettingsKeys.DISCOGS_TOKEN).first()).isNull()
        assertThat(db.settingsDao().observe(SettingsKeys.MUSIXMATCH_KEY).first()).isNull()
        // A second launch has nothing left to move.
        assertThat(store.migrateFromSettings(settings)).isEmpty()

        // Export records presence only, never the value (R19-04).
        val exported = SettingsJson.export(settings, store)
        assertThat(exported).doesNotContain("discogs-plain")
        assertThat(exported).doesNotContain("mxm-plain")
        assertThat(exported).contains("\"credentialsPresent\"")
        assertThat(exported).contains(SettingsKeys.DISCOGS_TOKEN)
        Unit
    }

    @Test
    fun `migration never overwrites a value already entered securely`() = runBlocking {
        val store = store()
        store.put(SettingsKeys.DISCOGS_TOKEN, "new-secure")
        db.settingsDao().upsert(SettingEntry(SettingsKeys.DISCOGS_TOKEN, "old-plain"))
        store.migrateFromSettings(DefaultSettingsRepository(db.settingsDao()))
        assertThat(store.get(SettingsKeys.DISCOGS_TOKEN)).isEqualTo("new-secure")
        assertThat(db.settingsDao().observe(SettingsKeys.DISCOGS_TOKEN).first()).isNull()
        Unit
    }
}
