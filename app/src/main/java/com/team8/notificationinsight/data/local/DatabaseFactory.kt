package com.team8.notificationinsight.data.local

import android.content.Context
import androidx.room.Room

/** App-scope owner. Repositories and screens borrow the DB and never close it. */
internal class DatabaseFactory private constructor(context: Context, private val fileName: String) : AutoCloseable {
    private val applicationContext = context.applicationContext
    private var instance: NotificationInsightDatabase? = null
    private var closed = false

    @Synchronized
    fun get(): NotificationInsightDatabase {
        check(!closed) { "Database owner is closed" }
        return instance ?: Room.databaseBuilder(applicationContext, NotificationInsightDatabase::class.java, fileName)
            .build().also { instance = it }
    }

    /** Only an isolated test/host owner may close after all borrowers have finished. */
    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        instance?.close()
        instance = null
    }

    companion object {
        private var applicationOwner: DatabaseFactory? = null

        /** Process-lifetime instance; no owner/close handle is exposed to the product call site. */
        @Synchronized
        fun get(context: Context): NotificationInsightDatabase {
            val owner = applicationOwner ?: DatabaseFactory(context, NotificationInsightDatabase.FILE_NAME)
                .also { applicationOwner = it }
            return owner.get()
        }

        fun testOwner(context: Context, fileName: String): DatabaseFactory {
            require(fileName.startsWith("notification_insight_test_") && fileName.endsWith(".db")
                && '/' !in fileName && '\\' !in fileName) { "A dedicated test database name is required" }
            return DatabaseFactory(context, fileName)
        }
    }
}
