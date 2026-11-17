package dev.trackforge.player.app

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.runner.AndroidJUnitRunner
import java.io.File

/** Fresh test-only databases; never delete or migrate the device's real library. */
class IsolatedTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application {
        context.deleteDatabase(TEST_DATABASE)
        return super.newApplication(cl, className, object : ContextWrapper(context) {
            private fun isolatedName(name: String): String =
                if (name == "trackforge.db") TEST_DATABASE else name

            override fun getDatabasePath(name: String): File = context.getDatabasePath(isolatedName(name))

            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            ): SQLiteDatabase = context.openOrCreateDatabase(isolatedName(name), mode, factory)

            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?,
            ): SQLiteDatabase = context.openOrCreateDatabase(isolatedName(name), mode, factory, errorHandler)

            override fun deleteDatabase(name: String): Boolean = context.deleteDatabase(isolatedName(name))
        })
    }

    private companion object {
        const val TEST_DATABASE = "instrumentation-trackforge.db"
    }
}