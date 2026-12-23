// GENERATED from src/test/.../AppMigrationsRoomTest.kt by D1 (2026-11-17): the same cases on the
// device's real SQLite instead of Robolectric's. Keep the two in step when either changes.
package dev.trackforge.player.core.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.migration.Migration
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
import org.junit.runners.JUnit4

/**
 * MigrationTestHelper coverage for every registered migration (plan v1.1 §4.1 [R4.1-02]):
 * historical v3 (both reconstructed shapes) → 10, and 9 → 10, each validated against the
 * committed 10.json and checked for the data the migration is responsible for.
 */
@RunWith(JUnit4::class)
class AppMigrationsDeviceTest {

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
    fun v3Af9c66bShapeMigratesToV10AndValidates() {
        helper.createDatabase(dbName, 3).use { db -> seedV3(db, hasVariantMode = true) }
        val db = migrateToLatest(dbName, AppMigrations.REGISTERED)
        assertV3Data(db)
        db.close()
    }

    @Test
    fun v38a1632aShapeMigratesToV10AndValidates() {
        createFromFixture("schema-fixtures/3-8a1632a.json").use { db ->
            assertThat(MigrationSupport.tableExists(db, "saved_mixes")).isFalse()
            assertThat(MigrationSupport.columns(db, "playback_state")).doesNotContain("variantMode")
            seedV3(db, hasVariantMode = false)
        }
        val db = migrateToLatest(dbName, AppMigrations.REGISTERED)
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
    fun v9MigratesToV10BackfillingIdentityRootKeysAndMergingDuplicateFolders() {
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
    fun aDatabaseAtV10OpensThroughEveryLaterMigrationAndTheDAOsWorkOnIt(): Unit = runBlocking {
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
            assertThat(room.songDao().getAllActive().map { it.title }).containsExactly("Midnight Old", "Midnight New")
            assertThat(room.songDao().findByIdentity(1, "Old.flac", 0)?.title).isEqualTo("Midnight Old")
        } finally {
            room.close()
        }
    }

    // --- 10 -> 11 ------------------------------------------------------------------------

    @Test
    fun v10MigratesToV11WithRulesRatingsEventUuidsTagValuesIgnoresAndCueKeys() {
        helper.createDatabase(dbName, 10).use { db ->
            db.execSQL(
                "INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch, rootKey, volumeUuid, availability) " +
                    "VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1, 'primary:Music', 'primary', 'OK')",
            )
            // Never keyed: its folder flags have nowhere portable to go.
            db.execSQL(
                "INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch, rootKey, volumeUuid, availability) " +
                    "VALUES (2, 'MAIN', 'content://x/tree/y', 0, 1, 1, NULL, NULL, 'OK')",
            )
            insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
            insertFolder(db, id = 2, rootId = 1, relPath = "Private", flags = 16, disabledTagFields = "GENRE,YEAR")
            db.execSQL("UPDATE folders SET flagsRecursive = 16, compilationMode = 'ALWAYS' WHERE id = 2")
            insertFolder(db, id = 3, rootId = 1, relPath = "Comp", flags = 0)
            db.execSQL("UPDATE folders SET compilationMode = 'AUTO' WHERE id = 3")
            insertFolder(db, id = 4, rootId = 2, relPath = "Lost", flags = 1)

            insertSong(db, id = 1, folderId = 2, fileName = "Rated.flac", docUri = doc("Private/Rated.flac"), cueTrackNo = 0)
            db.execSQL(
                "UPDATE songs SET rating = 8, artist = 'A1', albumArtist = 'AA', genre = '  ', composer = 'C', " +
                    "rootId = 1, relPath = 'Private/Rated.flac' WHERE id = 1",
            )
            insertSong(db, id = 2, folderId = 1, fileName = "Album.flac", docUri = doc("Album.flac"), cueTrackNo = 0)
            db.execSQL("UPDATE songs SET normKey = 'artist/album/album', rootId = 1, relPath = 'Album.flac' WHERE id = 2")
            insertSong(db, id = 3, folderId = 1, fileName = "Album.flac", docUri = doc("Album.flac") + "#cue=3", isCueChild = true, cueTrackNo = 0)
            db.execSQL("UPDATE songs SET normKey = 'artist/album/album/cue/3' WHERE id = 3")
            insertSong(db, id = 4, folderId = 1, fileName = "Album.flac", docUri = doc("Album.flac") + "#cue=12", isCueChild = true, cueTrackNo = 0)
            db.execSQL("UPDATE songs SET normKey = 'artist/album/album/cue/12' WHERE id = 4")
            // A path segment named "cue" that is not the legacy suffix stays untouched.
            insertSong(db, id = 5, folderId = 1, fileName = "x.flac", docUri = doc("cue/x.flac"), cueTrackNo = 0)
            db.execSQL("UPDATE songs SET normKey = 'cue/x' WHERE id = 5")
            // An ordinary file named 1.flac in a folder named "cue" has the legacy shape but is no cue child.
            insertSong(db, id = 6, folderId = 1, fileName = "1.flac", docUri = doc("live/cue/1.flac"), cueTrackNo = 0)
            db.execSQL("UPDATE songs SET normKey = 'live/cue/1' WHERE id = 6")

            db.execSQL(
                "INSERT INTO variants (songId, type, docUri, status, rootId, relPath) VALUES (1, 'INSTRUMENTAL', 'v', 'OK', 1, 'v.flac')",
            )
            db.execSQL("INSERT INTO stem_sets (id, songId, dirDocUri, dirRelPath) VALUES (1, 1, 'd', 'd')")
            db.execSQL(
                "INSERT INTO stems (id, stemSetId, rawName, docUri, fileOrder, relPath) VALUES (1, 1, 'Bass', 's', 0, 'd/Bass.flac')",
            )
            for (startedAt in listOf(1_000L, 2_000L)) {
                db.execSQL(
                    "INSERT INTO play_events (songId, startedAt, msListened, completed, skippedAtMs, variantMode, " +
                        "stemsAltered, tempoAtPlay, pitchAtPlay) VALUES (1, $startedAt, 5000, 1, " +
                        (if (startedAt == 2_000L) "1200" else "NULL") + ", 'MAIN', 0, 1, 0)",
                )
            }
            db.execSQL(
                "INSERT INTO library_health_issues (type, docUri, relPath, rootId, songId, ignored, createdAt) " +
                    "VALUES ('ORPHAN_INSTRUMENTAL', 'o1', 'Inst/Orphan.flac', 1, NULL, 1, 0)",
            )
            db.execSQL(
                "INSERT INTO library_health_issues (type, docUri, relPath, rootId, songId, ignored, createdAt) " +
                    "VALUES ('DUPLICATE_MAIN', 'o2', 'Dup.flac', 1, NULL, 0, 0)",
            )
        }

        val db = helper.runMigrationsAndValidate(dbName, 11, true, *AppMigrations.ALL)

        db.query("SELECT rootKey, relPath, flags, flagsRecursive, tagMask, compilationMode FROM folder_rules").use {
            assertThat(it.count).isEqualTo(1)
            it.moveToFirst()
            assertThat(it.getString(0)).isEqualTo("primary:Music")
            assertThat(it.getString(1)).isEqualTo("Private")
            assertThat(it.getInt(2)).isEqualTo(16)
            assertThat(it.getInt(3)).isEqualTo(16)
            assertThat(dev.trackforge.player.core.model.TagMaskJson.decode(it.getString(4)))
                .containsExactly(
                    dev.trackforge.player.core.model.TagMaskField.GENRE,
                    dev.trackforge.player.core.model.TagMaskField.YEAR,
                )
            assertThat(it.getString(5)).isEqualTo("ALWAYS")
        }
        db.query("SELECT id, ratingSource, ratingUpdatedAt, excluded FROM songs WHERE id IN (1, 2) ORDER BY id").use {
            it.moveToFirst()
            assertThat(it.getString(1)).isEqualTo("USER")
            assertThat(it.isNull(2)).isTrue()
            assertThat(it.getInt(3)).isEqualTo(0)
            it.moveToNext()
            assertThat(it.getString(1)).isEqualTo("TAG")
        }
        db.query("SELECT id, normKey FROM songs WHERE id IN (2, 3, 4, 5, 6) ORDER BY id").use {
            val keys = buildList { while (it.moveToNext()) add(it.getString(1)) }
            assertThat(keys).containsExactly("artist/album/album", "artist/album/album#03", "artist/album/album#12", "cue/x", "live/cue/1")
                .inOrder()
        }
        db.query("SELECT field, ordinal, value FROM song_tag_values WHERE songId = 1 ORDER BY field").use {
            val rows = buildList { while (it.moveToNext()) add(Triple(it.getString(0), it.getInt(1), it.getString(2))) }
            // Blank genre is not a value.
            assertThat(rows).containsExactly(
                Triple("ALBUM_ARTIST", 0, "AA"),
                Triple("ARTIST", 0, "A1"),
                Triple("COMPOSER", 0, "C"),
            )
        }
        db.query("SELECT eventUuid, tzOffsetMin, msListenedSource, endReason, msInst, msStems, practice, practiceMs FROM play_events").use {
            val uuids = mutableSetOf<String>()
            while (it.moveToNext()) {
                uuids += it.getString(0)
                assertThat(java.util.UUID.fromString(it.getString(0))).isNotNull()
                assertThat(it.getInt(1)).isEqualTo(java.util.TimeZone.getDefault().getOffset(1_000L) / 60_000)
                assertThat(it.isNull(2)).isTrue()
                assertThat(it.isNull(3)).isTrue()
                assertThat(it.getLong(4) + it.getLong(5) + it.getLong(6) + it.getLong(7)).isEqualTo(0)
            }
            assertThat(uuids).hasSize(2)
        }
        db.query("SELECT kind, rootKey, relPath FROM health_ignores").use {
            val rows = buildList { while (it.moveToNext()) add(listOf(it.getString(0), it.getString(1), it.getString(2))) }
            assertThat(rows).containsExactly(listOf("ORPHAN_INSTRUMENTAL", "primary:Music", "Inst/Orphan.flac"))
        }
        db.query("SELECT removed FROM roots").use { while (it.moveToNext()) assertThat(it.getInt(0)).isEqualTo(0) }
        db.query("SELECT fileSize, fileMtime FROM variants").use { it.moveToFirst(); assertThat(it.isNull(0) && it.isNull(1)).isTrue() }
        db.query("SELECT fileSize, fileMtime FROM stems").use { it.moveToFirst(); assertThat(it.isNull(0) && it.isNull(1)).isTrue() }

        // The eventUuid index is in force.
        val uuid = db.query("SELECT eventUuid FROM play_events LIMIT 1").use { it.moveToFirst(); it.getString(0) }
        val conflict = runCatching {
            db.execSQL(
                "INSERT INTO play_events (songId, startedAt, msListened, completed, variantMode, stemsAltered, tempoAtPlay, " +
                    "pitchAtPlay, eventUuid, tzOffsetMin, msInst, msStems, practice, practiceMs) " +
                    "VALUES (1, 3, 1, 1, 'MAIN', 0, 1, 0, '$uuid', 0, 0, 0, 0, 0)",
            )
        }
        assertThat(conflict.isFailure).isTrue()
        db.close()
    }

    @Test
    fun legacyCueKeyRewritePadsToTwoDigitsAndIgnoresOtherKeys() {
        assertThat(Migration10To11.legacyCueKeyToCurrent("a/b/c/cue/3")).isEqualTo("a/b/c#03")
        assertThat(Migration10To11.legacyCueKeyToCurrent("a/b/c/cue/12")).isEqualTo("a/b/c#12")
        assertThat(Migration10To11.legacyCueKeyToCurrent("a/b/c/cue/105")).isEqualTo("a/b/c#105")
        assertThat(Migration10To11.legacyCueKeyToCurrent("a/b/c#03")).isNull()
        assertThat(Migration10To11.legacyCueKeyToCurrent("cue/x")).isNull()
    }

    /** §4 `songs.tagBpm` / §11 [R11-28] (BN-261): added NULL, rows kept. */
    @Test
    fun v11MigratesToV12AddingANullableTagBpm(): Unit = runBlocking {
        // Seeded through the v10 shape (the helpers write v10 columns), then 10 → 11 → 12.
        helper.createDatabase(dbName, 10).use { db ->
            db.execSQL(
                "INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch, rootKey, volumeUuid, availability) " +
                    "VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1, 'primary:Music', 'primary', 'OK')",
            )
            insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
            insertSong(db, id = 1, folderId = 1, fileName = "Tempo.flac", docUri = doc("Tempo.flac"), title = "Tempo Song", cueTrackNo = 0)
            db.execSQL("UPDATE songs SET rootId = 1, relPath = 'Tempo.flac' WHERE id = 1")
        }
        helper.runMigrationsAndValidate(dbName, 12, true, *AppMigrations.ALL).use { db ->
            db.query("SELECT tagBpm FROM songs WHERE id = 1").use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.isNull(0)).isTrue()
            }
        }

