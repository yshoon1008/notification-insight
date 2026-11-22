package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.AppImportanceEntity
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.KeywordRuleEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomCollectionPreparationTest {
    private lateinit var fixture: DatabaseFixtures
    private lateinit var scope: CoroutineScope
    private lateinit var queue: SerialCommandQueue
    private val context = UserContext("synthetic-a", "synthetic-context")

    @Before fun setUp() {
        fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        queue = SerialCommandQueue(scope)
    }

    @After fun close() = runBlocking {
        queue.close()
        scope.coroutineContext[Job]!!.cancelAndJoin()
        fixture.close()
    }

    @Test fun preparationCommitsOnlyTheTargetUidsOffAndPreservesOtherData() = runBlocking {
        withTimeout(10_000) {
            val uid = context.ownerUid
            fixture.insert(UserPreferencesEntity(uid, true, 4, 9, 10, 30, 10))
            fixture.insert(UserPreferencesEntity("synthetic-b", true, 7, 11, 5, 10, 15))
            fixture.insert(AppPreferencesEntity(uid, "test.app", true, "synthetic label"))
            fixture.insert(AppImportanceEntity(uid, "test.app", AppImportance.HIGH))
            fixture.insert(KeywordRuleEntity(uid, "synthetic-key", "Phrase", "phrase"))
            fixture.insert(DatabaseFixtures.waitingRecord(ownerUid = uid))
            val preferences = fixture.database.preferencesDao()
            val before = checkNotNull(preferences.readSnapshot(uid))
            val other = preferences.readSnapshot("synthetic-b")
            val coordinator = CollectionCoordinator(RoomCollectionPreparationStore(preferences), queue, RoomCollectionControlStore(preferences), ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, UnusedPostedStore, TestResumeGuardStore()) { context }
            assertFalse(coordinator.state.value.effectiveDesired)
            val applied = coordinator.attachContext(context).awaitResult() as CommandResult.Applied
            assertEquals(InitializationState.READY, applied.value.initialization)
            assertEquals(CollectionSettings(setOf("test.app"), false, 5), (applied.value.settings as LoadState.Content).value)
            assertFalse(applied.value.effectiveDesired)
            assertNull(applied.value.activeSessionId)
            assertEquals(before.copy(user = before.user.copy(collectionRequested = false, controlRevision = 5)), preferences.readSnapshot(uid))
            assertEquals(other, preferences.readSnapshot("synthetic-b"))
            assertEquals(1L, fixture.scalar("SELECT count(*) FROM keyword_rules WHERE owner_uid=?", uid))
            assertEquals(1L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", uid))
            assertTrue(coordinator.attachContext(context).awaitResult() is CommandResult.Applied)
            assertTrue(coordinator.retryInitialization(context).awaitResult() is CommandResult.Applied)
            assertEquals(5L, preferences.readSnapshot(uid)!!.user.controlRevision)
        }
    }

    @Test fun corruptStoredSettingsFailPreparationWithoutPublishingReadyOrStoredOn() = runBlocking {
        withTimeout(10_000) {
            fixture.insert(UserPreferencesEntity(context.ownerUid, collectionRequested = true, keywordPoints = 40))
            val preferences = fixture.database.preferencesDao()
            val coordinator = CollectionCoordinator(RoomCollectionPreparationStore(preferences), queue, RoomCollectionControlStore(preferences), ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, UnusedPostedStore, TestResumeGuardStore()) { context }
            val ticket = coordinator.attachContext(context)
            val failed = ticket.awaitResult() as CommandResult.Failed
            assertEquals(AppCode.DATA_INVALID, failed.error.code)
            val state = coordinator.state.value
            assertEquals(InitializationState.FAILED, state.initialization)
            assertFalse(state.effectiveDesired)
            assertTrue(state.settings is LoadState.Error)
            assertEquals(ticket.requestId, state.controlWriteError!!.failedRequestId)
            assertEquals(1L, fixture.scalar("SELECT collection_requested FROM user_preferences WHERE owner_uid=?", context.ownerUid))
        }
    }
}
