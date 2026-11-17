package dev.trackforge.player.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** BN-210: the pre-open guard runs at the first real open, once, and is retried after a refusal. */
class GuardedOpenHelperTest {

    private val database = mockk<SupportSQLiteDatabase>()
    private val delegate = mockk<SupportSQLiteOpenHelper>(relaxed = true).also {
        every { it.writableDatabase } returns database
        every { it.readableDatabase } returns database
        every { it.databaseName } returns "x.db"
    }

    @Test
    fun `creating the helper does not run the guard`() {
        var runs = 0
        val helper = GuardedOpenHelper(delegate) { runs++ }
        assertThat(helper.databaseName).isEqualTo("x.db")
        helper.setWriteAheadLoggingEnabled(true)
        assertThat(runs).isEqualTo(0)
    }

    @Test
    fun `guard runs once before the first open and never again`() {
        val order = mutableListOf<String>()
        every { delegate.writableDatabase } answers { order += "open"; database }
        val helper = GuardedOpenHelper(delegate) { order += "guard" }

        assertThat(helper.writableDatabase).isSameInstanceAs(database)
        assertThat(helper.readableDatabase).isSameInstanceAs(database)
        helper.writableDatabase

        assertThat(order).containsExactly("guard", "open", "open").inOrder()
    }

    @Test
    fun `a refusing guard never opens and is retried`() {
        var refuse = true
        var runs = 0
        val helper = GuardedOpenHelper(delegate) {
            runs++
            if (refuse) throw DatabaseDowngradeException(99, 11)
        }

        assertThrows(DatabaseDowngradeException::class.java) { helper.writableDatabase }
        assertThrows(DatabaseDowngradeException::class.java) { helper.readableDatabase }
        verify(exactly = 0) { delegate.writableDatabase }
        verify(exactly = 0) { delegate.readableDatabase }

        refuse = false
        assertThat(helper.writableDatabase).isSameInstanceAs(database)
        assertThat(runs).isEqualTo(3)
    }

    @Test
    fun `factory wraps the delegate helper`() {
        val config = mockk<SupportSQLiteOpenHelper.Configuration>()
        val factory = SupportSQLiteOpenHelper.Factory { delegate }
        var runs = 0
        val helper = GuardedOpenHelperFactory(factory) { runs++ }.create(config)
        assertThat(runs).isEqualTo(0)
        helper.writableDatabase
        assertThat(runs).isEqualTo(1)
    }

    @Test
    fun `a caller arriving during the first open waits instead of opening alongside it`() {
        val inOpen = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        var first = true
        every { delegate.writableDatabase } answers {
            if (first) {
                first = false
                events += "open-start"
                inOpen.countDown()
                release.await()
                events += "open-end"
            } else {
                events += "second-call"
            }
            database
        }
        val helper = GuardedOpenHelper(delegate) { events += "guard" }
        val opener = Thread { helper.writableDatabase }.apply { start() }
        inOpen.await()
        val caller = Thread { helper.writableDatabase }.apply { start() }
        Thread.sleep(100)
        // The late caller (Room's inTransaction() check, on main) has not reached the framework helper.
        assertThat(events).containsExactly("guard", "open-start").inOrder()
        release.countDown()
        opener.join(5_000)
        caller.join(5_000)
        assertThat(events).containsExactly("guard", "open-start", "open-end", "second-call").inOrder()
    }
}
