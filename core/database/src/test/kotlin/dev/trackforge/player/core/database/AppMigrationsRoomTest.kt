package dev.trackforge.player.core.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * MigrationTestHelper coverage for every registered migration (plan v1.1 §4.1 [R4.1-02]):
 * historical v3 (both reconstructed shapes) → 10, and 9 → 10, each validated against the
 * committed 10.json and checked for the data the migration is responsible for.
 */
@RunWith(RobolectricTestRunner::class)
class AppMigrationsRoomTest {

    private val dbName = "migration-test.db"
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    // --- 3 -> 10 -------------------------------------------------------------------------

    @Test
    fun `v3 af9c66b shape migrates to v10 and validates`() {
        helper.createDatabase(dbName, 3).use { db -> seedV3(db, hasVariantMode = true) }
        val db = helper.runMigrationsAndValidate(dbName, AppDatabase.VERSION, true, *AppMigrations.REGISTERED)
        assertV3Data(db)
        db.close()
    }

    @Test
    fun `v3 8a1632a shape migrates to v10 and validates`() {
        createFromFixture("schema-fixtures/3-8a1632a.json").use { db ->
            assertThat(MigrationSupport.tableExists(db, "saved_mixes")).isFalse()
            assertThat(MigrationSupport.columns(db, "playback_state")).doesNotContain("variantMode")
            seedV3(db, hasVariantMode = false)
        }
        val db = helper.runMigrationsAndValidate(dbName, AppDatabase.VERSION, true, *AppMigrations.REGISTERED)
        assertV3Data(db)
        db.close()
    }

