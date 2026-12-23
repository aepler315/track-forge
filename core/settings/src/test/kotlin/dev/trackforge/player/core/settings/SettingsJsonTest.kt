package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.dao.SettingsDao
import dev.trackforge.player.core.model.SettingEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class SettingsJsonTest {

    /** Room-free [SettingsDao] backed by a map of flows. */
    private class MapDao : SettingsDao {
        val rows = mutableMapOf<String, MutableStateFlow<SettingEntry?>>()
        private fun flow(key: String) = rows.getOrPut(key) { MutableStateFlow(null) }
        override fun observe(key: String): Flow<SettingEntry?> = flow(key)
        override suspend fun getValue(key: String): String? = flow(key).value?.value
        override suspend fun delete(key: String) {
            flow(key).value = null
        }
        override suspend fun upsert(entry: SettingEntry) {
            flow(entry.settingKey).value = entry
        }
    }

    @Test
    fun `export then import round-trips values, internal keys included, secrets excluded`() = runTest {
        val sourceDao = MapDao()
        val source = DefaultSettingsRepository(sourceDao)
        source.setValue("playback.gapless", "false")
        source.setValue(SettingsKeys.IGNORE_PATTERNS, """["*.tmp"]""")
        source.setValue("reverb.library", """[{"id":"x"}]""")
        // R4-15: a secret write never reaches the settings table.
        source.setValue("meta.discogsToken", "secret-token")
        assertThat(sourceDao.rows["meta.discogsToken"]?.value).isNull()

        // R19-04: presence comes from the SecretStore; the export records only that.
        val exported = SettingsJson.export(source) { it == SettingsKeys.DISCOGS_TOKEN }
        assertThat(exported).doesNotContain("secret-token")
        val root = Json.parseToJsonElement(exported).jsonObject
        assertThat(root["format"]!!.jsonPrimitive.content).isEqualTo(SettingsJson.FORMAT)
        assertThat(root["credentialsPresent"]!!.jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("meta.discogsToken")
        val settings = root["settings"]!!.jsonObject
        assertThat(settings.keys).doesNotContain("meta.discogsToken")
        assertThat(settings.keys).doesNotContain("advanced.vacuumDb") // actions hold no value
        assertThat(settings["playback.gapless"]!!.jsonObject["type"]!!.jsonPrimitive.content).isEqualTo("TOGGLE")

        val target = DefaultSettingsRepository(MapDao())
        val result = SettingsJson.import(target, exported)
        assertThat(result.rejected).isEmpty()
        assertThat(target.observeValue("playback.gapless").first()).isEqualTo("false")
        assertThat(target.ignorePatterns.first()).containsExactly("*.tmp")
        assertThat(target.observeValue("reverb.library").first()).isEqualTo("""[{"id":"x"}]""")
        assertThat(target.observeValue("meta.discogsToken").first()).isEmpty()
    }

    @Test
    fun `import validates values and rejects unknown, removed and secret keys`() = runTest {
        val repo = DefaultSettingsRepository(MapDao())
        val doc = """
            {"format":"trackforge.settings","version":1,"settings":{
              "audio.replayGainMode":{"type":"DROPDOWN","value":"bogus"},
              "playback.antiRepeatWindow":{"type":"SLIDER","value":"9999"},
              "meta.geniusKey":{"type":"TEXT","value":"k"},
              "meta.musixmatchKey":{"type":"TEXT","value":"k"},
              "no.such.key":{"type":"TOGGLE","value":"true"},
              "playback.gapless":{"type":"TOGGLE"}
            }}
        """.trimIndent()
        val result = SettingsJson.import(repo, doc)
        assertThat(result.applied).containsExactly("audio.replayGainMode", "playback.antiRepeatWindow")
        assertThat(result.rejected)
            .containsExactly("meta.geniusKey", "meta.musixmatchKey", "no.such.key", "playback.gapless")
        assertThat(repo.observeValue("audio.replayGainMode").first()).isEqualTo("smart")
        assertThat(repo.observeValue("playback.antiRepeatWindow").first()).isEqualTo("500")
    }

    @Test
    fun `a foreign document is rejected whole`() = runTest {
        val result = SettingsJson.import(DefaultSettingsRepository(MapDao()), """{"settings":{}}""")
        assertThat(result.applied).isEmpty()
        assertThat(result.rejected).containsExactly("<document>")
    }

    @Test
    fun `legacy stored values migrate on read and removed keys read empty`() = runTest {
        val dao = MapDao()
        dao.upsert(SettingEntry(SettingsKeys.LYRICS_FONT_SIZE, "l"))
        dao.upsert(SettingEntry("meta.geniusKey", "old"))
        val repo = DefaultSettingsRepository(dao)
        assertThat(repo.observeValue(SettingsKeys.LYRICS_FONT_SIZE).first()).isEqualTo("20")
        assertThat(repo.observeValue("meta.geniusKey").first()).isEmpty()
        repo.setValue("meta.geniusKey", "new")
        assertThat(dao.rows["meta.geniusKey"]!!.value!!.value).isEqualTo("old")
    }

    @Test
    fun `purge erases the stored Genius secret only`() = runTest {
        val dao = MapDao()
        dao.upsert(SettingEntry("meta.geniusKey", "secret"))
        dao.upsert(SettingEntry("library.stemsRoot", "content://tree/stems"))
        val repo = DefaultSettingsRepository(dao)
        repo.purgeRemovedKeys()
        assertThat(dao.rows["meta.geniusKey"]?.value).isNull()
        // Removed but not purged: kept for a later typed-roots migration (R19-06 ignore only).
        assertThat(dao.rows["library.stemsRoot"]!!.value!!.value).isEqualTo("content://tree/stems")
    }

    /** M2-A4 (R4-15, R15-05): migration source for the SecretStore, then the row is blanked. */
    @Test
    fun `legacy plaintext secrets are read once and erased`() = runTest {
        val dao = MapDao()
        dao.upsert(SettingEntry(SettingsKeys.DISCOGS_TOKEN, "tok"))
        dao.upsert(SettingEntry(SettingsKeys.MUSIXMATCH_KEY, ""))
        val repo = DefaultSettingsRepository(dao)
        assertThat(repo.observeValue(SettingsKeys.DISCOGS_TOKEN).first()).isEmpty()
        assertThat(repo.legacySecretValues()).containsExactly(SettingsKeys.DISCOGS_TOKEN, "tok")
        repo.eraseLegacySecret(SettingsKeys.DISCOGS_TOKEN)
        assertThat(dao.rows[SettingsKeys.DISCOGS_TOKEN]!!.value).isNull()
        assertThat(repo.legacySecretValues()).isEmpty()
    }

    /** R19.13-01: Reveal private folders is session-scoped, never persisted or exported. */
    @Test
    fun `session-only reveal is never stored or exported`() = runTest {
        val dao = MapDao()
        val repo = DefaultSettingsRepository(dao)
        repo.setValue(SettingsKeys.PRIVACY_REVEAL_PRIVATE, "true")
        assertThat(dao.rows[SettingsKeys.PRIVACY_REVEAL_PRIVATE]?.value).isNull()
        assertThat(repo.observeValue(SettingsKeys.PRIVACY_REVEAL_PRIVATE).first()).isEqualTo("false")
        val settings = Json.parseToJsonElement(SettingsJson.export(repo)).jsonObject["settings"]!!.jsonObject
        assertThat(settings.keys).doesNotContain(SettingsKeys.PRIVACY_REVEAL_PRIVATE)
    }

    /** §19: an internal key is exported only where stated; a foreign watermark would corrupt stats. */
    @Test
    fun `watermarks and recent searches stay on the device`() = runTest {
        val repo = DefaultSettingsRepository(MapDao())
        for (key in SettingsRegistry.deviceLocal) repo.setValue(key, "42")
        val settings = Json.parseToJsonElement(SettingsJson.export(repo)).jsonObject["settings"]!!.jsonObject
        assertThat(settings.keys.intersect(SettingsRegistry.deviceLocal)).isEmpty()

        val foreign = SettingsRegistry.deviceLocal.joinToString(",") { "\"$it\":{\"type\":\"INTERNAL\",\"value\":\"7\"}" }
        val result = SettingsJson.import(repo, """{"format":"trackforge.settings","version":1,"settings":{$foreign}}""")
        assertThat(result.applied).isEmpty()
        assertThat(result.rejected).containsExactlyElementsIn(SettingsRegistry.deviceLocal)
        assertThat(repo.observeValue(SettingsKeys.STATS_ROLLUP_WATERMARK).first()).isEqualTo("42")
    }
}
