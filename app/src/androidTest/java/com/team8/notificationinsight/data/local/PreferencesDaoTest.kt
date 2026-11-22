package com.team8.notificationinsight.data.local

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.ScoringSettings
import com.team8.notificationinsight.data.local.dao.PreferencesDao
import com.team8.notificationinsight.data.local.dao.PreferencesDataException
import com.team8.notificationinsight.data.local.dao.PreferenceWriteResult
import com.team8.notificationinsight.data.local.entity.AppImportanceEntity
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.KeywordRuleEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.OWNER_A
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.OWNER_B
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.PACKAGE
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures.Companion.waitingRecord
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreferencesDaoTest {
    private lateinit var fixture: DatabaseFixtures
    private lateinit var dao: PreferencesDao

    @Before fun openDatabase() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        dao = fixture.database.preferencesDao()
    }

    @After fun closeDatabase() = fixture.close()

    @Test fun preparingAnAbsentUserCreatesOnlyUnstoredDefaults() = runBlocking {
        assertNull(dao.readSnapshot(OWNER_A))
        assertTrue(dao.ensureUser(OWNER_A) is PreferenceWriteResult.Applied)
        val snapshot = checkNotNull(dao.readSnapshot(OWNER_A))
        assertFalse(snapshot.user.collectionRequested)
        assertEquals(0L, snapshot.user.controlRevision)
        assertEquals(0L, snapshot.user.rulesRevision)
        assertNull(snapshot.storedScoring)
        assertEquals(ScoringSettings.DEFAULT, snapshot.effectiveScoring)
        assertTrue(snapshot.applications.isEmpty())
        assertTrue(snapshot.appImportance.isEmpty())
        assertTrue(dao.ensureUser(OWNER_A) is PreferenceWriteResult.Unchanged)
    }

    @Test fun preparingAnExistingUserPreservesEveryStoredSettingAndChild() = runBlocking {
        seedRichUser()
        val before = dao.readSnapshot(OWNER_A)
        assertTrue(dao.ensureUser(OWNER_A) is PreferenceWriteResult.Unchanged)
        assertEquals(before, dao.readSnapshot(OWNER_A))
        assertChildrenPreserved()
    }

    @Test fun offInitializationCreatesMissingUsersAndChangesOnlyAnExistingOnControl() = runBlocking {
        assertTrue(dao.initializeCollectionOff(OWNER_B) is PreferenceWriteResult.Applied)
        val fresh = checkNotNull(dao.readSnapshot(OWNER_B))
        assertFalse(fresh.user.collectionRequested)
        assertEquals(0L, fresh.user.controlRevision)
        seedRichUser()
        val before = checkNotNull(dao.readSnapshot(OWNER_A))
        assertTrue(dao.initializeCollectionOff(OWNER_A) is PreferenceWriteResult.Applied)
        val expected = before.copy(user = before.user.copy(collectionRequested = false, controlRevision = 5))
        assertEquals(expected, dao.readSnapshot(OWNER_A))
        assertTrue(dao.initializeCollectionOff(OWNER_A) is PreferenceWriteResult.Unchanged)
        assertEquals(expected, dao.readSnapshot(OWNER_A))
        assertEquals(fresh, dao.readSnapshot(OWNER_B))
        assertChildrenPreserved()
    }

    @Test fun ordinaryReadingDoesNotInitializeOrResetStoredOn() = runBlocking {
        seedRichUser()
        val before = checkNotNull(dao.readSnapshot(OWNER_A))
        assertTrue(before.user.collectionRequested)
        assertEquals(before, dao.readSnapshot(OWNER_A))
        assertNull(dao.readSnapshot(OWNER_B))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM user_preferences"))
    }

    @Test fun sqlReadFailuresAreNotReturnedAsMissingOrDefaultSettings(): Unit = runBlocking {
        dao.ensureUser(OWNER_A)
        // Damage only this isolated fixture, so the second child read must fail.
        fixture.sqlite.execSQL("DROP TABLE app_importance")
        assertThrows(android.database.sqlite.SQLiteException::class.java) {
            runBlocking { dao.readSnapshot(OWNER_A) }
        }
    }

    @Test fun collectionRequiresSelectionAndStaleRevisionWinsOverIdenticalValue() = runBlocking {
        dao.ensureUser(OWNER_A)
        assertTrue(dao.setCollectionRequested(OWNER_A, 0, true) is PreferenceWriteResult.InvalidInput)
        assertTrue(dao.setSelectedPackages(OWNER_A, 0, setOf(PACKAGE)) is PreferenceWriteResult.Applied)
        assertTrue(dao.setCollectionRequested(OWNER_A, 1, true) is PreferenceWriteResult.Applied)
        val on = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(2L, on.user.controlRevision)
        assertTrue(dao.setCollectionRequested(OWNER_A, 2, true) is PreferenceWriteResult.Unchanged)
        assertEquals(PreferenceWriteResult.Conflict(2), dao.setCollectionRequested(OWNER_A, 1, true))
        assertEquals(on, dao.readSnapshot(OWNER_A))
        assertTrue(dao.setCollectionRequested(OWNER_A, 2, false) is PreferenceWriteResult.Applied)
        val stopped = checkNotNull(dao.readSnapshot(OWNER_A))
        assertFalse(stopped.user.collectionRequested)
        assertEquals(3L, stopped.user.controlRevision)
        assertEquals(0L, stopped.user.rulesRevision)
        assertEquals(setOf(PACKAGE), stopped.selectedPackages)
    }

    @Test fun selectionUpdatesPreserveRowsCacheImportanceAndStopOnLastDeselection() = runBlocking {
        seedRichUser()
        assertTrue(dao.setSelectedPackages(OWNER_A, 4, setOf(PACKAGE, "test.new.app")) is PreferenceWriteResult.Applied)
        assertEquals(5L, dao.readSnapshot(OWNER_A)!!.user.controlRevision)
        assertTrue(dao.setSelectedPackages(OWNER_A, 5, setOf("test.new.app")) is PreferenceWriteResult.Applied)
        val one = checkNotNull(dao.readSnapshot(OWNER_A))
        assertTrue(one.user.collectionRequested)
        val oldRow = one.applications.single { it.packageName == PACKAGE }
        assertFalse(oldRow.collectionEnabled)
        assertEquals("synthetic label", oldRow.appLabelCache)
        assertEquals(AppImportance.HIGH, one.appImportance[PACKAGE])
        assertEquals(ScoringSettings(10, 30, 10), one.storedScoring)
        assertEquals(9L, one.user.rulesRevision)
        assertEquals(PreferenceWriteResult.Conflict(6), dao.setSelectedPackages(OWNER_A, 5, setOf("test.new.app")))
        assertTrue(dao.setSelectedPackages(OWNER_A, 6, emptySet()) is PreferenceWriteResult.Applied)
        val stopped = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(7L, stopped.user.controlRevision)
        assertFalse(stopped.user.collectionRequested)
        assertEquals(2, stopped.applications.size)
        assertTrue(stopped.selectedPackages.isEmpty())
        assertTrue(dao.setSelectedPackages(OWNER_A, 7, emptySet()) is PreferenceWriteResult.Unchanged)
        assertChildrenPreserved()
    }

    @Test fun importanceCanExistWithoutSelectionAndNormalDeletesOnlyItsRow() = runBlocking {
        dao.ensureUser(OWNER_A)
        assertTrue(dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.NORMAL) is PreferenceWriteResult.Unchanged)
        assertTrue(dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.HIGH) is PreferenceWriteResult.Applied)
        val high = checkNotNull(dao.readSnapshot(OWNER_A))
        assertTrue(high.applications.isEmpty())
        assertEquals(1L, high.user.rulesRevision)
        assertTrue(dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.HIGH) is PreferenceWriteResult.Unchanged)
        fixture.insert(AppPreferencesEntity(OWNER_A, PACKAGE, true, "synthetic label"))
        assertTrue(dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.NORMAL) is PreferenceWriteResult.Applied)
        val normal = checkNotNull(dao.readSnapshot(OWNER_A))
        assertTrue(normal.appImportance.isEmpty())
        assertEquals(setOf(PACKAGE), normal.selectedPackages)
        assertEquals("synthetic label", normal.applications.single().appLabelCache)
        assertEquals(2L, normal.user.rulesRevision)
        assertEquals(0L, normal.user.controlRevision)
    }

    @Test fun writingExplicitDefaultFromUnstoredScoringDoesNotChangeRulesRevision() = runBlocking {
        dao.ensureUser(OWNER_A)
        assertTrue(dao.setScoring(OWNER_A, ScoringSettings.DEFAULT) is PreferenceWriteResult.Applied)
        val explicit = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(ScoringSettings.DEFAULT, explicit.storedScoring)
        assertEquals(0L, explicit.user.rulesRevision)
        assertTrue(dao.setScoring(OWNER_A, ScoringSettings.DEFAULT) is PreferenceWriteResult.Unchanged)
    }

    @Test fun scoringChangesAndDefaultRestorationPreserveOtherRulesAndControl() = runBlocking {
        seedRichUser()
        val before = checkNotNull(dao.readSnapshot(OWNER_A))
        assertTrue(dao.setScoring(OWNER_A, ScoringSettings(50, 0, 20)) is PreferenceWriteResult.Applied)
        val changed = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(10L, changed.user.rulesRevision)
        assertEquals(ScoringSettings(50, 0, 20), changed.storedScoring)
        assertEquals(before.applications, changed.applications)
        assertEquals(before.appImportance, changed.appImportance)
        assertEquals(before.user.controlRevision, changed.user.controlRevision)
        assertEquals(before.user.collectionRequested, changed.user.collectionRequested)
        assertTrue(dao.setScoring(OWNER_A, ScoringSettings.DEFAULT) is PreferenceWriteResult.Applied)
        val restored = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(11L, restored.user.rulesRevision)
        assertEquals(ScoringSettings.DEFAULT, restored.storedScoring)
        assertTrue(dao.setScoring(OWNER_A, ScoringSettings.DEFAULT) is PreferenceWriteResult.Unchanged)
        assertChildrenPreserved()
    }

    @Test fun scoreEndpointsAreAcceptedAndInvalidScoresLeaveEveryColumnUnchanged() = runBlocking {
        dao.ensureUser(OWNER_A)
        for (valid in listOf(ScoringSettings(0, 0, 0), ScoringSettings(50, 50, 20), ScoringSettings(5, 5, 5))) {
            assertTrue(dao.setScoring(OWNER_A, valid) is PreferenceWriteResult.Applied)
            assertEquals(valid, dao.readSnapshot(OWNER_A)!!.storedScoring)
        }
        val before = dao.readSnapshot(OWNER_A)
        for (invalid in listOf(
            ScoringSettings(-5, 20, 5), ScoringSettings(55, 20, 5), ScoringSettings(1, 20, 5),
            ScoringSettings(40, -5, 5), ScoringSettings(40, 55, 5), ScoringSettings(40, 21, 5),
            ScoringSettings(40, 20, -5), ScoringSettings(40, 20, 25), ScoringSettings(40, 20, 1),
        )) {
            assertTrue(dao.setScoring(OWNER_A, invalid) is PreferenceWriteResult.InvalidInput)
            assertEquals(before, dao.readSnapshot(OWNER_A))
        }
    }

    @Test fun invalidWriteIdentifiersAndRevisionsNeverCreateOrModifyUserData() = runBlocking {
        seedRichUser()
        val before = dao.readSnapshot(OWNER_A)
        val calls = mutableListOf<suspend () -> PreferenceWriteResult>()
        for (blank in listOf("", " ")) calls += listOf<suspend () -> PreferenceWriteResult>(
            { dao.ensureUser(blank) }, { dao.initializeCollectionOff(blank) },
            { dao.setCollectionRequested(blank, 0, false) }, { dao.setSelectedPackages(blank, 0, setOf(PACKAGE)) },
            { dao.setAppImportance(blank, PACKAGE, AppImportance.HIGH) }, { dao.setScoring(blank, ScoringSettings.DEFAULT) },
            { dao.setAppImportance(OWNER_A, blank, AppImportance.HIGH) },
            { dao.setSelectedPackages(OWNER_A, 4, setOf(PACKAGE, blank)) },
        )
        calls += listOf<suspend () -> PreferenceWriteResult>(
            { dao.setCollectionRequested(OWNER_A, -1, false) },
            { dao.setSelectedPackages(OWNER_A, -1, setOf(PACKAGE)) },
        )
        for (call in calls) {
            assertTrue(call() is PreferenceWriteResult.InvalidInput)
            assertEquals(before, dao.readSnapshot(OWNER_A))
            assertEquals(1L, fixture.scalar("SELECT count(*) FROM user_preferences"))
            assertChildrenPreserved()
        }
    }

    @Test fun validWritesOnUnpreparedUsersReturnNotFoundWithoutCreatingRows() = runBlocking {
        assertEquals(PreferenceWriteResult.NotFound, dao.setCollectionRequested(OWNER_A, 0, false))
        assertEquals(PreferenceWriteResult.NotFound, dao.setSelectedPackages(OWNER_A, 0, setOf(PACKAGE)))
        assertEquals(PreferenceWriteResult.NotFound, dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.LOW))
        assertEquals(PreferenceWriteResult.NotFound, dao.setScoring(OWNER_A, ScoringSettings.DEFAULT))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM user_preferences"))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM app_preferences"))
        assertEquals(0L, fixture.scalar("SELECT count(*) FROM app_importance"))
    }

    @Test fun allWritesRemainWithinTheirOwnerUid() = runBlocking {
        seedRichUser()
        fixture.insert(UserPreferencesEntity(OWNER_B, true, 20, 30, 5, 10, 15))
        fixture.insert(AppPreferencesEntity(OWNER_B, PACKAGE, true, "other label"))
        fixture.insert(AppImportanceEntity(OWNER_B, PACKAGE, AppImportance.LOW))
        val other = dao.readSnapshot(OWNER_B)
        dao.setSelectedPackages(OWNER_A, 4, emptySet())
        dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.NORMAL)
        dao.setScoring(OWNER_A, ScoringSettings.DEFAULT)
        dao.initializeCollectionOff(OWNER_A)
        assertEquals(other, dao.readSnapshot(OWNER_B))
    }

    @Test fun partiallyNullOrInvalidStoredScoresAreDataErrorsWithoutDefaultFallback() = runBlocking {
        val corrupted = listOf(
            UserPreferencesEntity("partial", keywordPoints = 40),
            UserPreferencesEntity("out-of-range", keywordPoints = 55, appPoints = 20, categoryPoints = 5),
            UserPreferencesEntity("wrong-step", keywordPoints = 40, appPoints = 21, categoryPoints = 5),
            UserPreferencesEntity("category", keywordPoints = 40, appPoints = 20, categoryPoints = 25),
        )
        for (user in corrupted) {
            fixture.insert(user)
            expectDataError { dao.readSnapshot(user.ownerUid) }
            expectDataError { dao.ensureUser(user.ownerUid) }
            expectDataError { dao.setScoring(user.ownerUid, ScoringSettings.DEFAULT) }
        }
    }

    @Test fun invalidStoredVersionsAndNormalImportanceRowsAreDataErrors() = runBlocking {
        fixture.insert(UserPreferencesEntity("negative-control", controlRevision = -1))
        fixture.insert(UserPreferencesEntity("negative-rules", rulesRevision = -1))
        expectDataError { dao.readSnapshot("negative-control") }
        expectDataError { dao.readSnapshot("negative-rules") }
        fixture.insert(UserPreferencesEntity(OWNER_A))
        fixture.insert(AppImportanceEntity(OWNER_A, PACKAGE, AppImportance.NORMAL))
        expectDataError { dao.readSnapshot(OWNER_A) }
    }

    @Test fun simultaneousSelectionRequestsWithTheSameRevisionHaveOneWinner() = runBlocking {
        seedRichUser()
        val results = coroutineScope {
            val gate = CompletableDeferred<Unit>()
            val requests = listOf("test.concurrent.one", "test.concurrent.two").map { name ->
                async(Dispatchers.Default) { gate.await(); dao.setSelectedPackages(OWNER_A, 4, setOf(name)) }
            }
            gate.complete(Unit)
            requests.awaitAll()
        }
        val winner = results.filterIsInstance<PreferenceWriteResult.Applied>().single()
        assertEquals(PreferenceWriteResult.Conflict(5), results.filterIsInstance<PreferenceWriteResult.Conflict>().single())
        val current = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(winner.snapshot, current)
        assertEquals(5L, current.user.controlRevision)
        assertEquals(9L, current.user.rulesRevision)
        assertEquals(2, current.applications.size)
        assertEquals(1, current.selectedPackages.size)
        assertEquals(AppImportance.HIGH, current.appImportance[PACKAGE])
        assertChildrenPreserved()
    }

    @Test fun concurrentControlAndScoringChangesPreserveBothIndependentVersions() = runBlocking {
        seedRichUser()
        val settings = ScoringSettings(50, 0, 20)
        val results = coroutineScope {
            val gate = CompletableDeferred<Unit>()
            val requests = listOf(
                async(Dispatchers.Default) { gate.await(); dao.setSelectedPackages(OWNER_A, 4, setOf("test.concurrent.app")) },
                async(Dispatchers.Default) { gate.await(); dao.setScoring(OWNER_A, settings) },
            )
            gate.complete(Unit)
            requests.awaitAll()
        }
        assertTrue(results.all { it is PreferenceWriteResult.Applied })
        val current = checkNotNull(dao.readSnapshot(OWNER_A))
        assertEquals(5L, current.user.controlRevision)
        assertEquals(10L, current.user.rulesRevision)
        assertEquals(settings, current.storedScoring)
        assertEquals(setOf("test.concurrent.app"), current.selectedPackages)
        assertTrue(current.user.collectionRequested)
        assertEquals(AppImportance.HIGH, current.appImportance[PACKAGE])
        assertChildrenPreserved()
    }

    @Test fun failingTheParentControlWriteRollsBackLastDeselectionAndOff() = runBlocking {
        seedRichUser()
        val before = dao.readSnapshot(OWNER_A)
        fixture.failUserUpdate("control_revision")
        expectSqlWriteFailure { dao.setSelectedPackages(OWNER_A, 4, emptySet()) }
        assertEquals(before, dao.readSnapshot(OWNER_A))
        assertChildrenPreserved()
    }

    @Test fun failingTheRulesRevisionWriteRollsBackImportanceInsertUpdateAndDelete() = runBlocking {
        seedRichUser()
        val before = dao.readSnapshot(OWNER_A)
        fixture.failUserUpdate("rules_revision")
        val writes: List<suspend () -> PreferenceWriteResult> = listOf(
            { dao.setAppImportance(OWNER_A, "test.new.importance", AppImportance.HIGH) },
            { dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.LOW) },
            { dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.NORMAL) },
        )
        for (write in writes) {
            expectSqlWriteFailure(write)
            assertEquals(before, dao.readSnapshot(OWNER_A))
            assertChildrenPreserved()
        }
    }

    @Test fun anAfterUpdateFailureRollsBackAllThreeScoresAndTheRulesRevision() = runBlocking {
        seedRichUser()
        val before = dao.readSnapshot(OWNER_A)
        fixture.failUserUpdate("keyword_points", afterUpdate = true)
        expectSqlWriteFailure { dao.setScoring(OWNER_A, ScoringSettings(50, 0, 20)) }
        assertEquals(before, dao.readSnapshot(OWNER_A))
        assertChildrenPreserved()
    }

    @Test fun exhaustedControlRevisionFailsBeforeChangingAnySelection() = runBlocking {
        fixture.insert(UserPreferencesEntity(OWNER_A, true, Long.MAX_VALUE, 9, 10, 30, 10))
        fixture.insert(AppPreferencesEntity(OWNER_A, PACKAGE, true, "synthetic label"))
        val before = dao.readSnapshot(OWNER_A)
        val writes: List<suspend () -> PreferenceWriteResult> = listOf(
            { dao.initializeCollectionOff(OWNER_A) },
            { dao.setCollectionRequested(OWNER_A, Long.MAX_VALUE, false) },
            { dao.setSelectedPackages(OWNER_A, Long.MAX_VALUE, emptySet()) },
        )
        for (write in writes) {
            expectRevisionOverflow(write)
            assertEquals(before, dao.readSnapshot(OWNER_A))
        }
    }

    @Test fun exhaustedRulesRevisionCannotWrapOrWriteAnImportanceChild() = runBlocking {
        fixture.insert(UserPreferencesEntity(OWNER_A, rulesRevision = Long.MAX_VALUE))
        val before = dao.readSnapshot(OWNER_A)
        expectRevisionOverflow { dao.setAppImportance(OWNER_A, PACKAGE, AppImportance.HIGH) }
        assertEquals(before, dao.readSnapshot(OWNER_A))
        expectRevisionOverflow { dao.setScoring(OWNER_A, ScoringSettings(0, 0, 0)) }
        assertEquals(before, dao.readSnapshot(OWNER_A))
        // Saving an explicit representation of the same effective defaults needs no increment.
        assertTrue(dao.setScoring(OWNER_A, ScoringSettings.DEFAULT) is PreferenceWriteResult.Applied)
        assertEquals(Long.MAX_VALUE, dao.readSnapshot(OWNER_A)!!.user.rulesRevision)
        assertTrue(dao.readSnapshot(OWNER_A)!!.appImportance.isEmpty())
    }

    private suspend fun expectSqlWriteFailure(action: suspend () -> PreferenceWriteResult) {
        try {
            action()
            fail("A failed statement must propagate outside the transaction")
        } catch (_: SQLiteException) {
            // Inspect committed state after the transaction has exited, without logging SQL.
        }
    }

    private suspend fun expectRevisionOverflow(action: suspend () -> PreferenceWriteResult) {
        try {
            action()
            fail("An exhausted revision must not wrap")
        } catch (_: ArithmeticException) {
            // The caller receives failure; no automatic retry or commit is assumed.
        }
    }

    private fun seedRichUser() {
        fixture.insert(UserPreferencesEntity(OWNER_A, true, 4, 9, 10, 30, 10))
        fixture.insert(AppPreferencesEntity(OWNER_A, PACKAGE, true, "synthetic label"))
        fixture.insert(AppImportanceEntity(OWNER_A, PACKAGE, AppImportance.HIGH))
        fixture.insert(KeywordRuleEntity(OWNER_A, "synthetic-keyword", "Synthetic", "synthetic"))
        fixture.insert(waitingRecord())
    }

    private fun assertChildrenPreserved() {
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM keyword_rules WHERE owner_uid=?", OWNER_A))
        assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", OWNER_A))
    }

    private suspend fun expectDataError(action: suspend () -> Unit) {
        try {
            action()
            fail("Corrupt preferences must not become defaults")
        } catch (error: PreferencesDataException) {
            assertEquals(com.team8.notificationinsight.core.model.AppCode.DATA_INVALID, error.code)
        }
    }
}
