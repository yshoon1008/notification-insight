package com.team8.notificationinsight.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.KeywordDirection
import com.team8.notificationinsight.data.local.entity.AppImportanceEntity
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.KeywordRuleEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.OWNER_A
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.OWNER_B
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.PACKAGE
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.advertisementRecord
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.scoredRecord
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.waitingRecord
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseSchemaTest {
    private lateinit var fixture: DatabaseFixtures

    @Before fun openDatabase() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
    }

    @After fun closeDatabase() = fixture.close()

    @Test fun testOwnerSharesOneInstanceUnderConcurrentAcquisitionAndRejectsUseAfterClose() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "notification_insight_test_${UUID.randomUUID()}.db"
        val owner = DatabaseFactory.testOwner(context, name)
        try {
            val first = owner.get()
            assertSame(first, owner.get())
            val acquired = coroutineScope {
                val gate = CompletableDeferred<Unit>()
                val requests = (1..16).map { async(Dispatchers.Default) { gate.await(); owner.get() } }
                gate.complete(Unit)
                requests.awaitAll()
            }
            acquired.forEach { assertSame(first, it) }
            first.preferencesDao().ensureUser(OWNER_A)
            assertNotNull(first.preferencesDao().readSnapshot(OWNER_A))
            assertNull(first.notificationProjectionDao().findById(OWNER_A, "missing"))
            assertTrue(first.isOpen)
            owner.close()
            assertFalse(first.isOpen)
            assertThrows(IllegalStateException::class.java) { owner.get() }
            owner.close()
        } finally {
            owner.close()
            context.deleteDatabase(name)
            assertFalse(context.getDatabasePath(name).exists())
        }
    }

    @Test fun reopeningATestFilePreservesBothOwnersAndDoesNotInitializeOff() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "notification_insight_test_${UUID.randomUUID()}.db"
        try {
            val before = DatabaseFactory.testOwner(context, name).use { owner ->
                DatabaseFixtures(context, owner.get()).use { file ->
                    file.insert(UserPreferencesEntity(OWNER_A, true, 4, 9, 10, 30, 10))
                    file.insert(UserPreferencesEntity(OWNER_B, true, 15, 19, 5, 10, 15))
                    for (uid in listOf(OWNER_A, OWNER_B)) {
                        file.insert(AppPreferencesEntity(uid, PACKAGE, true, "synthetic label"))
                        file.insert(AppImportanceEntity(uid, PACKAGE, AppImportance.HIGH))
                        file.insert(KeywordRuleEntity(uid, "same-key", "Phrase", "phrase"))
                    }
                    file.insert(scoredRecord(OWNER_A, "same-record"))
                    file.insert(advertisementRecord(OWNER_B, "same-record"))
                    file.close()
                    // Borrower shutdown must leave the actual file owner usable.
                    assertTrue(owner.get().isOpen)
                    listOf(OWNER_A, OWNER_B).map { checkNotNull(owner.get().preferencesDao().readSnapshot(it)) }
                }
            }
            assertTrue(context.getDatabasePath(name).exists())
            DatabaseFactory.testOwner(context, name).use { owner ->
                val db = owner.get()
                val after = listOf(OWNER_A, OWNER_B).map { checkNotNull(db.preferencesDao().readSnapshot(it)) }
                assertEquals(before, after)
                assertTrue(after.all { it.user.collectionRequested })
                assertEquals(scoredRecord(OWNER_A, "same-record"), db.notificationProjectionDao().findById(OWNER_A, "same-record")!!.record)
                assertEquals(advertisementRecord(OWNER_B, "same-record"), db.notificationProjectionDao().findById(OWNER_B, "same-record")!!.record)
                val file = DatabaseFixtures(context, db)
                assertEquals(2L, file.scalar("SELECT count(*) FROM keyword_rules"))
                assertEquals(2L, file.scalar("SELECT count(*) FROM notification_records"))
            }
        } finally {
            context.deleteDatabase(name)
            assertFalse(context.getDatabasePath(name).exists())
        }
    }

    @Test fun isolatedTestOwnersCannotAcquireTheProductFileOrPathNames() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (name in listOf(NotificationInsightDatabase.FILE_NAME, "notification_insight_test_../other.db", "notification_insight_test_..\\other.db")) {
            assertThrows(IllegalArgumentException::class.java) { DatabaseFactory.testOwner(context, name) }
        }
    }

    @Test fun generatedSchemaMatchesTheFiveTablesAndLiveColumns() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val json = assets.open("com.team8.notificationinsight.data.local.NotificationInsightDatabase/1.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        assertEquals(1, json.getInt("version"))
        val expectedTables = setOf("user_preferences", "app_preferences", "app_importance", "keyword_rules", "notification_records")
        val tables = mutableSetOf<String>()
        fixture.sqlite.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                if (name !in setOf("room_master_table", "android_metadata", "room_table_modification_log")) tables += name
            }
        }
        assertEquals(expectedTables, tables)
        assertEquals(5, json.getJSONArray("entities").length())
        var columnCount = 0
        val entities = json.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            val exported = (0 until fields.length()).associate { index ->
                val field = fields.getJSONObject(index)
                field.getString("columnName") to Triple(
                    field.getString("affinity"), field.optBoolean("notNull", false),
                    if (field.has("defaultValue") && !field.isNull("defaultValue")) field.getString("defaultValue") else null,
                )
            }
            val live = mutableMapOf<String, Triple<String, Boolean, String?>>()
            fixture.sqlite.query("PRAGMA table_info(`${entity.getString("tableName")}`)").use { cursor ->
                while (cursor.moveToNext()) live[cursor.getString(1)] = Triple(cursor.getString(2), cursor.getInt(3) == 1, cursor.getString(4))
            }
            assertEquals(exported, live)
            columnCount += live.size
        }
        assertEquals(48, columnCount)
        assertEquals(1, json.getJSONArray("views").length())
        assertEquals("notification_projection", json.getJSONArray("views").getJSONObject(0).getString("viewName"))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM sqlite_master WHERE type='view' AND name='notification_projection'"))
        assertEquals(1L, fixture.scalar("PRAGMA user_version"))
    }

    @Test fun everyChildUsesOnlyTheOwnerForeignKeyWithRestrictAndNoAction() {
        for (table in listOf("app_preferences", "app_importance", "keyword_rules", "notification_records")) {
            fixture.sqlite.query("PRAGMA foreign_key_list(`$table`)").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("user_preferences", cursor.getString(2))
                assertEquals("owner_uid", cursor.getString(3))
                assertEquals("owner_uid", cursor.getString(4))
                assertEquals("NO ACTION", cursor.getString(5))
                assertEquals("RESTRICT", cursor.getString(6))
                assertFalse(cursor.moveToNext())
            }
        }
        assertEquals(1L, fixture.scalar("PRAGMA foreign_keys"))
    }

    @Test fun allChildrenRejectOrphansAndAnyChildRestrictsParentDeletion() {
        val childWriters: List<(String) -> Unit> = listOf(
            { fixture.insert(AppPreferencesEntity(it, PACKAGE)) },
            { fixture.insert(AppImportanceEntity(it, PACKAGE, AppImportance.HIGH)) },
            { fixture.insert(KeywordRuleEntity(it, "key", "phrase", "phrase")) },
            { fixture.insert(waitingRecord(it)) },
        )
        childWriters.forEachIndexed { index, write ->
            val owner = "synthetic-parent-$index"
            assertThrows(SQLiteConstraintException::class.java) { write(owner) }
            fixture.insert(UserPreferencesEntity(owner))
            write(owner)
            assertThrows(SQLiteConstraintException::class.java) {
                fixture.sqlite.execSQL("DELETE FROM user_preferences WHERE owner_uid = ?", arrayOf(owner))
            }
            assertThrows(SQLiteConstraintException::class.java) {
                fixture.sqlite.execSQL("UPDATE user_preferences SET owner_uid = ? WHERE owner_uid = ?", arrayOf("changed-$owner", owner))
            }
        }
    }

    @Test fun compositeKeysRejectSameOwnerDuplicatesButAllowOtherOwners() = runBlocking {
        fixture.insert(UserPreferencesEntity(OWNER_A))
        fixture.insert(UserPreferencesEntity(OWNER_B))
        assertThrows(SQLiteConstraintException::class.java) { fixture.insert(UserPreferencesEntity(OWNER_A)) }
        val childWriters: List<(String) -> Unit> = listOf(
            { fixture.insert(AppPreferencesEntity(it, PACKAGE)) },
            { fixture.insert(AppImportanceEntity(it, PACKAGE, AppImportance.LOW)) },
            { fixture.insert(KeywordRuleEntity(it, "same-key", "phrase", "phrase")) },
            { fixture.insert(waitingRecord(it, "same-record")) },
        )
        childWriters.forEach { write ->
            write(OWNER_A)
            assertThrows(SQLiteConstraintException::class.java) { write(OWNER_A) }
            write(OWNER_B)
        }
        val dao = fixture.database.notificationProjectionDao()
        assertEquals(OWNER_A, dao.findById(OWNER_A, "same-record")!!.record.ownerUid)
        assertEquals(OWNER_B, dao.findById(OWNER_B, "same-record")!!.record.ownerUid)
        assertNull(dao.findById("synthetic-other-owner", "same-record"))
        assertNull(dao.findById(OWNER_A, "missing-record"))
    }

    @Test fun normalizedKeywordUniquenessIgnoresDirectionAndEnabledState() {
        fixture.insert(UserPreferencesEntity(OWNER_A))
        fixture.insert(UserPreferencesEntity(OWNER_B))
        fixture.insert(KeywordRuleEntity(OWNER_A, "key-1", "Phrase", "phrase"))
        assertThrows(SQLiteConstraintException::class.java) {
            fixture.insert(KeywordRuleEntity(OWNER_A, "key-2", "PHRASE", "phrase", KeywordDirection.DECREASE, false))
        }
        fixture.insert(KeywordRuleEntity(OWNER_B, "key-2", "PHRASE", "phrase", KeywordDirection.DECREASE, false))
    }

    @Test fun importanceAndNotificationRowsDoNotRequireCollectionSelection() {
        fixture.insert(UserPreferencesEntity(OWNER_A))
        fixture.insert(AppImportanceEntity(OWNER_A, PACKAGE, AppImportance.HIGH))
        fixture.insert(waitingRecord(recordId = "record-1"))
        fixture.insert(waitingRecord(recordId = "record-2"))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM app_preferences WHERE owner_uid = ?", OWNER_A))
        assertEquals(2L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid = ? AND system_notification_key = ?", OWNER_A, "synthetic-system-key"))
    }

    @Test fun databaseDefaultsPreserveUnstoredSettingsAndKeywordDefaults() {
        fixture.sqlite.execSQL("INSERT INTO user_preferences (owner_uid) VALUES (?)", arrayOf(OWNER_A))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM user_preferences WHERE owner_uid = ? AND collection_requested=0 AND control_revision=0 AND rules_revision=0 AND keyword_points IS NULL AND app_points IS NULL AND category_points IS NULL", OWNER_A))
        fixture.sqlite.execSQL("INSERT INTO app_preferences (owner_uid, package_name) VALUES (?, ?)", arrayOf(OWNER_A, PACKAGE))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM app_preferences WHERE owner_uid = ? AND collection_enabled=0 AND app_label_cache IS NULL", OWNER_A))
        fixture.sqlite.execSQL("INSERT INTO keyword_rules (owner_uid, keyword_id, phrase, normalized_phrase) VALUES (?, ?, ?, ?)", arrayOf(OWNER_A, "key", "Phrase", "phrase"))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM keyword_rules WHERE owner_uid = ? AND direction='INCREASE' AND enabled=1", OWNER_A))
    }

    @Test fun projectionIsReadOnlyAndOpeningOrReadingDoesNotResetStoredOn() = runBlocking {
        fixture.insert(UserPreferencesEntity(OWNER_A, collectionRequested = true, controlRevision = 4, rulesRevision = 9))
        fixture.insert(waitingRecord())
        assertNotNull(fixture.database.notificationProjectionDao().findById(OWNER_A, "synthetic-record"))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM user_preferences WHERE owner_uid = ? AND collection_requested=1 AND control_revision=4 AND rules_revision=9", OWNER_A))
        assertThrows(android.database.sqlite.SQLiteException::class.java) {
            fixture.sqlite.execSQL("DELETE FROM notification_projection WHERE owner_uid = ?", arrayOf(OWNER_A))
        }
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid = ?", OWNER_A))
    }
}
