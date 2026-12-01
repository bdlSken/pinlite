package dev.pierf.pinlite.data.local

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver

class DatabaseDriverFactory(private val context: Context) {

    fun createDriver(): SqlDriver {
        return AndroidSqliteDriver(
            schema = PinLiteDatabase.Schema,
            context = context.applicationContext,
            name = DATABASE_NAME,
            callback = object : AndroidSqliteDriver.Callback(PinLiteDatabase.Schema) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    super.onConfigure(db)
                    db.setForeignKeyConstraintsEnabled(true)
                }
            }
        )
    }

    private companion object {
        const val DATABASE_NAME = "pinlite.db"
    }
}
