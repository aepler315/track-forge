package dev.trackforge.player.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.secrets.AndroidKeystoreKeyProvider
import dev.trackforge.player.core.data.secrets.KeystoreSecretStore
import dev.trackforge.player.core.settings.SettingsKeys
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test

/** §4 [R4-15]: the secret round trip on the real AndroidKeyStore, which Robolectric lacks (BN-453). */
class SecretStoreDeviceTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    // A new store and key provider each time, as after a process restart.
    private fun store() = KeystoreSecretStore(context, AndroidKeystoreKeyProvider())

    @After
    fun tearDown() = runBlocking { store().remove(SettingsKeys.DISCOGS_TOKEN) }

    @Test
    fun secretSurvivesARestartAndIsStoredEncrypted() = runBlocking<Unit> {
        store().put(SettingsKeys.DISCOGS_TOKEN, "device-secret")
        assertThat(store().get(SettingsKeys.DISCOGS_TOKEN)).isEqualTo("device-secret")

        val file = File(context.noBackupFilesDir, "${KeystoreSecretStore.DIR}/${SettingsKeys.DISCOGS_TOKEN}.bin")
        assertThat(String(file.readBytes(), Charsets.ISO_8859_1)).doesNotContain("device-secret")

        store().remove(SettingsKeys.DISCOGS_TOKEN)
        assertThat(file.exists()).isFalse()
    }
}
