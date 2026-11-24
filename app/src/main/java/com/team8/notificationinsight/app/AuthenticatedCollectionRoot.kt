package com.team8.notificationinsight.app

import android.content.ComponentName
import android.content.Context
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.contract.ActiveNotificationPort
import com.team8.notificationinsight.core.contract.SessionController
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.model.CollectionStopReceipt
import com.team8.notificationinsight.core.model.InitializationState
import com.team8.notificationinsight.core.model.SessionState
import com.team8.notificationinsight.core.model.UserContext
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.records.RoomRecordReader
import com.team8.notificationinsight.data.records.LiveRecordProcessing
import com.team8.notificationinsight.data.collection.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.NotificationInsightDatabase
import com.team8.notificationinsight.platform.access.AndroidNotificationAccessPort
import com.team8.notificationinsight.platform.access.ListenerConnectionState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** One application-owned instance. The injected session must be the real authentication owner. */
internal class AuthenticatedCollectionRoot(
    private val sessions: SessionController,
    appScope: CoroutineScope,
    connections: ListenerConnectionState,
    ownPackageName: String,
    access: NotificationAccessPort,
    private val preparation: CollectionPreparationStore,
    control: CollectionControlStore,
    posted: PostedNotificationStore,
    resumeGuards: ResumeGuardStore,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val job = SupervisorJob(requireNotNull(appScope.coroutineContext[Job]))
    private val scope = CoroutineScope(appScope.coroutineContext + job)

    /** Other local writers must reuse this queue instead of creating a second consumer. */
    val commands = SerialCommandQueue(scope)
    val collection = CollectionCoordinator(preparation, commands, control, ownPackageName, access,
        scope, posted, resumeGuards, ::authenticatedContext)
    private val binding = connections.bindCapture(collection)

    internal fun readyContext(): UserContext? = authenticatedContext()?.takeIf {
        collection.state.value.context == it && collection.state.value.initialization == InitializationState.READY
    }
    internal fun readyContexts() = combine(sessions.state, collection.state) { _, _ -> readyContext() }.distinctUntilChanged()

    /** Auth owner only: gate first, then persist the frozen old UID even after SIGNING_OUT. */
    fun stopForSignOut(context: UserContext): CommandTicket<CollectionStopReceipt> =
        collection.stopForSignOut(context)

    /** Supply the same application DB as create(); the final Repository delegates its read side here. */
    fun recordReader(database: NotificationInsightDatabase, calendar: CalendarRefreshSource,
        activeKeys: ActiveNotificationPort): RoomRecordReader =
        RoomRecordReader(database.notificationProjectionDao(), calendar, ::authenticatedContext,
            combine(sessions.state, collection.state) { _, _ -> authenticatedContext() }.distinctUntilChanged(),
            liveProcessing = LiveRecordProcessing(collection, activeKeys))

    init {
        // One auth subscription; the coordinator owns initial environment verification.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            combine(sessions.state, collection.state) { _, _ -> Unit }.collect {
                reconcile()
            }
        }.invokeOnCompletion { close() }
    }

    private fun authenticatedContext(): UserContext? {
        if (closed.get() || !job.isActive) return null
        // Read the latest source, never a cached/queued ACTIVE emission or a DB parent row.
        return (sessions.state.value as? SessionState.Active)?.context
            ?.takeIf { it.ownerUid.isNotBlank() && it.contextId.isNotBlank() }
    }

    private fun reconcile() {
        if (closed.get()) return
        val current = authenticatedContext()
        val attached = collection.state.value.context
        if (current != attached) {
            if (attached != null) collection.detachContext(attached)
            if (current != null) {
                val reason = (sessions.state.value as? SessionState.Active)?.entryReason ?: return
                collection.attachContext(current, reason)
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Gate authentication before unbinding. Never hold the queue gate while acquiring the source.
        binding.close()
        collection.state.value.context?.let { collection.detachContext(it) }
        commands.close()
        scope.cancel()
        // The application owns the supplied database and parent scope; do not close/cancel either.
    }

    companion object {
        /** Call once from the authenticated application composition root, never a sample or screen. */
        fun create(
            context: Context,
            listenerComponent: ComponentName,
            database: NotificationInsightDatabase,
            sessions: SessionController,
            appScope: CoroutineScope,
            connections: ListenerConnectionState = ListenerConnectionState.process,
        ): AuthenticatedCollectionRoot {
            val app = context.applicationContext
            val preferences = database.preferencesDao()
            return AuthenticatedCollectionRoot(sessions, appScope, connections, app.packageName,
                AndroidNotificationAccessPort(app, listenerComponent),
                RoomCollectionPreparationStore(preferences), RoomCollectionControlStore(preferences),
                RoomPostedNotificationStore(database.notificationWriteDao()), AtomicFileResumeGuardStore(app))
        }
    }
}
