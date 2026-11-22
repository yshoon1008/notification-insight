package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomCollectionPermitTest {
    @Test fun committedStartAndSelectionManageReadGrantsWithoutStoringNotifications() = runBlocking {
        withTimeout(10_000) {
            val fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val queue = SerialCommandQueue(scope)
            val context = UserContext("synthetic-a", "context-a")
            try {
                fixture.insert(UserPreferencesEntity(context.ownerUid))
                fixture.insert(AppPreferencesEntity(context.ownerUid, "test.a", true))
                fixture.insert(AppPreferencesEntity(context.ownerUid, "test.b", true))
                val dao = fixture.database.preferencesDao()
                val coordinator = CollectionCoordinator(
                    RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao),
                    ApplicationProvider.getApplicationContext<Context>().packageName, UnusedAccessPort, scope, UnusedPostedStore,
                TestResumeGuardStore()) { context }
                coordinator.attachContext(context).awaitResult()
                coordinator.environmentChanged(context, true, true).awaitResult()
                assertNull(coordinator.tryAcquirePermit("test.a"))
                coordinator.requestStart(context).awaitResult()
                val a = checkNotNull(coordinator.tryAcquirePermit("test.a"))
                val b = checkNotNull(coordinator.tryAcquirePermit("test.b"))
                assertEquals(coordinator.state.value.activeSessionId, a.collectionSessionId)
                assertTrue(dao.readSnapshot(context.ownerUid)!!.user.collectionRequested)
                coordinator.setSelectedApps(context, setOf("test.b")).awaitResult()
                assertEquals(CaptureIgnoreReason.UNSELECTED, coordinator.validateCapturePermit(a, "test.a"))
                assertSame(b, coordinator.tryAcquirePermit("test.b"))
                coordinator.setSelectedApps(context, setOf("test.a", "test.b")).awaitResult()
                assertEquals(CaptureIgnoreReason.STALE_PERMIT, coordinator.validateCapturePermit(a, "test.a"))
                coordinator.requestStop(context).awaitResult()
                assertNull(coordinator.tryAcquirePermit("test.b"))
                assertFalse(dao.readSnapshot(context.ownerUid)!!.user.collectionRequested)
                assertEquals(0L, fixture.scalar("SELECT count(*) FROM notification_records WHERE owner_uid=?", context.ownerUid))
            } finally {
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
                fixture.close()
            }
        }
    }
}
