package com.team8.notificationinsight.app

import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.fixture.DatabaseFixtures
import com.team8.notificationinsight.platform.access.ListenerConnectionState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthenticatedCollectionRootRoomTest {
    private class Sessions : SessionController {
        override val state = MutableStateFlow<SessionState>(SessionState.SignedOut)
        override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> = error("Synthetic session only")
        override fun signUp(input: SignUpInput): CommandTicket<UserContext> = error("Synthetic session only")
        override fun retrySessionCheck(): CommandTicket<Unit> = error("Synthetic session only")
        override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> = error("Synthetic session only")
    }

    @Test fun factoryUsesTheSuppliedRoomDatabaseAndPreservesOtherOwners(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fixture = DatabaseFixtures(context)
        val parent = SupervisorJob()
        val source = ListenerConnectionState()
        val owner = Any()
        val sessions = Sessions()
        var root: AuthenticatedCollectionRoot? = null
        try {
            withContext(Dispatchers.IO) {
                fixture.insert(UserPreferencesEntity("synthetic-a", collectionRequested = true, controlRevision = 3))
                fixture.insert(UserPreferencesEntity("synthetic-b", collectionRequested = true, controlRevision = 7))
            }
            source.onConnected(owner)
            val runtime = AuthenticatedCollectionRoot.create(context,
                ComponentName(context.packageName, "${context.packageName}.synthetic.Listener"),
                fixture.database, sessions, CoroutineScope(parent + Dispatchers.Default), source)
            root = runtime
            assertSame(runtime.collection, source.currentCapture(owner))
            val a = UserContext("synthetic-a", "synthetic-context")
            sessions.state.value = SessionState.Active(a, SessionEntryReason.SIGN_IN)
            withTimeout(10_000) {
                runtime.collection.state.first { it.context == a && it.initialization == InitializationState.READY }
            }
            val prepared = checkNotNull(fixture.database.preferencesDao().readSnapshot(a.ownerUid))
            val other = checkNotNull(fixture.database.preferencesDao().readSnapshot("synthetic-b"))
            assertFalse(prepared.user.collectionRequested)
            assertEquals(4L, prepared.user.controlRevision)
            assertTrue(other.user.collectionRequested)
            assertEquals(7L, other.user.controlRevision)
            assertFalse(runtime.collection.state.value.effectiveDesired)
            assertNull(runtime.collection.tryAcquirePermit("synthetic.external"))
            runtime.close()
            assertNull(source.currentCapture(owner))
            assertTrue(parent.isActive)
            // The root borrows this DB; it must remain usable after root shutdown.
            assertNotNull(fixture.database.preferencesDao().readSnapshot(a.ownerUid))
        } finally {
            root?.close()
            parent.cancelAndJoin()
            fixture.close()
        }
    }
}