        val room = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppMigrations.REGISTERED)
            .allowMainThreadQueries()
            .build()
        try {
            val songDao = room.songDao()
            val song = songDao.getById(1)!!
            assertThat(song.tagBpm).isNull()
            songDao.upsert(song.copy(tagBpm = 128.5f))
            assertThat(songDao.getById(1)!!.tagBpm).isEqualTo(128.5f)
        } finally {
            room.close()
        }
    }

    @Test
    fun migratedV11DatabaseWorksThroughTheDAOs(): Unit = runBlocking {
        helper.createDatabase(dbName, 10).use { db ->
            db.execSQL(
                "INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch, rootKey, volumeUuid, availability) " +
                    "VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1, 'primary:Music', 'primary', 'OK')",
            )
            insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
            insertSong(db, id = 1, folderId = 1, fileName = "Old.flac", docUri = doc("Old.flac"), title = "Midnight Old", cueTrackNo = 0)
            db.execSQL("UPDATE songs SET rootId = 1, relPath = 'Old.flac' WHERE id = 1")
        }
        helper.runMigrationsAndValidate(dbName, 11, true, *AppMigrations.ALL).close()

        val room = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppMigrations.REGISTERED)
            .allowMainThreadQueries()
            .build()
        try {
            val songDao = room.songDao()
            songDao.setRating(1, 6, 42L)
            val rated = songDao.getById(1)!!
            assertThat(rated.ratingSource).isEqualTo(dev.trackforge.player.core.model.RatingSource.USER)
            assertThat(rated.ratingUpdatedAt).isEqualTo(42L)

            songDao.markExcluded(listOf(1))
            assertThat(songDao.getAllActive()).isEmpty()
            room.searchIndexDao().insertAll(listOf(indexRow(1, title = "midnight old")))
            assertThat(room.searchDao().searchSongIds("midnight*")).isEmpty()
            assertThat(songDao.getKeyIndex().single().missing).isTrue()
            songDao.refreshPresent(1, doc("Old.flac"))
            assertThat(songDao.getAllActive().map { it.id }).containsExactly(1L)
            assertThat(room.searchDao().searchSongIds("midnight*").map { it.songId }).containsExactly(1L)

            room.rootDao().markRemoved(1)
            val root = room.rootDao().getById(1)!!
            assertThat(root.removed).isTrue()
            assertThat(root.enabled).isFalse()

            room.playEventDao().insert(
                dev.trackforge.player.core.model.PlayEvent(songId = 1, startedAt = 5, msListened = 1, completed = false),
            )
            room.playEventDao().insert(
                dev.trackforge.player.core.model.PlayEvent(songId = 1, startedAt = 6, msListened = 1, completed = false),
            )
            assertThat(room.playEventDao().count()).isEqualTo(2)

            room.folderRuleDao().upsert(dev.trackforge.player.core.model.FolderRule("primary:Music", "A", flags = 4))
            assertThat(room.folderRuleDao().get("primary:Music", "A")?.flags).isEqualTo(4)
            room.songTagValueDao().replaceForSong(
                1,
                listOf(dev.trackforge.player.core.model.SongTagValue(1, dev.trackforge.player.core.model.TagValueField.ARTIST, 0, "X")),
            )
            assertThat(room.songTagValueDao().getForSong(1).map { it.value }).containsExactly("X")
        } finally {
            room.close()
        }
    }

    // --- 12 -> 13 ------------------------------------------------------------------------

    /** BN-400: every backfill of the M2 schema, from a populated v12 database. */
    @Test
    fun v12MigratesToV13WithEveryBackfill() {
        helper.createDatabase(dbName, 12).use { db -> seedV12(db) }
        val db = migrateToLatest(dbName)

        fun <T> rows(sql: String, read: (android.database.Cursor) -> T): List<T> =
            db.query(sql).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

        // The Room-managed index and its triggers are gone: a song write would fail on them otherwise.
        assertThat(rows("SELECT name FROM sqlite_master WHERE name LIKE '%songs_fts%'") { it.getString(0) }).isEmpty()
        db.execSQL("UPDATE songs SET title = 'Edited' WHERE id = 3")
        assertThat(rows("SELECT COUNT(*) FROM search_index") { it.getInt(0) }).containsExactly(0)
        assertThat(rows("SELECT title FROM songs_resolved ORDER BY songId") { it.getString(0) })
            .containsExactly("One", "Two", "Edited").inOrder()

        // [R4-03]: PRIVATE (16) is recursive on folder 2, EXCL_SEARCH (2) is not.
        assertThat(rows("SELECT id, effectiveFlags FROM folders ORDER BY id") { it.getLong(0) to it.getInt(1) })
            .containsExactly(1L to 0, 2L to 18, 3L to 16, 4L to 17).inOrder()

        // [R4-01]: the bare file name becomes the song's identity; unresolvable items are untouched.
        assertThat(
            rows("SELECT songId, rootId, relPath, cueTrackNo, position FROM playlist_items ORDER BY position") {
                listOf(if (it.isNull(0)) null else it.getLong(0), if (it.isNull(1)) null else it.getLong(1), it.getString(2), it.getInt(3))
            },
        ).containsExactly(
            listOf(1L, 1L, "A/One.flac", 0),
            listOf(2L, 1L, "A/Album.flac", 7),
            listOf(3L, null, "Three.flac", 0),
            listOf(null, null, "Gone/Missing.flac", 0),
            listOf(99L, null, "Deleted.flac", 0),
        ).inOrder()
        assertThat(rows("SELECT kind FROM playlists") { it.getString(0) }).containsExactly("USER")

        assertThat(
            rows("SELECT songId, source, body, offsetMs, userSelected, sourceMtime FROM lyrics ORDER BY songId") {
                listOf(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4), it.isNull(5))
            },
        ).containsExactly(listOf(1L, "ONLINE", "la la", 250L, 0, true), listOf(2L, "EMBEDDED", "do re", 0L, 0, true)).inOrder()

        // Song 1: two completed plays (one of them ended by a skip), one explicit skip, one legacy skip.
        assertThat(
            rows("SELECT songId, playCount, skipCount, firstPlayedAt, lastPlayedAt FROM song_counters ORDER BY songId") {
                listOf(it.getLong(0), it.getLong(1), it.getLong(2), if (it.isNull(3)) null else it.getLong(3), if (it.isNull(4)) null else it.getLong(4))
            },
        ).containsExactly(
            listOf(1L, 2L, 2L, NOON, NOON + 1_000),
            listOf(2L, 0L, 0L, null, null),
        ).inOrder()

        // Bucketed by the event's own offset; the global row and the stale old row are gone.
        assertThat(
            rows("SELECT dateLocal, songId, plays, msListened, skips, msInst, msStems, practiceMs FROM daily_stats ORDER BY dateLocal, songId") {
                listOf(it.getString(0), it.getLong(1), it.getInt(2), it.getLong(3), it.getInt(4), it.getLong(5), it.getLong(6), it.getLong(7))
            },
        ).containsExactly(
            listOf("2026-03-09", 2L, 0, 40L, 0, 0L, 0L, 0L), // 23:30 local on the 9th, 04:30 UTC on the 10th
            listOf("2026-03-10", 1L, 2, 115L, 2, 7L, 8L, 9L),
        ).inOrder()

        assertThat(rows("SELECT detectedAt, detail FROM library_health_issues") { it.getLong(0) to it.isNull(1) })
            .containsExactly(77L to true)
        assertThat(rows("SELECT cueTrackNo, offsetSamples FROM variants") { it.getInt(0) to it.isNull(1) }).containsExactly(0 to true)

        // Blobs wait, byte for byte, for TagBackupStore to move them to files.
        assertThat(rows("SELECT COUNT(*) FROM tag_backups") { it.getInt(0) }).containsExactly(0)
        assertThat(
            rows("SELECT songId, hex(originalTagBlob), createdAt FROM ${Migration12To13.LEGACY_TAG_BACKUPS}") {
                Triple(it.getLong(0), it.getString(1), it.getLong(2))
            },
        ).containsExactly(Triple(1L, "00FF10", 55L))
        db.close()
    }

    /** [R4.1-02]: the full chain from the first shipped schema, on the data v9 could hold. */
    @Test
    fun v9MigratesToV13KeepingUserData() {
        helper.createDatabase(dbName, 9).use { db ->
            db.execSQL("INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch) VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1)")
            insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
            insertFolder(db, id = 2, rootId = 1, relPath = "Artist", flags = 16, parentId = 1)
            insertSong(db, id = 1, folderId = 2, fileName = "Song.flac", docUri = doc("Artist/Song.flac"))
            db.execSQL("INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, 'P', 0, 0)")
            db.execSQL("INSERT INTO playlist_items (playlistId, songId, relPath, position) VALUES (1, 1, 'Song.flac', 0)")
            db.execSQL("INSERT INTO lyrics (songId, source, synced, body, offsetMs) VALUES (1, 'LRC', 1, '[00:01.00]x', 5)")
            db.execSQL("INSERT INTO tag_backups (songId, originalTagBlob, createdAt) VALUES (1, x'01', 1)")
            db.execSQL(
                "INSERT INTO play_events (songId, startedAt, msListened, completed, skippedAtMs, variantMode, stemsAltered, " +
                    "tempoAtPlay, pitchAtPlay) VALUES (1, $NOON, 10, 1, NULL, 'MAIN', 0, 1, 0)",
            )
        }
        val db = migrateToLatest(dbName)
        fun scalar(sql: String): String = db.query(sql).use { c -> check(c.moveToFirst()) { sql }; c.getString(0) }
        assertThat(scalar("SELECT rootId || '|' || relPath FROM playlist_items")).isEqualTo("1|Artist/Song.flac")
        assertThat(scalar("SELECT source || '|' || body || '|' || offsetMs FROM lyrics")).isEqualTo("LRC|[00:01.00]x|5")
        assertThat(scalar("SELECT playCount || '|' || skipCount FROM song_counters WHERE songId = 1")).isEqualTo("1|0")
        assertThat(scalar("SELECT SUM(plays) FROM daily_stats")).isEqualTo("1")
        assertThat(scalar("SELECT effectiveFlags FROM folders WHERE id = 2")).isEqualTo("16")
        assertThat(scalar("SELECT COUNT(*) FROM ${Migration12To13.LEGACY_TAG_BACKUPS}")).isEqualTo("1")
        db.close()
    }

    private fun seedV12(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO roots (id, type, treeUri, enabled, sortOrder, watch, rootKey, volumeUuid, availability, removed) " +
                "VALUES (1, 'MAIN', '$MAIN_TREE', 1, 0, 1, 'primary:Music', 'primary', 'OK', 0)",
        )
        insertFolder(db, id = 1, rootId = 1, relPath = "", flags = 0)
        insertFolder(db, id = 2, rootId = 1, relPath = "A", flags = 18, parentId = 1)
        db.execSQL("UPDATE folders SET flagsRecursive = 16 WHERE id = 2")
        insertFolder(db, id = 3, rootId = 1, relPath = "A/B", flags = 0, parentId = 2)
        insertFolder(db, id = 4, rootId = 1, relPath = "A/B/C", flags = 1, parentId = 3)

        fun song(id: Long, fileName: String, title: String, identity: String?, cueTrackNo: Int = 0) {
            db.execSQL(
                "INSERT INTO songs (id, folderId, normKey, fileName, docUri, title, durationMs, isCueChild, isCueSource, rating, " +
                    "favorite, addedAt, fileMtime, fileSize, missing, cueTrackNo, excluded, ratingSource) VALUES " +
                    "($id, 2, 'k$id', '$fileName', 'd$id', '$title', 0, 0, 0, 0, 0, 0, 0, 0, 0, $cueTrackNo, 0, 'TAG')",
            )
            if (identity != null) db.execSQL("UPDATE songs SET rootId = 1, relPath = '$identity' WHERE id = $id")
        }
        song(1, "One.flac", "One", "A/One.flac")
        song(2, "Album.flac", "Two", "A/Album.flac", cueTrackNo = 7)
        song(3, "Three.flac", "Three", identity = null)

        db.execSQL("INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, 'P', 0, 0)")
        listOf("1, 'One.flac'", "2, 'Album.flac'", "3, 'Three.flac'", "NULL, 'Gone/Missing.flac'", "99, 'Deleted.flac'")
            .forEachIndexed { i, item ->
                db.execSQL("INSERT INTO playlist_items (playlistId, songId, relPath, position) VALUES (1, $item, $i)")
            }
        db.execSQL("INSERT INTO lyrics (songId, source, synced, body, offsetMs) VALUES (1, 'ONLINE', 0, 'la la', 250)")
        db.execSQL("INSERT INTO lyrics (songId, source, synced, body, offsetMs) VALUES (2, 'EMBEDDED', 0, 'do re', 0)")
        db.execSQL("INSERT INTO tag_backups (songId, originalTagBlob, createdAt) VALUES (1, x'00FF10', 55)")
        db.execSQL("INSERT INTO daily_stats (date, songId, plays, msListened, skips) VALUES ('2026-03-10', NULL, 9, 9, 9)")
        db.execSQL("INSERT INTO daily_stats (date, songId, plays, msListened, skips) VALUES ('2026-03-10', 1, 8, 8, 8)")
        db.execSQL(
            "INSERT INTO library_health_issues (type, docUri, relPath, rootId, ignored, createdAt) VALUES ('BROKEN_CUE', 'x', 'x', 1, 0, 77)",
        )
        db.execSQL("INSERT INTO variants (songId, type, docUri, status) VALUES (1, 'INSTRUMENTAL', 'v', 'OK')")

        fun event(uuid: String, songId: Long, at: Long, ms: Long, completed: Int, skippedAt: String, end: String, tz: Int = 0, parts: String = "0, 0, 0") {
            db.execSQL(
                "INSERT INTO play_events (eventUuid, songId, startedAt, msListened, completed, skippedAtMs, endReason, tzOffsetMin, " +
                    "msInst, msStems, practiceMs, practice, variantMode, stemsAltered, tempoAtPlay, pitchAtPlay) VALUES " +
                    "('$uuid', $songId, $at, $ms, $completed, $skippedAt, $end, $tz, $parts, 0, 'MAIN', 0, 1, 0)",
            )
        }
        event("a", 1, NOON, 50, completed = 1, skippedAt = "NULL", end = "'NATURAL'", parts = "7, 8, 9")
        event("b", 1, NOON + 1_000, 50, completed = 1, skippedAt = "40", end = "'SKIP'") // a counted play, not a skip
        event("c", 1, NOON + 2_000, 10, completed = 0, skippedAt = "10", end = "'SKIP'")
        event("d", 1, NOON + 3_000, 5, completed = 0, skippedAt = "5", end = "NULL") // legacy skip
        event("e", 2, NOON - 27_000_000, 40, completed = 0, skippedAt = "NULL", end = "'STOP'", tz = -300)
    }

    // --- helpers ---------------------------------------------------------------------------

    /**
     * Room validates every table it knows; the strict check for leftover tables is replaced by an
     * exact one, because v13 leaves the old tag backups for `TagBackupStore` on purpose (BN-400).
     */
    private fun migrateToLatest(name: String, migrations: Array<Migration> = AppMigrations.ALL): SupportSQLiteDatabase {
        val db = helper.runMigrationsAndValidate(name, AppDatabase.VERSION, false, *migrations)
        val leftovers = db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND (name LIKE '%legacy%' OR name LIKE '%v12%' " +
                "OR name LIKE '%\\_new' ESCAPE '\\' OR name LIKE '%songs_fts%')",
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        assertThat(leftovers).containsExactly(Migration12To13.LEGACY_TAG_BACKUPS)
        return db
    }

    private fun indexRow(songId: Long, title: String) =
        SearchIndexRow(songId, title, "", "", "", "", "", "", "", "")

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
        /** v10+ shape only (NOT NULL there); v3/v9 tables have no such column. */
        cueTrackNo: Int? = null,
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
                if (cueTrackNo != null) put("cueTrackNo", cueTrackNo)
            },
        )
    }

    private companion object {
        /** 2026-03-10T12:00:00Z. */
        const val NOON = 1_773_144_000_000L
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