    private fun seedV3(db: SupportSQLiteDatabase, hasVariantMode: Boolean) {
        db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1)")
        db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (2, 'LEGACY', 'content://x/tree/y', 1, 1, 1)")
        db.execSQL(
            "INSERT INTO folders (id, rootId, relPath, flags, flagsRecursive, disabledTagFields, compilationMode) " +
                "VALUES (1, 1, 'Artist/Album', 0, 0, 'TITLE,BOGUS', 'SOMETIMES')",
        )
        insertSong(db, id = 1, folderId = 1, fileName = "01 Song.flac", docUri = doc("Artist/Album/01 Song.flac"))
        db.execSQL(
            "INSERT INTO playback_state (id, currentQueueItemId, positionMs, shuffleMode, repeatMode" +
                (if (hasVariantMode) ", variantMode" else "") +
                ") VALUES (0, NULL, 1234, 'SHUFFLE_EVERYTHING', 'ONE'" + (if (hasVariantMode) ", 'INST'" else "") + ")",
        )
        db.execSQL(
            "INSERT INTO practice_state (songId, activeLoopId, speedPct, pitchSemitones, pitchCents, " +
                "formantPreserve, lastPositionMs) VALUES (1, NULL, 80, 2, 0, 1, 500)",
        )
        db.execSQL(
            "INSERT INTO practice_loops (id, songId, name, startMs, endMs, speedPct, position) " +
                "VALUES (1, 1, 'Solo', 1000, 5000, 100, 0)",
        )
        db.execSQL(
            "INSERT INTO library_health_issues (type, docUri, relPath, rootId, songId, ignored, createdAt) " +
                "VALUES ('RETIRED_TYPE', 'doc', 'x', 1, NULL, 0, 0)",
        )
        db.execSQL(
            "INSERT INTO library_health_issues (type, docUri, relPath, rootId, songId, ignored, createdAt) " +
                "VALUES ('DECODE_FAILURE', 'doc2', 'y', 1, 1, 0, 0)",
        )
    }

    private fun assertV3Data(db: SupportSQLiteDatabase) {
        db.query("SELECT variantMode, contextType, shuffleMode, repeatMode, positionMs FROM playback_state").use {
            assertThat(it.moveToFirst()).isTrue()
            assertThat(it.getString(0)).isIn(listOf("MAIN", "INST"))
            assertThat(it.isNull(1)).isTrue()
            assertThat(it.getString(2)).isEqualTo("OFF") // unknown value coerced
            assertThat(it.getString(3)).isEqualTo("ONE")
            assertThat(it.getLong(4)).isEqualTo(1234)
        }
        db.query("SELECT speedPct, timeSigNum, timeSigDen, notes, metronomeOn, updatedAt FROM practice_state").use {
            assertThat(it.moveToFirst()).isTrue()
            assertThat(it.getInt(0)).isEqualTo(80)
            assertThat(it.getInt(1)).isEqualTo(4)
            assertThat(it.getInt(2)).isEqualTo(4)
            assertThat(it.getString(3)).isEmpty()
            assertThat(it.getInt(4)).isEqualTo(0)
            assertThat(it.getLong(5)).isEqualTo(0)
        }
        db.query("SELECT playCount, colorArgb FROM practice_loops").use {
            assertThat(it.moveToFirst()).isTrue()
            assertThat(it.getInt(0)).isEqualTo(0)
            assertThat(it.getInt(1)).isEqualTo(PracticeLoop.DEFAULT_COLOR)
        }
        db.query("SELECT type FROM library_health_issues").use {
            val types = buildList { while (it.moveToNext()) add(it.getString(0)) }
            assertThat(types).containsExactly("DECODE_FAILURE")
        }
        db.query("SELECT disabledTagFields, compilationMode FROM folders").use {
            assertThat(it.moveToFirst()).isTrue()
            assertThat(it.getString(0)).isEqualTo("TITLE")
            assertThat(it.getString(1)).isEqualTo("AUTO")
        }
        db.query("SELECT type, enabled FROM roots WHERE id = 2").use {
            assertThat(it.moveToFirst()).isTrue()
            assertThat(it.getString(0)).isEqualTo("MAIN")
            assertThat(it.getInt(1)).isEqualTo(0)
        }
        // The v9->v10 step ran too: identity backfilled.
        db.query("SELECT rootId, relPath, cueTrackNo FROM songs WHERE id = 1").use {
            assertThat(it.moveToFirst()).isTrue()
            assertThat(it.getLong(0)).isEqualTo(1)
            assertThat(it.getString(1)).isEqualTo("Artist/Album/01 Song.flac")
            assertThat(it.getInt(2)).isEqualTo(0)
        }
        for (table in listOf("saved_mixes", "stem_profiles", "tag_backups", "lyrics")) {
            assertThat(MigrationSupport.tableExists(db, table)).isTrue()
        }
    }

    // --- 9 -> 10 -------------------------------------------------------------------------

    @Test
    fun `v9 migrates to v10 backfilling identity, root keys and merging duplicate folders`() {
        helper.createDatabase(dbName, 9).use { db ->
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1)")
            // Same tree registered twice (e.g. once per type): only the first keeps the rootKey.
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (2, 'MAIN', '$MAIN_TREE', 0, 1, 1)")
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (3, 'INSTRUMENTAL', '$INST_TREE', 1, 2, 1)")
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (4, 'STEMS', '$STEMS_TREE', 1, 3, 1)")
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (5, 'MAIN', 'content://com.example.cloud/tree/opaque123', 1, 4, 1)")

            insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
            insertFolder(db, id = 2, rootId = 1, relPath = "Artist", flags = 0, parentId = 1, disabledTagFields = "GENRE")
            insertFolder(db, id = 3, rootId = 1, relPath = "Artist", flags = 16, parentId = 1, disabledTagFields = "YEAR,GENRE") // duplicate
            insertFolder(db, id = 4, rootId = 1, relPath = "Artist/Album", flags = 0, parentId = 3)

            insertSong(db, id = 1, folderId = 2, fileName = "Song.flac", docUri = doc("Artist/Song.flac"))
            // Older stale row for the same file with a different docUri cache: loses the identity.
            insertSong(db, id = 2, folderId = 3, fileName = "Song.flac", docUri = "content://stale", missing = true)
            insertSong(db, id = 3, folderId = 4, fileName = "Live.flac", docUri = doc("Artist/Album/Live.flac"))
            insertSong(
                db, id = 4, folderId = 4, fileName = "Live.flac", docUri = doc("Artist/Album/Live.flac") + "#cue=2",
                isCueChild = true, cueSourceSongId = 3,
            )
            insertSong(db, id = 5, folderId = 1, fileName = "Root.flac", docUri = doc("Root.flac"))
            // Orphaned folderId: identity recovered from the document ID under the tree.
            insertSong(db, id = 6, folderId = 99, fileName = "Lost.flac", docUri = doc("Elsewhere/Lost.flac"))
            // Unresolvable: opaque docUri and no folder → identity stays NULL.
            insertSong(db, id = 7, folderId = 98, fileName = "Cloud.flac", docUri = "content://com.example.cloud/document/zz")
            // Orphaned folderId with a docUri under an INSTRUMENTAL tree: songs only resolve against
            // MAIN roots, so the identity stays NULL rather than landing on the instrumental root.
            insertSong(db, id = 9, folderId = 97, fileName = "Inst.flac", docUri = doc("Inst.flac", INST_DOC_BASE))
            // NFD path is stored NFC.
            insertSong(db, id = 8, folderId = 2, fileName = "Café.flac", docUri = doc("Artist/Café.flac"))

            db.execSQL(
                "INSERT INTO variants (songId, type, docUri, status) VALUES " +
                    "(1, 'INSTRUMENTAL', '${doc("Artist/Song.flac", INST_DOC_BASE)}', 'OK')",
            )
            db.execSQL(
                "INSERT INTO stem_sets (id, songId, dirDocUri, dirRelPath) VALUES " +
                    "(1, 1, '${doc("Artist/Song", STEMS_DOC_BASE)}', 'Artist/Song')",
            )
            db.execSQL(
                "INSERT INTO stems (id, stemSetId, rawName, canonicalName, docUri, durationMs, fileOrder) VALUES " +
                    "(1, 1, 'Bass', 'bass', '${doc("Artist/Song/Bass.flac", STEMS_DOC_BASE)}', NULL, 0)",
            )
            db.execSQL(
                "INSERT INTO practice_state (songId, activeLoopId, speedPct, pitchSemitones, pitchCents, " +
                    "formantPreserve, lastPositionMs, bpm, timeSigNum, timeSigDen, downbeatOffsetMs, trimDb, " +
                    "notes, channelIso, metronomeOn) VALUES (1, NULL, 100, 0, 0, 1, 0, 0, 4, 4, 0, 0, '', 0, 0)",
            )
            db.execSQL("INSERT INTO play_events (songId, startedAt, msListened, completed, variantMode, stemsAltered, tempoAtPlay, pitchAtPlay) VALUES (2, 1, 1, 1, 'MAIN', 0, 1, 0)")
            // Contexts that encode the duplicate folder id (3) must follow the merge.
            db.execSQL(
                "INSERT INTO playback_state (id, currentQueueItemId, positionMs, shuffleMode, repeatMode, variantMode, " +
                    "contextType, contextId) VALUES (0, NULL, 0, 'OFF', 'OFF', 'MAIN', 'folder', '3')",
            )
            db.execSQL(
                "INSERT INTO play_events (songId, startedAt, msListened, completed, variantMode, stemsAltered, tempoAtPlay, " +
                    "pitchAtPlay, contextType, contextId) VALUES (1, 2, 1, 1, 'MAIN', 0, 1, 0, 'album', '3' || char(1) || 'Album')",
            )
            db.execSQL(
                "INSERT INTO play_events (songId, startedAt, msListened, completed, variantMode, stemsAltered, tempoAtPlay, " +
                    "pitchAtPlay, contextType, contextId) VALUES (1, 3, 1, 1, 'MAIN', 0, 1, 0, 'album', '31' || char(1) || 'Other')",
            )
        }

        val db = helper.runMigrationsAndValidate(dbName, 10, true, *AppMigrations.ALL)

        fun identity(id: Long): Triple<Long?, String?, Int>? =
            db.query("SELECT rootId, relPath, cueTrackNo FROM songs WHERE id = $id").use {
                if (!it.moveToFirst()) return null
                Triple(if (it.isNull(0)) null else it.getLong(0), if (it.isNull(1)) null else it.getString(1), it.getInt(2))
            }
        assertThat(identity(1)).isEqualTo(Triple(1L, "Artist/Song.flac", 0))
        assertThat(identity(2)).isEqualTo(Triple(null, null, 0)) // collision loser, row kept
        assertThat(identity(3)).isEqualTo(Triple(1L, "Artist/Album/Live.flac", 0))
        assertThat(identity(4)).isEqualTo(Triple(1L, "Artist/Album/Live.flac", 2))
        assertThat(identity(5)).isEqualTo(Triple(1L, "Root.flac", 0))
        assertThat(identity(6)).isEqualTo(Triple(1L, "Elsewhere/Lost.flac", 0))
        assertThat(identity(7)).isEqualTo(Triple(null, null, 0))
        assertThat(identity(8)).isEqualTo(Triple(1L, "Artist/Café.flac", 0))
        assertThat(identity(9)).isEqualTo(Triple(null, null, 0))

        // History of the loser is untouched (R4-02).
        db.query("SELECT COUNT(*) FROM play_events WHERE songId = 2").use {
            it.moveToFirst(); assertThat(it.getInt(0)).isEqualTo(1)
        }

        // Folder duplicates merged into the lowest id, flags OR-ed, references re-pointed.
        db.query("SELECT id, flags, disabledTagFields FROM folders WHERE rootId = 1 AND relPath = 'Artist'").use {
            assertThat(it.count).isEqualTo(1)
            it.moveToFirst()
            assertThat(it.getLong(0)).isEqualTo(2)
            assertThat(it.getInt(1)).isEqualTo(16)
            // Tag masks are unioned (fail closed), like the flags.
            assertThat(it.getString(2).split(',')).containsExactly("GENRE", "YEAR")
        }
        db.query("SELECT contextType, contextId FROM playback_state").use {
            it.moveToFirst()
            assertThat(it.getString(0)).isEqualTo("folder")
            assertThat(it.getString(1)).isEqualTo("2")
        }
        db.query("SELECT contextId FROM play_events WHERE contextType = 'album' ORDER BY startedAt").use {
            val ids = buildList { while (it.moveToNext()) add(it.getString(0)) }
            // Only the exact "3<SOH>" prefix moves; folder 31's album context is untouched.
            assertThat(ids).containsExactly("2\u0001Album", "31\u0001Other").inOrder()
        }
        db.query("SELECT folderId FROM songs WHERE id = 2").use { it.moveToFirst(); assertThat(it.getLong(0)).isEqualTo(2) }
        db.query("SELECT parentId FROM folders WHERE id = 4").use { it.moveToFirst(); assertThat(it.getLong(0)).isEqualTo(2) }

        db.query("SELECT id, rootKey, volumeUuid, availability FROM roots ORDER BY id").use {
            val rows = buildList {
                while (it.moveToNext()) {
                    add(listOf(it.getLong(0), if (it.isNull(1)) null else it.getString(1), if (it.isNull(2)) null else it.getString(2), it.getString(3)))
                }
            }
            assertThat(rows).containsExactly(
                listOf(1L, "primary:Music", "primary", "OK"),
                listOf(2L, null, "primary", "OK"),
                listOf(3L, "primary:Inst", "primary", "OK"),
                listOf(4L, "1234-ABCD:Stems", "1234-ABCD", "OK"),
                listOf(5L, "com.example.cloud:opaque123", null, "OK"),
            ).inOrder()
        }

        db.query("SELECT rootId, relPath FROM variants").use {
            it.moveToFirst()
            assertThat(it.getLong(0)).isEqualTo(3)
            assertThat(it.getString(1)).isEqualTo("Artist/Song.flac")
        }
        db.query("SELECT rootId FROM stem_sets").use { it.moveToFirst(); assertThat(it.getLong(0)).isEqualTo(4) }
        db.query("SELECT relPath FROM stems").use { it.moveToFirst(); assertThat(it.getString(0)).isEqualTo("Artist/Song/Bass.flac") }
        db.query("SELECT updatedAt FROM practice_state").use { it.moveToFirst(); assertThat(it.getLong(0)).isEqualTo(0) }

        // The identity index is in force.
        val conflict = runCatching {
            db.execSQL(
                "INSERT INTO songs (folderId, normKey, fileName, docUri, durationMs, isCueChild, isCueSource, rating, " +
                    "favorite, addedAt, fileMtime, fileSize, missing, rootId, relPath, cueTrackNo) VALUES " +
                    "(2, 'k', 'Song.flac', 'x', 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 'Artist/Song.flac', 0)",
            )
        }
        assertThat(conflict.isFailure).isTrue()
        db.close()
    }

    @Test
    fun `FTS sync triggers survive 9 to 10 and the DAOs work on the migrated database`() = runBlocking {
        helper.createDatabase(dbName, 9).use { db ->
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1)")
            insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
            insertSong(db, id = 1, folderId = 1, fileName = "Old.flac", docUri = doc("Old.flac"), title = "Midnight Old")
        }
        helper.runMigrationsAndValidate(dbName, 10, true, *AppMigrations.ALL).close()

        val room = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppMigrations.REGISTERED)
            .allowMainThreadQueries()
            .build()
        try {
            room.songDao().upsert(
                Song(
                    folderId = 1, normKey = "new", fileName = "New.flac", docUri = doc("New.flac"),
                    title = "Midnight New", artist = null, albumArtist = null, album = null,
                    rootId = 1, relPath = "New.flac",
                ),
            )
            val hits = room.searchDao().searchSongCandidates("midnight*").map { it.title }
            assertThat(hits).containsExactly("Midnight Old", "Midnight New")
            assertThat(room.songDao().findByIdentity(1, "Old.flac", 0)?.title).isEqualTo("Midnight Old")
        } finally {
            room.close()
        }
    }

    // --- helpers ---------------------------------------------------------------------------

    /** Builds a DB at user_version 3 from a reconstructed schema JSON (the helper's asset folder holds only one 3.json). */
    private fun createFromFixture(resource: String): SupportSQLiteDatabase {
        val json = Json.parseToJsonElement(
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(resource)) { resource }
                .bufferedReader().use { it.readText() },
        ).jsonObject.getValue("database").jsonObject
        val version = json.getValue("version").jsonPrimitive.content.toInt()
        val statements = buildList {
            json.getValue("entities").jsonArray.forEach { entity ->
                val obj = entity.jsonObject
                val table = obj.getValue("tableName").jsonPrimitive.content
                add(obj.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                obj["indices"]?.jsonArray?.forEach { index ->
                    add(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            json["views"]?.jsonArray?.forEach { view ->
                add(view.jsonObject.getValue("createSql").jsonPrimitive.content)
            }
            json.getValue("setupQueries").jsonArray.forEach { add(it.jsonPrimitive.content) }
        }
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        statements.forEach(db::execSQL)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        return openHelper.writableDatabase
    }

    private fun insertFolder(
        db: SupportSQLiteDatabase,
        id: Long,
        rootId: Long,
        relPath: String,
        flags: Int,
        parentId: Long? = null,
        disabledTagFields: String = "",
    ) {
        db.insert(
            "folders",
            SQLiteDatabase.CONFLICT_ABORT,
            ContentValues().apply {
                put("id", id)
                put("rootId", rootId)
                put("relPath", relPath)
                put("parentId", parentId)
                put("flags", flags)
                put("flagsRecursive", 0)
                put("disabledTagFields", disabledTagFields)
                put("compilationMode", "AUTO")
            },
        )
    }

    private fun insertSong(
        db: SupportSQLiteDatabase,
        id: Long,
        folderId: Long,
        fileName: String,
        docUri: String,
        missing: Boolean = false,
        isCueChild: Boolean = false,
        cueSourceSongId: Long? = null,
        title: String? = fileName,
    ) {
        db.insert(
            "songs",
            SQLiteDatabase.CONFLICT_ABORT,
            ContentValues().apply {
                put("id", id)
                put("folderId", folderId)
                put("normKey", fileName.lowercase() + id)
                put("fileName", fileName)
                put("docUri", docUri)
                put("title", title)
                put("durationMs", 0)
                put("isCueChild", isCueChild)
                put("isCueSource", false)
                put("cueSourceSongId", cueSourceSongId)
                put("rating", 0)
                put("favorite", false)
                put("addedAt", 0)
                put("fileMtime", 0)
                put("fileSize", 0)
                put("missing", missing)
            },
        )
    }

    private companion object {
        const val MAIN_TREE = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        const val INST_TREE = "content://com.android.externalstorage.documents/tree/primary%3AInst"
        const val STEMS_TREE = "content://com.android.externalstorage.documents/tree/1234-ABCD%3AStems"
        const val MAIN_DOC_BASE = "$MAIN_TREE/document/primary%3AMusic"
        const val INST_DOC_BASE = "$INST_TREE/document/primary%3AInst"
        const val STEMS_DOC_BASE = "$STEMS_TREE/document/1234-ABCD%3AStems"

        /** A SAF document URI under a tree, encoding the path the way DocumentsContract does. */
        fun doc(relPath: String, base: String = MAIN_DOC_BASE): String =
            base + java.net.URLEncoder.encode("/$relPath", "UTF-8").replace("+", "%20")
    }
}
