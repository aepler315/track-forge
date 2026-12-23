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
        override suspend fun upsert(entry: SettingEntry) {
            flow(entry.settingKey).value = entry
        }
    }

    @Test
    fun `export then import round-trips values, internal keys included, secrets excluded`() = runTest {
        val source = DefaultSettingsRepository(MapDao())
        source.setValue("playback.gapless", "false")
        source.setValue(SettingsKeys.IGNORE_PATTERNS, """["*.tmp"]""")
        source.setValue("reverb.library", """[{"id":"x"}]""")
        source.setValue("meta.discogsToken", "secret-token")

        val exported = SettingsJson.export(source)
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
        assertThat(dao.rows["meta.geniusKey"]!!.value!!.value).isEmpty()
        // Removed but not purged: kept for a later typed-roots migration (R19-06 ignore only).
        assertThat(dao.rows["library.stemsRoot"]!!.value!!.value).isEqualTo("content://tree/stems")
    }
}
