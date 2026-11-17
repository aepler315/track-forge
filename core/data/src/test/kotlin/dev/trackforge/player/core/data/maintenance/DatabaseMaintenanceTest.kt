package dev.trackforge.player.core.data.maintenance

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** §19.15 Verify & vacuum DB (BN-266): integrity check first, VACUUM only when it says ok. */
@RunWith(RobolectricTestRunner::class)
class DatabaseMaintenanceTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val name = "maintenance-test.db"
    private var db: AppDatabase? = null

    @After fun tearDown() {
        db?.close()
        context.deleteDatabase(name)
    }

    @Test fun `a healthy database is checked, vacuumed and keeps its data`(): Unit = runBlocking {
        val room = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build().also { db = it }
        room.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "content://t/main"))

        val result = DatabaseMaintenance(room).verifyAndVacuum()

        assertThat(result.ok).isTrue()
        assertThat(result.problems).isEmpty()
        assertThat(result.bytesBefore).isNotNull()
        assertThat(result.message).startsWith("Database OK. Vacuumed:")
        assertThat(room.rootDao().getAllEnabled()).hasSize(1)
        assertThat(File(room.openHelper.writableDatabase.path!!).isFile).isTrue()
    }

    @Test fun `a failed check is reported and nothing is vacuumed`() {
        val failed = DatabaseMaintenance.Result(ok = false, problems = listOf("row 3 missing from index x"), bytesBefore = null, bytesAfter = null)
        assertThat(failed.message).contains("1 problem(s): row 3 missing from index x")
        assertThat(failed.message).contains("not vacuumed")
        assertThat(DatabaseMaintenance.formatBytes(2_621_440)).isEqualTo("2.5 MB")
        assertThat(DatabaseMaintenance.formatBytes(2_048)).isEqualTo("2 KB")
        assertThat(DatabaseMaintenance.formatBytes(12)).isEqualTo("12 B")
    }
}
