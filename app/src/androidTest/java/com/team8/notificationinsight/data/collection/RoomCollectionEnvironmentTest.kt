package com.team8.notificationinsight.data.collection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.platform.access.ListenerConnectionState
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomCollectionEnvironmentTest {
    @Test fun environmentRefreshUsesCommittedUidSettingsAndRevocationPersistsOff() = runBlocking {
        withTimeout(10_000) {
            val fixture = DatabaseFixtures(ApplicationProvider.getApplicationContext<Context>())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val queue = SerialCommandQueue(scope)
            val context = UserContext("synthetic-a", "context-a")
            var binding: AutoCloseable? = null
            try {
                fixture.insert(UserPreferencesEntity(context.ownerUid))
                fixture.insert(AppPreferencesEntity(context.ownerUid, "test.app", true, "synthetic label"))
                fixture.insert(UserPreferencesEntity("synthetic-b", true, 4))
                val dao = fixture.database.preferencesDao()
                val other = dao.readSnapshot("synthetic-b")
                var granted = true
                val access = object : NotificationAccessPort {
                    override fun readAccessState() = AccessSnapshot(granted)
                    override fun openAccessSettings(): CommandResult<Unit> = error("Must not open settings")
                }
                val coordinator = CollectionCoordinator(
                    RoomCollectionPreparationStore(dao), queue, RoomCollectionControlStore(dao),
                    ApplicationProvider.getApplicationContext<Context>().packageName, access, scope, UnusedPostedStore,
                TestResumeGuardStore()) { context }
                val connection = ListenerConnectionState()
                binding = connection.bind(coordinator::listenerConnectionChanged)
                connection.onConnected(Any())
                coordinator.attachContext(context).awaitResult()
                assertTrue(coordinator.state.value.listenerConnected)
                coordinator.refreshEnvironment(context).awaitResult()
                assertFalse(coordinator.state.value.effectiveDesired)
                coordinator.requestStart(context).awaitResult()
                granted = false
                assertTrue(coordinator.refreshEnvironment(context).awaitResult() is CommandResult.Applied)
                assertFalse(coordinator.state.value.effectiveDesired)
                assertFalse(dao.readSnapshot(context.ownerUid)!!.user.collectionRequested)
                granted = true
                coordinator.refreshEnvironment(context).awaitResult()
                assertFalse(coordinator.state.value.effectiveDesired)
                coordinator.requestStart(context).awaitResult()
                val revision = dao.readSnapshot(context.ownerUid)!!.user.controlRevision
                dao.setSelectedPackages(context.ownerUid, revision, emptySet())
                coordinator.refreshEnvironment(context).awaitResult()
                assertEquals(CollectionPrimaryState.APPS_REQUIRED, coordinator.state.value.primaryState)
                assertFalse(coordinator.state.value.effectiveDesired)
                assertEquals(other, dao.readSnapshot("synthetic-b"))
            } finally {
                binding?.close()
                queue.close()
                scope.coroutineContext[Job]!!.cancelAndJoin()
                fixture.close()
            }
        }
    }
}
