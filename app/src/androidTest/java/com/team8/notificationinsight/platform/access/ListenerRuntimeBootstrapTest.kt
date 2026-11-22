package com.team8.notificationinsight.platform.access

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.team8.notificationinsight.app.AuthenticatedCollectionRoot
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.collection.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListenerRuntimeBootstrapTest {
    private val user = UserContext("synthetic-service", "synthetic-context")
    private class BootListener(val start: () -> Unit) : NotificationInsightListener() {
        override fun initializeRuntime() = start()
        fun attach(context: Context) { attachBaseContext(context) }
    }
    private class Sessions(initial: SessionState) : SessionController {
        override val state = MutableStateFlow(initial)
        override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> = error("No authentication UI")
        override fun signUp(input: SignUpInput): CommandTicket<UserContext> = error("No authentication UI")
        override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> = error("No authentication UI")
        override fun retrySessionCheck() = completedTicket(CommandResult.Applied(Unit))
    }
    private class Store : CollectionPreparationStore, CollectionControlStore {
        var settings = CollectionSettings(setOf("test.app"), true, 7)
        val reads = AtomicInteger()
        val probes = AtomicInteger()
        override suspend fun readForRestore(ownerUid: String): CollectionSettings { reads.incrementAndGet(); return settings }
        override suspend fun initializeOff(ownerUid: String) = settings.copy(collectionRequested = false).also { settings = it }
        override suspend fun readSettings(ownerUid: String) = settings
        override suspend fun verifyStorage(ownerUid: String): CollectionSettings { probes.incrementAndGet(); return settings }
        override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult = error("Not a control test")
        override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult = error("Not a selection test")
    }
    private inner class Fixture(signedOut: Boolean = false, holdAccess: Boolean = false) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val source = ListenerConnectionState()
        val connectionOwner = Any()
        val store = Store()
        val sessions = Sessions(if (signedOut) SessionState.SignedOut else SessionState.Active(user, SessionEntryReason.PROCESS_RESTORE))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(if (holdAccess) 1 else 0)
        val accessReads = AtomicInteger()
        var builds = 0
        val services = mutableListOf<BootListener>()
        val guards = TestResumeGuardStore().also {
            it.records[user.ownerUid] = ResumeGuardRecord(1, user.ownerUid, ResumeGuardState.ALLOW, 7, "synthetic-stored")
        }
        val root by lazy {
            builds++
            AuthenticatedCollectionRoot(sessions, scope, source, app.packageName, object : NotificationAccessPort {
                override fun readAccessState(): AccessSnapshot {
                    accessReads.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); return AccessSnapshot(true)
                }
                override fun openAccessSettings(): CommandResult<Unit> = error("No screen input")
            }, store, store, UnusedPostedStore, guards)
        }
        init { source.onConnected(connectionOwner) }
        fun create(): BootListener {
            lateinit var service: BootListener
            main { service = BootListener { root; Unit }.also { it.attach(app); it.onCreate(); services += it } }
            return service
        }
        fun destroy(service: BootListener) = main { service.onDestroy(); services.remove(service) }
        suspend fun ready() = withTimeout(10_000) { root.collection.state.first { it.initialization == InitializationState.READY } }
        suspend fun close() {
            release.countDown()
            main { services.toList().forEach { it.onDestroy() }; services.clear() }
            root.close(); scope.coroutineContext[Job]!!.cancelAndJoin()
        }
    }
    private fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    private suspend fun fixture(signedOut: Boolean = false, holdAccess: Boolean = false, block: suspend (Fixture) -> Unit) {
        val f = Fixture(signedOut, holdAccess)
        try { withTimeout(10_000) { block(f) } } finally { f.close() }
    }

    @Test fun serviceCreationWithoutAnActivityStartsPreparationButEarlyCaptureIsBlocked() = runBlocking {
        fixture(holdAccess = true) { f ->
            f.create()
            check(f.entered.await(5, TimeUnit.SECONDS))
            assertEquals(1, f.builds)
            assertSame(f.root.collection, f.source.currentCapture(f.connectionOwner))
            assertNull(f.root.collection.tryAcquirePermit("test.app"))
            f.release.countDown(); f.ready()
            assertTrue(f.root.collection.state.value.effectiveDesired)
            assertNotNull(f.root.collection.tryAcquirePermit("test.app"))
            assertEquals(1, f.store.probes.get())
        }
    }

    @Test fun signedOutServiceDoesNotInventAnOwnerOrReadCollectionSettings() = runBlocking {
        fixture(signedOut = true) { f ->
            f.create()
            assertEquals(1, f.builds)
            assertNull(f.root.collection.state.value.context)
            assertNull(f.root.collection.tryAcquirePermit("test.app"))
            assertEquals(0, f.store.reads.get())
            assertEquals(0, f.accessReads.get())
        }
    }

    @Test fun destroyingAndRecreatingAServiceDoesNotCloseItsProcessOwnerOrPrepareTwice() = runBlocking {
        fixture { f ->
            val service = f.create(); f.ready()
            val collection = f.root.collection
            f.destroy(service)
            assertTrue(f.root.commands.isAvailable)
            assertEquals(user, collection.state.value.context)
            f.create()
            assertSame(collection, f.root.collection)
            assertEquals(1, f.builds)
            assertEquals(1, f.accessReads.get())
            assertEquals(1, f.store.reads.get())
        }
    }
}
