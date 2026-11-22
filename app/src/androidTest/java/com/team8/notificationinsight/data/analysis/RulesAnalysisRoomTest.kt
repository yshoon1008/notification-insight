package com.team8.notificationinsight.data.analysis

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.analysis.RuleBasedImportanceAnalyzer
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.collection.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.*
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.data.records.NotificationRecordMapper
import com.team8.notificationinsight.data.rules.*
import com.team8.notificationinsight.data.settings.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RulesAnalysisRoomTest {
    private val a = UserContext("synthetic-a", "context-a")
    private val b = UserContext("synthetic-b", "context-b")
    private lateinit var fixture: DatabaseFixtures
    private lateinit var scope: CoroutineScope
    private lateinit var queue: SerialCommandQueue
    private lateinit var auth: MutableStateFlow<UserContext?>
    private lateinit var commands: RuleCommands
    private lateinit var rules: LocalRuleRepository
    private lateinit var store: RoomAnalysisStore
    private val analyzer = RuleBasedImportanceAnalyzer()
    @Before fun setup(): Unit = runBlocking {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        withContext(Dispatchers.IO) {
            fixture.insert(UserPreferencesEntity(a.ownerUid)); fixture.insert(UserPreferencesEntity(b.ownerUid))
        }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        queue = SerialCommandQueue(scope)
        auth = MutableStateFlow(a)
        commands = RuleCommands(queue, { auth.value }, auth)
        val db = fixture.database
        val importance = AppImportanceSettings(RoomAppImportanceStore(db.preferencesDao(), db.rulesDao()), commands)
        rules = LocalRuleRepository(RoomKeywordStore(db.rulesDao()), importance, commands)
        store = RoomAnalysisStore(db.analysisDao(), db.preferencesDao(), db.rulesDao(), RuleBasedImportanceAnalyzer.ALGORITHM_VERSION, analyzer)
    }
    @After fun close(): Unit = runBlocking { queue.close(); scope.coroutineContext[Job]!!.cancelAndJoin(); fixture.close() }
    private suspend fun seed(row: NotificationRecordEntity) = withContext(Dispatchers.IO) { fixture.insert(row) }
    private suspend fun revision(uid: String = a.ownerUid) = fixture.database.preferencesDao().readSnapshot(uid)!!.user.rulesRevision
    private suspend fun input(id: String = "record") = (store.prepareAnalysis(RecordRef(a.ownerUid, id)) as AnalysisPreparation.Ready).input
    private suspend fun row(id: String = "record", uid: String = a.ownerUid) = fixture.database.analysisDao().find(uid, id)!!
    private suspend fun completed(id: String = "record", after: Long = -1): NotificationRecordEntity = withTimeout(10_000) {
        fixture.database.notificationProjectionDao().observeById(a.ownerUid, id).first {
            it?.record?.let { r -> r.analysisStatus == AnalysisStatus.COMPLETED && r.analysisGeneration > after } == true
        }!!.record
    }

    @Test fun keywordCrudEnforcesNormalizationUniquenessAndActualRevisionChanges(): Unit = runBlocking {
        val created = (rules.createKeyword(a, KeywordDraft("  Exam  ")).awaitResult() as CommandResult.Applied).value
        assertEquals("Exam", created.phrase); assertEquals("exam", created.normalizedPhrase)
        assertEquals(1L, revision())
        assertEquals(AppCode.DUPLICATE_KEYWORD, (rules.createKeyword(a, KeywordDraft("EXAM", KeywordDirection.DECREASE, false)).awaitResult() as CommandResult.Rejected).reason.code)
        rules.setKeywordEnabled(a, created.ref.keywordId, false).awaitResult()
        assertEquals(2L, revision())
        rules.setKeywordEnabled(a, created.ref.keywordId, false).awaitResult()
        assertEquals(2L, revision())
        rules.deleteKeyword(a, created.ref.keywordId).awaitResult()
        assertEquals(3L, revision())
        assertEquals(AppCode.NOT_FOUND, (rules.updateKeyword(a, created.ref.keywordId, KeywordPatch(phrase="changed")).awaitResult() as CommandResult.Rejected).reason.code)
        assertTrue(fixture.database.rulesDao().read(a.ownerUid).keywords.isEmpty())
        assertEquals(0L, revision(b.ownerUid))
    }

    @Test fun keywordAndRevisionRollBackTogetherAndStaleCommandsDoNotReachANewOwner(): Unit = runBlocking {
        withContext(Dispatchers.IO) { fixture.failUserUpdate("rules_revision") }
        assertTrue(rules.createKeyword(a, KeywordDraft("synthetic")).awaitResult() is CommandResult.Failed)
        assertTrue(fixture.database.rulesDao().read(a.ownerUid).keywords.isEmpty())
        assertEquals(0L, revision())
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        assertTrue(queue.trySubmit({ entered.complete(Unit); release.await() }, {}))
        entered.await()
        val late = rules.createKeyword(a, KeywordDraft("late"))
        auth.value = b; release.complete(Unit)
        assertEquals(CommandResult.Superseded, late.awaitResult())
        assertEquals(AppCode.STALE_CONTEXT, (rules.createKeyword(a, KeywordDraft("old")).awaitResult() as CommandResult.Rejected).reason.code)
        assertTrue(fixture.database.rulesDao().read(b.ownerUid).keywords.isEmpty())
    }

    @Test fun settingsStoresPreserveCollectionAndOnlyBumpEffectiveRuleChanges(): Unit = runBlocking {
        val db = fixture.database
        db.preferencesDao().setSelectedPackages(a.ownerUid, 0, setOf("synthetic.app"))
        val before = db.preferencesDao().readSnapshot(a.ownerUid)!!
        db.preferencesDao().setCollectionRequested(a.ownerUid, before.user.controlRevision, true)
        val scoring = LocalScoringSettingsRepository(RoomScoringSettingsStore(db.preferencesDao(), db.rulesDao()), commands)
        scoring.setScoring(a, ScoringSettings.DEFAULT).awaitResult()
        assertEquals(0L, revision())
        rules.setAppImportance(a, "synthetic.app", AppImportance.HIGH).awaitResult()
        rules.setAppImportance(a, "synthetic.app", AppImportance.HIGH).awaitResult()
        assertEquals(1L, revision())
        rules.setAppImportance(a, "synthetic.app", AppImportance.NORMAL).awaitResult()
        val after = db.preferencesDao().readSnapshot(a.ownerUid)!!
        assertEquals(2L, after.user.rulesRevision)
        assertTrue(after.user.collectionRequested)
        assertEquals(setOf("synthetic.app"), after.selectedPackages)
    }

    @Test fun analysisUsesTheOriginalAtomicRulesAndPreservesManualAndRemovalFields(): Unit = runBlocking {
        val keyword = (rules.createKeyword(a, KeywordDraft("과제")).awaitResult() as CommandResult.Applied).value
        rules.setAppImportance(a, DatabaseFixtures.PACKAGE, AppImportance.HIGH).awaitResult()
        seed(DatabaseFixtures.waitingRecord(a.ownerUid, "record").copy(title="과제", notificationCategory="msg",
            userImportance=UserImportance.NORMAL, removedObservedAt=2_000, removalReason=2, removalElapsedMs=100))
        val original = input()
        rules.deleteKeyword(a, keyword.ref.keywordId).awaitResult()
        rules.setAppImportance(a, DatabaseFixtures.PACKAGE, AppImportance.LOW).awaitResult()
        assertEquals(ApplyOutcome.APPLIED, store.applyAnalysis(original, analyzer.analyze(original)))
        val saved = row()
        assertEquals(95, saved.analysisScore)
        assertEquals(original.rulesRevision, saved.analysisRulesRevision)
        assertEquals(AppImportance.HIGH, saved.analysisAppImportance)
        assertEquals(UserImportance.NORMAL, saved.userImportance)
        assertEquals(2, saved.removalReason); assertEquals(100L, saved.removalElapsedMs)
        val view = fixture.database.notificationProjectionDao().findById(a.ownerUid, "record")!!
        val mapped = NotificationRecordMapper().map(view, a.ownerUid, 3_000)
        assertEquals(AutoImportance.NORMAL, mapped.finalImportance)
        assertEquals(keyword.phrase, mapped.automaticAnalysis!!.reasons.matchedKeywords.single().phrase)
    }

    @Test fun contentUpdateAndDeletionRejectDelayedResultsWithoutReinsertion(): Unit = runBlocking {
        val initial = DatabaseFixtures.waitingRecord(a.ownerUid, "record")
        seed(initial)
        val old = input()
        val content = old.content
        val write = PostedRecordWrite(old.attempt.ref, false,
            PostedObservation(initial.systemNotificationKey, content.packageName, null, "new title", null, false, false, 2_000, 10), 1)
        assertEquals(PostedWriteResult.UPDATED, RoomPostedNotificationStore(fixture.database.notificationWriteDao()).writePosted(write))
        assertEquals(ApplyOutcome.IGNORED_STALE, store.applyAnalysis(old, analyzer.analyze(old)))
        val next = input()
        fixture.database.notificationWriteDao().deleteRecords(a.ownerUid, "record")
        assertEquals(ApplyOutcome.IGNORED_MISSING, store.applyAnalysis(next, analyzer.analyze(next)))
        assertNull(fixture.database.analysisDao().find(a.ownerUid, "record"))
    }

    @Test fun advertisementKeepsNullScoreAndExcludedRecordsNeverStart(): Unit = runBlocking {
        seed(DatabaseFixtures.waitingRecord(a.ownerUid, "record").copy(title=" (광고) synthetic"))
        val original = input()
        val output = analyzer.analyze(original)
        store.applyAnalysis(original, output)
        assertNull(row().analysisScore)
        assertEquals(AutoImportance.NORMAL, row().autoImportance)
        assertEquals(output.reasons, com.team8.notificationinsight.data.records.AnalysisReasonsReader.decode(row().analysisReasonJson!!))
        seed(DatabaseFixtures.waitingRecord(a.ownerUid, "excluded").copy(isOngoing=true, analysisStatus=AnalysisStatus.EXCLUDED))
        assertEquals(AnalysisPreparation.Skipped(AppCode.NOT_ANALYZABLE), store.prepareAnalysis(RecordRef(a.ownerUid, "excluded")))
        assertEquals(0L, row("excluded").analysisGeneration)
    }

    @Test fun recoveryIsUidScopedAndRejectsAnInterruptedGenerationsResult(): Unit = runBlocking {
        seed(DatabaseFixtures.waitingRecord(a.ownerUid, "record"))
        seed(DatabaseFixtures.waitingRecord(b.ownerUid, "other").copy(analysisStatus=AnalysisStatus.RUNNING, analysisGeneration=4))
        val original = input()
        store.recoverInterruptedAnalysis(a)
        assertEquals(AnalysisStatus.FAILED, row().analysisStatus)
        assertEquals(AppCode.ANALYSIS_INTERRUPTED, row().analysisErrorCode)
        assertEquals(original.attempt.generation + 1, row().analysisGeneration)
        assertEquals(AnalysisStatus.RUNNING, row("other", b.ownerUid).analysisStatus)
        assertEquals(ApplyOutcome.IGNORED_STALE, store.applyAnalysis(original, analyzer.analyze(original)))
    }

    @Test fun runnerAutomaticallyAnalyzesWaitingRecordsButRuleEditsNeedExplicitReanalysis(): Unit = runBlocking {
        val keyword = (rules.createKeyword(a, KeywordDraft("과제")).awaitResult() as CommandResult.Applied).value
        seed(DatabaseFixtures.waitingRecord(a.ownerUid, "record").copy(title="과제"))
        val runner = AnalysisRunner(store, fixture.database.analysisDao(), analyzer, commands, scope)
        val first = completed()
        assertEquals(70, first.analysisScore)
        assertEquals(AnalysisPreparation.Skipped(AppCode.BUSY), store.prepareAnalysis(RecordRef(a.ownerUid, "record"),
            AnalysisAttemptRef(RecordRef(a.ownerUid, "record"), first.contentVersion, 0)))
        rules.updateKeyword(a, keyword.ref.keywordId, KeywordPatch(direction=KeywordDirection.DECREASE)).awaitResult()
        commands.submit(a) { CommandResult.Applied(Unit) }.awaitResult()
        assertEquals(first.analysisGeneration, row().analysisGeneration)
        assertTrue(runner.retryAnalysis(a, "record").awaitResult() is CommandResult.Applied)
        val next = completed(after=first.analysisGeneration)
        assertEquals(0, next.analysisScore)
        assertEquals(AutoImportance.NORMAL, next.autoImportance)
    }
}
