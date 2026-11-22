package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandCompletion
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.CollectionController
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.contract.NotificationCapturePort
import com.team8.notificationinsight.core.contract.completedTicket
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * Runtime owner for preparation, control and event admission. The authenticated root supplies contexts/environment.
 * authenticatedContext must read that auth owner's current state without SDK calls or IO.
 */
internal class CollectionCoordinator(
    private val store: CollectionPreparationStore,
    private val commands: SerialCommandQueue,
    private val controlStore: CollectionControlStore,
    private val ownPackageName: String,
    private val accessPort: NotificationAccessPort,
    private val environmentScope: CoroutineScope,
    private val postedStore: PostedNotificationStore,
    resumeGuardStore: ResumeGuardStore,
    private val authenticatedContext: () -> UserContext?,
) : CollectionController, NotificationCapturePort, com.team8.notificationinsight.core.contract.LiveObservationSource {
    private class Attempt(
        val context: UserContext, val entryReason: SessionEntryReason,
        val environmentVersion: Any, val guardCheckpoint: ResumeGuardWrites.Request?,
    ) {
        val completion = CommandCompletion<CollectionSnapshot>()
    }

    private class ControlIntent(val context: UserContext, val kind: ControlWriteKind, val requestId: String) {
        var guard: ResumeGuardWrites.Request? = null
        var blockConfirmed: Boolean? = null
    }

    private class ControlAttempt(
        val context: UserContext,
        val kind: ControlWriteKind,
        val completion: CommandCompletion<CollectionSnapshot> = CommandCompletion(),
        val recoveryBlockId: String? = null,
    ) {
        val intent = ControlIntent(context, kind, completion.ticket.requestId)
        var finished = false // Access only under admissionLock; identity is the latest runtime order.
        var storageVerified = false
        var stopDbDone = false
        var stopDbError: AppError? = null
        var committedSettings: CollectionSettings? = null
    }

    private class SelectionAttempt(val context: UserContext, val packages: Set<String>) {
        val completion = CommandCompletion<CollectionSnapshot>()
        var stopDbDone = false
        var stopDbError: AppError? = null
        var committedSettings: CollectionSettings? = null
        val stopIntent = if (packages.isEmpty()) ControlIntent(context, ControlWriteKind.STOP, completion.ticket.requestId) else null
    }

    private class EnvironmentAttempt(val context: UserContext) {
        val completion = CommandCompletion<CollectionSnapshot>()
        var delegatedToStop = false // Under admissionLock; STOP then owns the same ticket's completion.
    }

    private class RecoveryAttempt(val context: UserContext, val blockId: String) {
        val completion = CommandCompletion<CollectionSnapshot>()
    }

    private class PostCommand(
        val context: UserContext, val connection: PostedConnection,
        val first: Boolean, val observation: PostedObservation,
    ) { var finished = false }

    private class RemovalCommand(
        val context: UserContext, val connection: PostedConnection,
        val observation: RemovedObservation, val elapsedMillis: Long?,
    ) { var finished = false }

    private class DeleteCommand(val context: UserContext, val recordId: String?) {
        val completion = CommandCompletion<DeleteReceipt>()
        var finished = false
    }

    private val lock = commands.admissionLock
    private val guards = ResumeGuardWrites(resumeGuardStore, environmentScope, lock)
    private val mutableState = CollectionRuntimeState(lock, ownPackageName, authenticatedContext) { commands.isAvailable }
    override fun readCurrent(context: UserContext): CommandResult<CurrentObservationState> = synchronized(lock) {
        mutableState.value = mutableState.value
        val current = mutableState.observations.value
        if (authenticatedContext() != context || mutableState.value.context != context || current == null)
            CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)) else CommandResult.Applied(current)
    }

    override fun observe(context: UserContext): kotlinx.coroutines.flow.Flow<LoadState<CurrentObservationState>> =
        mutableState.observations.map {
            when (val current = readCurrent(context)) {
                is CommandResult.Applied -> LoadState.Content(current.value)
                else -> LoadState.Error(AppError(AppCode.STALE_CONTEXT, false))
            }
        }
    override val state: StateFlow<CollectionSnapshot> = mutableState.state
    private var pending: Attempt? = null
    private var latestControl: ControlIntent? = null
    private var pendingControl: ControlAttempt? = null
    private var pendingSelection: SelectionAttempt? = null
    private var pendingEnvironment: EnvironmentAttempt? = null
    private var pendingRecovery: RecoveryAttempt? = null
    private var processListenerConnected = false
    private var environmentVersion = Any()
    private var firstContext = true
    private var contextEntryReason = SessionEntryReason.SIGN_IN

    init { require(ownPackageName.isNotBlank()) }

    fun attachContext(context: UserContext, entryReason: SessionEntryReason = SessionEntryReason.SIGN_IN): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (context.ownerUid.isBlank() || context.contextId.isBlank()) return@synchronized rejected(AppCode.INVALID_INPUT)
        if (!isAuthenticated(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        if (mutableState.value.context == context) {
            return@synchronized when (mutableState.value.initialization) {
                InitializationState.READY -> completedTicket(CommandResult.Applied(mutableState.value))
                InitializationState.PENDING -> rejected(AppCode.BUSY)
                InitializationState.FAILED -> completedTicket(CommandResult.Failed(currentError()))
            }
        }
        pending?.completion?.complete(CommandResult.Superseded)
        pending = null
        supersedeControl()
        supersedeSelection()
        supersedeEnvironment()
        supersedeRecovery()
        contextEntryReason = if (entryReason == SessionEntryReason.PROCESS_RESTORE && !firstContext)
            SessionEntryReason.ACCOUNT_SWITCH else entryReason
        firstContext = false
        // Preparation stays OFF; only the verified first-process restore may reopen it.
        mutableState.value = CollectionSnapshot(context = context, listenerConnected = processListenerConnected)
        beginPreparation(context)
    }

    override fun retryInitialization(context: UserContext): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (mutableState.value.context != context || !isAuthenticated(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        when (mutableState.value.initialization) {
            InitializationState.READY -> completedTicket(CommandResult.Applied(mutableState.value))
            InitializationState.PENDING -> rejected(AppCode.BUSY)
            InitializationState.FAILED -> beginPreparation(context)
        }
    }

    fun detachContext(context: UserContext): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (mutableState.value.context != context) return@synchronized rejected(AppCode.STALE_CONTEXT)
        pending?.completion?.complete(CommandResult.Superseded)
        pending = null
        supersedeControl()
        supersedeSelection()
        supersedeEnvironment()
        supersedeRecovery()
        mutableState.value = CollectionSnapshot()
        completedTicket(CommandResult.Applied(mutableState.value))
    }

    override fun requestStart(context: UserContext): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        mutableState.value.environmentError?.let { return@synchronized completedTicket(CommandResult.Failed(it)) }
        if (pendingEnvironment != null) return@synchronized rejected(AppCode.BUSY)
        if (pendingSelection != null) return@synchronized rejected(AppCode.BUSY)
        startRejection()?.let { return@synchronized rejected(it) }
        val block = mutableState.value.storageBlock
        if (block != null && !block.error.retryable) return@synchronized completedTicket(CommandResult.Failed(block.error))
        if (pendingControl?.kind == ControlWriteKind.START) {
            return@synchronized rejected(AppCode.BUSY)
        }
        submitControl(ControlAttempt(context, ControlWriteKind.START, recoveryBlockId = block?.blockId), stopImmediately = false)
    }

    override fun requestStop(context: UserContext): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        // STOP is valid even during preparation and cannot wait for queue space or DB IO.
        submitControl(ControlAttempt(context, ControlWriteKind.STOP), stopImmediately = true)
    }

    override fun setSelectedApps(context: UserContext, packages: Set<String>): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        if (mutableState.value.initialization != InitializationState.READY || mutableState.value.settings !is LoadState.Content) {
            return@synchronized rejected(AppCode.NOT_INITIALIZED)
        }
        val selected = packages.toSet()
        if (selected.any { it.isBlank() || it == ownPackageName }) return@synchronized rejected(AppCode.INVALID_INPUT)
        if (pendingSelection != null) return@synchronized rejected(AppCode.BUSY)
        val attempt = SelectionAttempt(context, selected)
        val admitted = commands.trySubmit(
            execute = { persistSelection(attempt) },
            unavailable = { failSelection(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)) },
        )
        if (!admitted) {
            attempt.completion.complete(CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)))
        } else {
            pendingSelection = attempt
            // Selection is a normal command: this protective OFF begins only after reservation.
            attempt.stopIntent?.let { registerIntent(it) }
        }
        attempt.completion.ticket
    }

    private suspend fun persistSelection(attempt: SelectionAttempt) {
        try {
            repeat(2) {
                if (!synchronized(lock) { acceptSelection(attempt) }) return
                val current = controlStore.readSettings(attempt.context.ownerUid)
                validateSettings(current)
                if (!synchronized(lock) { acceptSelection(attempt) }) return
                when (val result = controlStore.writeSelected(attempt.context.ownerUid, current.controlRevision, attempt.packages)) {
                    ControlStoreResult.Conflict -> {
                        if (!synchronized(lock) { acceptSelection(attempt) }) return
                    }
                    is ControlStoreResult.Saved -> {
                        validateSettings(result.settings)
                        if (result.settings.selectedPackages != attempt.packages || result.settings.controlRevision < current.controlRevision ||
                            (attempt.packages.isEmpty() && result.settings.collectionRequested)) {
                            throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))
                        }
                        val next = result.settings
                        val allow = synchronized(lock) {
                            if (!acceptSelection(attempt)) return
                            attempt.committedSettings = next.copy(selectedPackages = next.selectedPackages.toSet())
                            if (attempt.stopIntent == null && mutableState.value.effectiveDesired && next.collectionRequested &&
                                mutableState.value.storageBlock == null &&
                                !guards.matches(attempt.context.ownerUid, next.controlRevision)) guards.reserveAllow(attempt.context) else null
                        }
                        if (allow != null && !guards.confirmAllow(allow, next.controlRevision) {
                            isCurrent(attempt.context) && pendingSelection === attempt && mutableState.value.effectiveDesired &&
                                mutableState.value.storageBlock == null && mutableState.value.environmentError == null
                        }) {
                            val stillOn = synchronized(lock) {
                                if (!acceptSelection(attempt)) return
                                mutableState.value.effectiveDesired
                            }
                            if (stillOn) {
                                val error = synchronized(lock) { mutableState.value.environmentError } ?: AppError(AppCode.WRITE_FAILED, true)
                                failSelection(attempt, error)
                                return
                            }
                        }
                        synchronized(lock) {
                            if (!acceptSelection(attempt)) return@synchronized
                            val saved = result.settings.copy(selectedPackages = result.settings.selectedPackages.toSet())
                            val previous = mutableState.value
                            // Commit changes selection, never hydrates runtime ON from stored metadata.
                            val desired = previous.effectiveDesired && saved.collectionRequested && saved.selectedPackages.isNotEmpty()
                            mutableState.value = previous.copy(
                                settings = LoadState.Content(saved),
                                effectiveDesired = desired,
                                activeSessionId = previous.activeSessionId.takeIf { desired },
                                controlWriteError = if (attempt.stopIntent != null && latestControl === attempt.stopIntent) null else previous.controlWriteError,
                            )
                            if (attempt.stopIntent != null) {
                                attempt.stopDbDone = true
                                finishSelectionStop(attempt)
                            } else {
                                pendingSelection = null
                                attempt.completion.complete(CommandResult.Applied(mutableState.value))
                            }
                        }
                        return
                    }
                }
            }
            failSelection(attempt, AppError(AppCode.WRITE_FAILED, true))
        } catch (cancelled: CancellationException) {
            failSelection(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
            throw cancelled
        } catch (failure: CollectionControlException) {
            failSelection(attempt, if (failure.error.code == AppCode.DATA_INVALID) failure.error else AppError(AppCode.WRITE_FAILED, true))
        } catch (_: Exception) {
            failSelection(attempt, AppError(AppCode.WRITE_FAILED, true))
        }
    }

    private fun acceptSelection(attempt: SelectionAttempt): Boolean {
        if (pendingSelection !== attempt) {
            attempt.completion.complete(CommandResult.Superseded)
            return false
        }
        if (!isCurrent(attempt.context)) {
            pending?.completion?.complete(CommandResult.Superseded)
            pending = null
            supersedeControl()
            supersedeSelection()
            supersedeEnvironment()
            supersedeRecovery()
            mutableState.value = CollectionSnapshot()
            return false
        }
        return true
    }

    private fun failSelection(attempt: SelectionAttempt, error: AppError) = synchronized(lock) {
        if (!acceptSelection(attempt)) return@synchronized
        if (attempt.stopIntent != null) {
            if (!attempt.stopDbDone) {
                attempt.stopDbDone = true
                attempt.stopDbError = error
            }
            finishSelectionStop(attempt)
        } else {
            pendingSelection = null
            reportStorageFailure(attempt.context, error)
            attempt.committedSettings?.let { committed ->
                mutableState.value = mutableState.value.copy(settings = LoadState.Content(committed))
            }
            attempt.completion.complete(CommandResult.Failed(error))
        }
    }

    private fun finishSelectionStop(attempt: SelectionAttempt) {
        val intent = attempt.stopIntent ?: return
        if (!attempt.stopDbDone || intent.blockConfirmed == null || pendingSelection !== attempt) return
        pendingSelection = null
        if (latestControl === intent && isCurrent(attempt.context)) {
            mutableState.value = mutableState.value.copy(controlWriteError = attempt.stopDbError?.let {
                ControlWriteFailure(intent.requestId, ControlWriteKind.STOP, it, intent.blockConfirmed != true)
            })
        }
        attempt.completion.complete(attempt.stopDbError?.let { CommandResult.Failed(it) }
            ?: CommandResult.Applied(mutableState.value))
    }

    private fun supersedeSelection() {
        pendingSelection?.completion?.complete(CommandResult.Superseded)
        pendingSelection = null
    }

    override fun retryStopPersistence(context: UserContext, failedRequestId: String): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        val failure = mutableState.value.controlWriteError
        val latest = latestControl
        if (mutableState.value.effectiveDesired || failure?.kind != ControlWriteKind.STOP ||
            failure.failedRequestId != failedRequestId || latest?.kind != ControlWriteKind.STOP ||
            pendingControl != null || latest.requestId != failedRequestId) {
            return@synchronized completedTicket(CommandResult.Superseded)
        }
        // A retry is a normal queued command. Failed reservation must preserve the original failure.
        submitControl(ControlAttempt(context, ControlWriteKind.STOP), stopImmediately = false)
    }

    /** Cached facts from the root/platform owner, never inferred from opening a settings screen. */
    fun environmentChanged(context: UserContext, permissionGranted: Boolean, listenerConnected: Boolean): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        supersedeEnvironment()
        environmentVersion = Any()
        val permissionRevoked = !permissionGranted && (mutableState.value.permissionGranted ||
            (pending != null && contextEntryReason == SessionEntryReason.PROCESS_RESTORE))
        processListenerConnected = listenerConnected
        mutableState.value = mutableState.value.copy(
            permissionGranted = permissionGranted,
            listenerConnected = listenerConnected,
            environmentError = mutableState.value.environmentError.takeIf { permissionGranted },
        )
        if (permissionRevoked) requestStop(context) else completedTicket(CommandResult.Applied(mutableState.value))
    }

    /** Synchronous process callback; permission is never inferred from this fact. */
    override fun listenerConnectionChanged(connected: Boolean) = synchronized(lock) {
        val changed = processListenerConnected != connected
        processListenerConnected = connected
        if (mutableState.value.context != null) {
            mutableState.value = mutableState.value.copy(
                listenerConnected = connected,
                activeSessionId = if (changed) null else mutableState.value.activeSessionId,
            )
        }
    }

    override fun tryAcquirePermit(packageName: String): CapturePermit? = synchronized(lock) {
        checkCapturePath()
        mutableState.tryAcquirePermit(packageName)
    }

    /** Read-only status; event methods validate and reserve together in the outer admission gate. */
    fun validateCapturePermit(permit: CapturePermit, packageName: String): CaptureIgnoreReason? = synchronized(lock) {
        checkCapturePath()
        mutableState.validatePermit(permit, packageName)
    }

    override fun offerPosted(permit: CapturePermit, observation: PostedObservation): CaptureReceipt = synchronized(lock) {
        val current = mutableState.value.context
        if (current == null || !isCurrent(current)) return@synchronized CaptureReceipt.Ignored(CaptureIgnoreReason.STALE_PERMIT)
        // Check the existing grant before queue availability can retire it: a valid event whose
        // writer just closed must report FAILED, rather than being relabeled as normal IGNORED.
        mutableState.validatePermit(permit, observation.packageName, refresh = false)?.let {
            return@synchronized CaptureReceipt.Ignored(it)
        }
        if (observation.systemKey.isBlank()) return@synchronized CaptureReceipt.Failed(AppError(AppCode.INVALID_INPUT, false))
        if (mutableState.isSuppressed(observation.packageName, observation.systemKey)) {
            return@synchronized CaptureReceipt.Ignored(CaptureIgnoreReason.SUPPRESSED)
        }
        // The permit is now the issuer's immutable implementation; no untrusted getter is used.
        val context = permit.context
        val previous = mutableState.findPostedConnection(observation.packageName, observation.systemKey)
        val connection = previous ?: PostedConnection(UUID.randomUUID().toString(), observation.monotonicMillis?.takeIf { it >= 0 })
        val command = PostCommand(context, connection, previous == null, observation)
        val sequence = commands.trySubmitSequenced(
            execute = { persistPost(command, it) },
            unavailable = { failPost(command, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)) },
        )
        if (sequence == null) {
            // No map/status change for this unaccepted event; already admitted writes retain order.
            val error = AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)
            reportStorageFailure(context, error)
            return@synchronized CaptureReceipt.Failed(error)
        }
        if (previous == null) mutableState.registerPostedConnection(observation.packageName, observation.systemKey, connection)
        CaptureReceipt.Accepted(sequence)
    }

    override fun offerRemoved(permit: CapturePermit, observation: RemovedObservation): CaptureReceipt = synchronized(lock) {
        val current = mutableState.value.context
        if (current == null || !isCurrent(current)) return@synchronized CaptureReceipt.Ignored(CaptureIgnoreReason.STALE_PERMIT)
        mutableState.validatePermit(permit, observation.packageName, refresh = false)?.let {
            return@synchronized CaptureReceipt.Ignored(it)
        }
        if (observation.systemKey.isBlank()) return@synchronized CaptureReceipt.Failed(AppError(AppCode.INVALID_INPUT, false))
        if (mutableState.releaseSuppression(observation.packageName, observation.systemKey)) {
            return@synchronized CaptureReceipt.SuppressionReleased
        }
        val connection = mutableState.findPostedConnection(observation.packageName, observation.systemKey)
            ?: return@synchronized CaptureReceipt.Ignored(CaptureIgnoreReason.NO_ACTIVE_RECORD)
        val context = permit.context
        val first = connection.firstMonotonicMillis
        val end = observation.monotonicMillis
        val elapsed = if (first != null && first >= 0 && end != null && end >= first) end - first else null
        val command = RemovalCommand(context, connection, observation, elapsed)
        val sequence = commands.trySubmitSequenced(
            execute = { persistRemoval(command, it) },
            unavailable = { failRemoval(command, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)) },
        )
        if (sequence == null) {
            val error = AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true)
            reportStorageFailure(context, error)
            return@synchronized CaptureReceipt.Failed(error)
        }
        // Close only this original connection, before a following same-key post can be admitted.
        mutableState.closePostedConnection(observation.packageName, observation.systemKey, connection)
        CaptureReceipt.Accepted(sequence)
    }

    private suspend fun persistRemoval(command: RemovalCommand, sequence: Long) {
        val execute = synchronized(lock) {
            if (command.finished) false
            else if (command.connection.status != PostedConnection.Status.COMMITTED) {
                command.finished = true // No reaction INSERT when an earlier write failed.
                false
            } else true
        }
        if (!execute) return
        try {
            postedStore.writeRemoved(RemovedRecordWrite(
                RecordRef(command.context.ownerUid, command.connection.recordId), command.observation, command.elapsedMillis, sequence,
            ))
            synchronized(lock) { command.finished = true }
        } catch (cancelled: CancellationException) {
            failRemoval(command, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true))
            throw cancelled
        } catch (failure: PostedWriteException) {
            failRemoval(command, failure.error)
        } catch (_: Exception) {
            failRemoval(command, AppError(AppCode.WRITE_FAILED, true))
        }
    }

    private fun failRemoval(command: RemovalCommand, error: AppError) = synchronized(lock) {
        if (command.finished) return@synchronized
        command.finished = true
        command.connection.status = PostedConnection.Status.FAILED
        reportStorageFailure(command.context, error)
    }

    fun deleteRecord(context: UserContext, recordId: String): CommandTicket<DeleteReceipt> = synchronized(lock) {
        submitDeletion(context, recordId)
    }

    fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt> = synchronized(lock) {
        submitDeletion(context, null)
    }

    private fun submitDeletion(context: UserContext, recordId: String?): CommandTicket<DeleteReceipt> {
        if (!isCurrent(context)) return completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        if (mutableState.value.initialization != InitializationState.READY) return completedTicket(CommandResult.Rejected(Rejection(AppCode.NOT_INITIALIZED)))
        if (recordId != null && recordId.isBlank()) return completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT)))
        val command = DeleteCommand(context, recordId)
        val admitted = commands.trySubmit(
            execute = { persistDeletion(command) },
            unavailable = { failDeletion(command, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)) },
        )
        if (admitted) {
            // The queue position is the deletion barrier. No source effects before reservation.
            mutableState.suppressForDeletion(recordId)
        } else {
            command.finished = true
            command.completion.complete(CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)))
        }
        return command.completion.ticket
    }

    private suspend fun persistDeletion(command: DeleteCommand) {
        if (synchronized(lock) { command.finished }) return
        try {
            // Already admitted: retain the original UID even after the app changes contexts.
            val count = postedStore.deleteRecords(command.context.ownerUid, command.recordId)
            if (count < 0 || (command.recordId != null && count > 1)) throw PostedWriteException(AppError(AppCode.DATA_INVALID, false))
            synchronized(lock) {
                if (command.finished) return@synchronized
                command.finished = true
                val result = when {
                    !isCurrent(command.context) -> CommandResult.Superseded
                    command.recordId != null && count == 0L -> CommandResult.Rejected(Rejection(AppCode.NOT_FOUND))
                    else -> CommandResult.Applied(DeleteReceipt(count))
                }
                // Completion never changes protection: a real removal may already have released
                // the key and a new record may now be active under that same system key.
                command.completion.complete(result)
            }
        } catch (cancelled: CancellationException) {
            failDeletion(command, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
            throw cancelled
        } catch (failure: PostedWriteException) {
            failDeletion(command, failure.error)
        } catch (_: Exception) {
            failDeletion(command, AppError(AppCode.WRITE_FAILED, true))
        }
    }

    private fun failDeletion(command: DeleteCommand, error: AppError) = synchronized(lock) {
        if (command.finished) return@synchronized
        command.finished = true
        command.completion.complete(if (isCurrent(command.context)) CommandResult.Failed(error) else CommandResult.Superseded)
    }

    private suspend fun persistPost(command: PostCommand, sequence: Long) {
        val execute = synchronized(lock) {
            if (command.finished) false
            else if (!command.first && command.connection.status != PostedConnection.Status.COMMITTED) {
                command.finished = true // A failed predecessor never becomes a new INSERT.
                false
            } else true
        }
        if (!execute) return
        try {
            val result = postedStore.writePosted(PostedRecordWrite(
                RecordRef(command.context.ownerUid, command.connection.recordId), command.first, command.observation, sequence,
            ))
            synchronized(lock) {
                if (command.finished) return@synchronized
                if ((command.first && result != PostedWriteResult.INSERTED) || (!command.first && result == PostedWriteResult.INSERTED)) {
                    failPost(command, AppError(AppCode.DATA_INVALID, false))
                    return@synchronized
                }
                command.connection.status = PostedConnection.Status.COMMITTED
                command.finished = true
            }
        } catch (cancelled: CancellationException) {
            failPost(command, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true))
            throw cancelled
        } catch (failure: PostedWriteException) {
            failPost(command, failure.error)
        } catch (_: Exception) {
            failPost(command, AppError(AppCode.WRITE_FAILED, true))
        }
    }

    private fun failPost(command: PostCommand, error: AppError) = synchronized(lock) {
        if (command.finished) return@synchronized
        command.finished = true
        command.connection.status = PostedConnection.Status.FAILED
        // Original context only: late failure cannot block a newly authenticated owner.
        reportStorageFailure(command.context, error)
    }

    private fun checkCapturePath() {
        val current = mutableState.value
        if (!commands.isAvailable && current.context != null && isCurrent(current.context) &&
            current.initialization == InitializationState.READY && current.effectiveDesired && current.storageBlock == null) {
            reportStorageFailure(current.context, AppError(AppCode.CAPTURE_QUEUE_UNAVAILABLE, true))
        }
    }

    override fun refreshEnvironment(context: UserContext): CommandTicket<CollectionSnapshot> {
        val attempt = synchronized(lock) {
            if (!isCurrent(context)) return rejected(AppCode.STALE_CONTEXT)
            if (mutableState.value.initialization != InitializationState.READY) return rejected(AppCode.NOT_INITIALIZED)
            if (pendingEnvironment != null) return rejected(AppCode.BUSY)
            EnvironmentAttempt(context).also { pendingEnvironment = it }
        }
        // A slow SDK read must not hold command admission or delay the queue's STOP persistence.
        val job = environmentScope.launch(Dispatchers.Default) { readEnvironment(attempt) }
        job.invokeOnCompletion { cause ->
            if (cause != null) failEnvironment(attempt, AppError(AppCode.READ_FAILED, true), block = true)
        }
        return attempt.completion.ticket
    }

    private suspend fun readEnvironment(attempt: EnvironmentAttempt) {
        if (!synchronized(lock) { acceptEnvironment(attempt) }) return
        val access = try {
            currentCoroutineContext().ensureActive()
            accessPort.readAccessState().also { currentCoroutineContext().ensureActive() }
        } catch (cancelled: CancellationException) {
            failEnvironment(attempt, AppError(AppCode.READ_FAILED, true), block = true)
            throw cancelled
        } catch (_: Exception) {
            failEnvironment(attempt, AppError(AppCode.READ_FAILED, true), block = true)
            return
        }
        synchronized(lock) {
            if (!acceptEnvironment(attempt)) return
            mutableState.value = mutableState.value.copy(
                permissionGranted = access.permissionGranted,
                environmentError = mutableState.value.environmentError.takeIf { access.permissionGranted },
            )
            if (!access.permissionGranted) {
                attempt.delegatedToStop = true
                pendingEnvironment = null
                // The refresh ticket also identifies any failed protective OFF persistence.
                submitControl(ControlAttempt(attempt.context, ControlWriteKind.STOP, attempt.completion), stopImmediately = true)
                return
            }
            val admitted = commands.trySubmit(
                execute = { refreshSettings(attempt) },
                unavailable = { failEnvironment(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), block = true) },
            )
            if (!admitted) failEnvironment(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), block = false)
        }
    }

    private suspend fun refreshSettings(attempt: EnvironmentAttempt) {
        try {
            if (!synchronized(lock) { acceptEnvironment(attempt) }) return
            val settings = controlStore.readSettings(attempt.context.ownerUid)
            validateSettings(settings)
            if (settings.collectionRequested && settings.selectedPackages.isEmpty()) {
                throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))
            }
            synchronized(lock) {
                if (!acceptEnvironment(attempt)) return@synchronized
                val previous = mutableState.value
                val desired = previous.effectiveDesired && settings.collectionRequested && settings.selectedPackages.isNotEmpty()
                if (!desired && (previous.effectiveDesired || pendingControl?.kind == ControlWriteKind.START)) {
                    registerIntent(ControlIntent(attempt.context, ControlWriteKind.STOP, attempt.completion.ticket.requestId))
                }
                mutableState.value = mutableState.value.copy(
                    settings = LoadState.Content(settings.copy(selectedPackages = settings.selectedPackages.toSet())),
                    effectiveDesired = desired,
                    activeSessionId = previous.activeSessionId.takeIf { desired && previous.listenerConnected },
                    environmentError = null,
                )
                pendingEnvironment = null
                attempt.completion.complete(CommandResult.Applied(mutableState.value))
            }
        } catch (cancelled: CancellationException) {
            failEnvironment(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), block = true)
            throw cancelled
        } catch (failure: CollectionControlException) {
            failEnvironment(attempt, if (failure.error.code == AppCode.DATA_INVALID) failure.error else AppError(AppCode.READ_FAILED, true), block = true)
        } catch (_: Exception) {
            failEnvironment(attempt, AppError(AppCode.READ_FAILED, true), block = true)
        }
    }

    private fun acceptEnvironment(attempt: EnvironmentAttempt): Boolean {
        if (pendingEnvironment !== attempt) {
            if (!attempt.delegatedToStop) attempt.completion.complete(CommandResult.Superseded)
            return false
        }
        if (!isCurrent(attempt.context)) {
            pending?.completion?.complete(CommandResult.Superseded)
            pending = null
            supersedeControl()
            supersedeSelection()
            supersedeEnvironment()
            supersedeRecovery()
            mutableState.value = CollectionSnapshot()
            return false
        }
        return true
    }

    private fun failEnvironment(attempt: EnvironmentAttempt, error: AppError, block: Boolean) = synchronized(lock) {
        if (!acceptEnvironment(attempt)) return@synchronized
        pendingEnvironment = null
        if (block) mutableState.value = mutableState.value.copy(environmentError = error, activeSessionId = null)
        attempt.completion.complete(CommandResult.Failed(error))
    }

    private fun supersedeEnvironment() {
        pendingEnvironment?.completion?.complete(CommandResult.Superseded)
        pendingEnvironment = null
    }

    /** Internal capture-writer failure callback. It carries no payload and performs no DB operation. */
    fun reportStorageFailure(context: UserContext, error: AppError): CommandResult<StorageBlock> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT))
        if (mutableState.value.initialization != InitializationState.READY) return@synchronized CommandResult.Rejected(Rejection(AppCode.NOT_INITIALIZED))
        supersedeRecovery()
        val block = StorageBlock(UUID.randomUUID().toString(), error)
        mutableState.value = mutableState.value.copy(storageBlock = block, activeSessionId = null)
        guards.block(context.ownerUid)
        CommandResult.Applied(block)
    }

    override fun retryStorage(context: UserContext, blockId: String): CommandTicket<CollectionSnapshot> = synchronized(lock) {
        if (!isCurrent(context)) return@synchronized rejected(AppCode.STALE_CONTEXT)
        val block = mutableState.value.storageBlock
        if (block?.blockId != blockId) return@synchronized completedTicket(CommandResult.Superseded)
        if (mutableState.value.initialization != InitializationState.READY) return@synchronized rejected(AppCode.NOT_INITIALIZED)
        if (!block.error.retryable) return@synchronized completedTicket(CommandResult.Failed(block.error))
        if (pendingRecovery != null) return@synchronized rejected(AppCode.BUSY)
        val attempt = RecoveryAttempt(context, blockId)
        val admitted = commands.trySubmit(
            execute = { recoverStorage(attempt) },
            unavailable = { failRecovery(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)) },
        )
        if (admitted) pendingRecovery = attempt
        else attempt.completion.complete(CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)))
        attempt.completion.ticket
    }

    private suspend fun recoverStorage(attempt: RecoveryAttempt) {
        try {
            if (!synchronized(lock) { acceptRecovery(attempt) }) return
            val settings = controlStore.verifyStorage(attempt.context.ownerUid)
            validateSettings(settings)
            if (settings.collectionRequested && settings.selectedPackages.isEmpty()) {
                throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))
            }
            val allow = synchronized(lock) {
                if (!acceptRecovery(attempt)) return
                if (mutableState.value.effectiveDesired && settings.collectionRequested && settings.selectedPackages.isNotEmpty())
                    guards.reserveAllow(attempt.context) else null
            }
            if (allow != null && !guards.confirmAllow(allow, settings.controlRevision) {
                isCurrent(attempt.context) && pendingRecovery === attempt && mutableState.value.effectiveDesired &&
                    mutableState.value.storageBlock?.blockId == attempt.blockId && mutableState.value.environmentError == null &&
                    mutableState.value.permissionGranted && commands.isAvailable
            }) {
                val stillOn = synchronized(lock) {
                    if (!acceptRecovery(attempt)) return
                    mutableState.value.effectiveDesired
                }
                if (stillOn) {
                    failRecovery(attempt, AppError(AppCode.WRITE_FAILED, true))
                    return
                }
            }
            synchronized(lock) {
                if (!acceptRecovery(attempt)) return@synchronized
                if (!commands.isAvailable) {
                    failRecovery(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
                    return@synchronized
                }
                val previous = mutableState.value
                val desired = previous.effectiveDesired && settings.collectionRequested && settings.selectedPackages.isNotEmpty()
                if (previous.effectiveDesired && !desired) {
                    registerIntent(ControlIntent(attempt.context, ControlWriteKind.STOP, attempt.completion.ticket.requestId))
                }
                mutableState.value = mutableState.value.copy(
                    settings = LoadState.Content(settings.copy(selectedPackages = settings.selectedPackages.toSet())),
                    storageBlock = null,
                    effectiveDesired = desired,
                    activeSessionId = null,
                )
                pendingRecovery = null
                attempt.completion.complete(CommandResult.Applied(mutableState.value))
            }
        } catch (cancelled: CancellationException) {
            failRecovery(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
            throw cancelled
        } catch (failure: CollectionControlException) {
            failRecovery(attempt, if (failure.error.code == AppCode.DATA_INVALID) failure.error else AppError(AppCode.WRITE_FAILED, true))
        } catch (_: Exception) {
            failRecovery(attempt, AppError(AppCode.WRITE_FAILED, true))
        }
    }

    private fun acceptRecovery(attempt: RecoveryAttempt): Boolean {
        if (pendingRecovery !== attempt) {
            attempt.completion.complete(CommandResult.Superseded)
            return false
        }
        if (!isCurrent(attempt.context)) {
            pending?.completion?.complete(CommandResult.Superseded)
            pending = null
            supersedeControl()
            supersedeSelection()
            supersedeEnvironment()
            supersedeRecovery()
            mutableState.value = CollectionSnapshot()
            return false
        }
        if (mutableState.value.storageBlock?.blockId != attempt.blockId) {
            supersedeRecovery()
            return false
        }
        return true
    }

    private fun failRecovery(attempt: RecoveryAttempt, error: AppError) = synchronized(lock) {
        if (!acceptRecovery(attempt)) return@synchronized
        pendingRecovery = null
        mutableState.value = mutableState.value.copy(storageBlock = StorageBlock(attempt.blockId, error), activeSessionId = null)
        guards.block(attempt.context.ownerUid)
        attempt.completion.complete(CommandResult.Failed(error))
    }

    private fun supersedeRecovery() {
        pendingRecovery?.completion?.complete(CommandResult.Superseded)
        pendingRecovery = null
    }

    /** Caller holds the common admission gate. Normal START/retry effects follow successful reservation. */
    private fun submitControl(attempt: ControlAttempt, stopImmediately: Boolean): CommandTicket<CollectionSnapshot> {
        if (stopImmediately) registerControl(attempt)
        val admitted = commands.trySubmit(
            execute = { persistControl(attempt) },
            unavailable = { failControl(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)) },
        )
        if (admitted) {
            if (!stopImmediately) registerControl(attempt)
        } else if (stopImmediately) {
            failControl(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
        } else {
            attempt.finished = true
            if (attempt.kind == ControlWriteKind.STOP) {
                val previous = latestControl
                guards.block(attempt.context.ownerUid) { confirmed ->
                    val failure = mutableState.value.controlWriteError
                    if (confirmed && isCurrent(attempt.context) && latestControl === previous && failure?.kind == ControlWriteKind.STOP)
                        mutableState.value = mutableState.value.copy(controlWriteError = failure.copy(restartMayResume = false))
                }
            }
            attempt.completion.complete(CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)))
        }
        return attempt.completion.ticket
    }

    private fun registerControl(attempt: ControlAttempt) {
        registerIntent(attempt.intent)
        pendingControl = attempt
    }

    private fun registerIntent(intent: ControlIntent) {
        supersedeControl()
        latestControl = intent
        mutableState.value = mutableState.value.copy(effectiveDesired = false, activeSessionId = null)
        intent.guard = if (intent.kind == ControlWriteKind.START) guards.reserveAllow(intent.context)
        else guards.block(intent.context.ownerUid) { confirmed ->
            intent.blockConfirmed = confirmed
            pendingControl?.takeIf { it.intent === intent }?.let(::finishStopControl)
            pendingSelection?.takeIf { it.stopIntent === intent }?.let(::finishSelectionStop)
        }
    }

    private fun supersedeControl() {
        pendingControl?.let {
            it.finished = true
            it.completion.complete(CommandResult.Superseded)
        }
        pendingControl = null
        latestControl = null
    }

    private suspend fun persistControl(attempt: ControlAttempt) {
        try {
            if (attempt.kind == ControlWriteKind.START && attempt.recoveryBlockId != null) {
                val needsProbe = synchronized(lock) {
                    if (!acceptStartBlock(attempt)) return
                    mutableState.value.storageBlock != null
                }
                if (needsProbe) {
                    val verified = controlStore.verifyStorage(attempt.context.ownerUid)
                    validateSettings(verified)
                    synchronized(lock) {
                        if (!acceptStartBlock(attempt)) return
                        if (!commands.isAvailable) {
                            failControl(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
                            return
                        }
                        attempt.storageVerified = true
                    }
                }
            }
            // One fresh read plus at most one conflict reread. No stale-snapshot/blind write retry.
            repeat(2) {
                if (!synchronized(lock) { acceptControl(attempt) }) return
                val current = controlStore.readSettings(attempt.context.ownerUid)
                validateSettings(current)
                if (!synchronized(lock) { canPersist(attempt, current) }) return
                val requested = attempt.kind == ControlWriteKind.START
                when (val result = controlStore.writeRequested(attempt.context.ownerUid, current.controlRevision, requested)) {
                    ControlStoreResult.Conflict -> {
                        if (!synchronized(lock) { acceptControl(attempt) }) return
                    }
                    is ControlStoreResult.Saved -> {
                        validateSettings(result.settings)
                        if (result.settings.collectionRequested != requested || result.settings.controlRevision < current.controlRevision ||
                            (requested && result.settings.selectedPackages.isEmpty())) {
                            throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))
                        }
                        synchronized(lock) {
                            if (!acceptControl(attempt)) return
                            attempt.committedSettings = result.settings.copy(selectedPackages = result.settings.selectedPackages.toSet())
                        }
                        if (requested) {
                            val allow = synchronized(lock) {
                                if (!acceptControl(attempt)) return
                                checkNotNull(attempt.intent.guard)
                            }
                            if (!guards.confirmAllow(allow, result.settings.controlRevision) {
                                isCurrent(attempt.context) && latestControl === attempt.intent && !attempt.finished &&
                                    startRejection(result.settings) == null && mutableState.value.environmentError == null &&
                                    mutableState.value.storageBlock.let { it == null || (attempt.storageVerified && it.blockId == attempt.recoveryBlockId) } &&
                                    commands.isAvailable
                            }) {
                                failControl(attempt, persistError(attempt))
                                return
                            }
                        }
                        synchronized(lock) {
                            if (!acceptControl(attempt)) return@synchronized
                            if (requested && !commands.isAvailable) {
                                failControl(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
                                return@synchronized
                            }
                            val saved = result.settings.copy(selectedPackages = result.settings.selectedPackages.toSet())
                            // Recheck conditions after commit; in-flight ON can never undo a newer STOP.
                            val rejection = if (requested) startRejection(saved) else null
                            val currentBlock = mutableState.value.storageBlock
                            val recovered = requested && attempt.storageVerified && currentBlock?.blockId == attempt.recoveryBlockId
                            val block = currentBlock.takeIf { requested && !recovered }
                            val environmentError = mutableState.value.environmentError.takeIf { requested }
                            mutableState.value = mutableState.value.copy(
                                settings = LoadState.Content(saved),
                                effectiveDesired = requested && rejection == null && block == null && environmentError == null,
                                activeSessionId = null,
                                storageBlock = currentBlock.takeUnless { recovered },
                                controlWriteError = null,
                            )
                            if (!requested) {
                                attempt.stopDbDone = true
                                finishStopControl(attempt)
                                return@synchronized
                            }
                            attempt.finished = true
                            pendingControl = null
                            if (rejection != null) attempt.completion.complete(CommandResult.Rejected(Rejection(rejection)))
                            else if (environmentError != null) attempt.completion.complete(CommandResult.Failed(environmentError))
                            else if (block != null) attempt.completion.complete(CommandResult.Failed(block.error))
                            else attempt.completion.complete(CommandResult.Applied(mutableState.value))
                        }
                        return
                    }
                }
            }
            failControl(attempt, persistError(attempt))
        } catch (cancelled: CancellationException) {
            failControl(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true))
            throw cancelled
        } catch (failure: CollectionControlException) {
            failControl(attempt, if (failure.error.code == AppCode.DATA_INVALID) failure.error else persistError(attempt))
        } catch (_: Exception) {
            failControl(attempt, persistError(attempt))
        }
    }

    private fun canPersist(attempt: ControlAttempt, current: CollectionSettings): Boolean {
        if (!acceptControl(attempt)) return false
        if (attempt.kind == ControlWriteKind.START) {
            val rejection = startRejection(current)
            val block = mutableState.value.storageBlock?.takeUnless { attempt.storageVerified && it.blockId == attempt.recoveryBlockId }
            val environmentError = mutableState.value.environmentError
            if (rejection != null || block != null || environmentError != null) {
                mutableState.value = mutableState.value.copy(settings = LoadState.Content(current.copy(selectedPackages = current.selectedPackages.toSet())))
                attempt.finished = true
                pendingControl = null
                guards.block(attempt.context.ownerUid)
                attempt.completion.complete(if (rejection != null) CommandResult.Rejected(Rejection(rejection)) else CommandResult.Failed(environmentError ?: block!!.error))
                return false
            }
        }
        return true
    }

    private fun acceptStartBlock(attempt: ControlAttempt): Boolean {
        if (!acceptControl(attempt)) return false
        val block = mutableState.value.storageBlock
        if (block != null && (block.blockId != attempt.recoveryBlockId || !block.error.retryable)) {
            failControl(attempt, block.error)
            return false
        }
        return true
    }

    private fun acceptControl(attempt: ControlAttempt): Boolean {
        if (latestControl !== attempt.intent || attempt.finished) {
            attempt.completion.complete(CommandResult.Superseded)
            return false
        }
        if (!isCurrent(attempt.context)) {
            // Awaiters may resume on another thread as soon as supersedeControl completes the ticket.
            mutableState.value = CollectionSnapshot()
            pending?.completion?.complete(CommandResult.Superseded)
            pending = null
            supersedeControl()
            supersedeSelection()
            supersedeEnvironment()
            supersedeRecovery()
            return false
        }
        return true
    }

    private fun failControl(attempt: ControlAttempt, error: AppError) = synchronized(lock) {
        if (!acceptControl(attempt)) return@synchronized
        if (attempt.kind == ControlWriteKind.STOP) {
            if (!attempt.stopDbDone) {
                attempt.stopDbDone = true
                attempt.stopDbError = error
            }
            finishStopControl(attempt)
            return@synchronized
        }
        attempt.finished = true
        pendingControl = null
        mutableState.value = mutableState.value.copy(
            effectiveDesired = false, activeSessionId = null,
            settings = attempt.committedSettings?.let { LoadState.Content(it) } ?: mutableState.value.settings,
            controlWriteError = ControlWriteFailure(attempt.intent.requestId, attempt.kind, error, restartMayResume = true),
        )
        guards.block(attempt.context.ownerUid) { confirmed ->
            val failure = mutableState.value.controlWriteError
            if (confirmed && isCurrent(attempt.context) && latestControl === attempt.intent && failure?.failedRequestId == attempt.intent.requestId)
                mutableState.value = mutableState.value.copy(controlWriteError = failure.copy(restartMayResume = false))
        }
        attempt.completion.complete(CommandResult.Failed(error))
    }

    private fun finishStopControl(attempt: ControlAttempt) {
        if (!attempt.stopDbDone || attempt.intent.blockConfirmed == null || !acceptControl(attempt)) return
        attempt.finished = true
        pendingControl = null
        mutableState.value = mutableState.value.copy(
            effectiveDesired = false, activeSessionId = null,
            controlWriteError = attempt.stopDbError?.let {
                ControlWriteFailure(attempt.intent.requestId, ControlWriteKind.STOP, it, attempt.intent.blockConfirmed != true)
            },
        )
        attempt.completion.complete(attempt.stopDbError?.let { CommandResult.Failed(it) }
            ?: CommandResult.Applied(mutableState.value))
    }

    /** Auth-owner boundary: freeze the old UID; neither callback depends on ACTIVE authentication. */
    fun stopForSignOut(context: UserContext): CommandTicket<CollectionStopReceipt> = synchronized(lock) {
        val completion = CommandCompletion<CollectionStopReceipt>()
        if (context.ownerUid.isBlank() || context.contextId.isBlank())
            return@synchronized completedTicket(CommandResult.Failed(AppError(AppCode.INVALID_INPUT, false)))
        if (mutableState.value.context == context) detachContext(context)
        var dbDone = false
        var dbError: AppError? = null
        var blockConfirmed: Boolean? = null
        fun finish() {
            if (dbDone && blockConfirmed != null) completion.complete(CommandResult.Applied(
                CollectionStopReceipt(dbError == null, dbError != null && blockConfirmed != true, dbError),
            ))
        }
        guards.block(context.ownerUid) { confirmed -> blockConfirmed = confirmed; finish() }
        val failed = { synchronized(lock) {
            if (!dbDone) { dbDone = true; dbError = AppError(AppCode.WRITE_FAILED, true); finish() }
        }; Unit }
        if (!commands.trySubmit(execute = {
            try {
                store.initializeOff(context.ownerUid)
                synchronized(lock) { if (!dbDone) { dbDone = true; finish() } }
            } catch (cancelled: CancellationException) { failed(); throw cancelled
            } catch (_: Exception) { failed() }
        }, unavailable = failed)) failed()
        completion.ticket
    }

    private fun startRejection(settings: CollectionSettings? = (mutableState.value.settings as? LoadState.Content)?.value): AppCode? = when {
        mutableState.value.initialization != InitializationState.READY || settings == null -> AppCode.NOT_INITIALIZED
        !mutableState.value.permissionGranted -> AppCode.PERMISSION_REQUIRED
        settings.selectedPackages.isEmpty() -> AppCode.NO_SELECTED_APPS
        else -> null
    }

    private fun persistError(attempt: ControlAttempt) = AppError(
        if (attempt.kind == ControlWriteKind.START) AppCode.START_PERSIST_FAILED else AppCode.STOP_PERSIST_FAILED, true,
    )

    private fun validateSettings(settings: CollectionSettings) {
        if (settings.controlRevision < 0 || settings.selectedPackages.any { it.isBlank() }) {
            throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))
        }
    }

    private fun isCurrent(context: UserContext) = mutableState.value.context == context && isAuthenticated(context)

    /** Called with lock held: the full pending/OFF state exists before the consumer can execute. */
    private fun beginPreparation(context: UserContext): CommandTicket<CollectionSnapshot> {
        val priorRisk = mutableState.value.controlWriteError?.takeIf { it.restartMayResume && !mutableState.value.effectiveDesired }
        val attempt = Attempt(context, contextEntryReason, environmentVersion, guards.checkpoint(context.ownerUid))
        pending = attempt
        mutableState.value = CollectionSnapshot(context = context, listenerConnected = processListenerConnected, controlWriteError = priorRisk)
        if (attempt.entryReason != SessionEntryReason.PROCESS_RESTORE || priorRisk != null) guards.block(context.ownerUid) { confirmed ->
            val failure = mutableState.value.controlWriteError
            if (confirmed && isCurrent(context) && priorRisk != null && failure?.failedRequestId == priorRisk.failedRequestId && !mutableState.value.effectiveDesired)
                mutableState.value = mutableState.value.copy(controlWriteError = failure.copy(restartMayResume = false))
        }
        val admitted = commands.trySubmit(
            execute = { prepare(attempt) },
            unavailable = { fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true) },
        )
        if (!admitted) fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
        return attempt.completion.ticket
    }

    private suspend fun prepare(attempt: Attempt) {
        if (!synchronized(lock) { acceptCompletion(attempt) }) return
        try {
            val settings = if (attempt.entryReason == SessionEntryReason.PROCESS_RESTORE)
                store.readForRestore(attempt.context.ownerUid) else store.initializeOff(attempt.context.ownerUid)
            validateSettings(settings)
            if ((attempt.entryReason != SessionEntryReason.PROCESS_RESTORE && settings.collectionRequested) ||
                ownPackageName in settings.selectedPackages) throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
            preparationWork(attempt) { checkInitialEnvironment(attempt, settings) }
        } catch (cancelled: CancellationException) {
            fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
            throw cancelled
        } catch (failure: CollectionPreparationException) {
            fail(attempt, failure.error, blockResume = attempt.entryReason != SessionEntryReason.PROCESS_RESTORE)
        } catch (failure: CollectionControlException) {
            fail(attempt, failure.error, blockResume = attempt.entryReason != SessionEntryReason.PROCESS_RESTORE)
        } catch (_: Exception) {
            fail(attempt, AppError(AppCode.INITIALIZATION_FAILED, true), blockResume = attempt.entryReason != SessionEntryReason.PROCESS_RESTORE)
        }
    }

    /** File/SDK work must not occupy the Room FIFO or the admission lock. */
    private fun preparationWork(attempt: Attempt, operation: suspend () -> Unit) {
        val job = environmentScope.launch(Dispatchers.Default) {
            try {
                if (!synchronized(lock) { acceptCompletion(attempt) }) return@launch
                operation()
            } catch (cancelled: CancellationException) {
                fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
                throw cancelled
            } catch (failure: CollectionPreparationException) {
                fail(attempt, failure.error)
            } catch (_: Exception) {
                fail(attempt, AppError(AppCode.INITIALIZATION_FAILED, true))
            }
        }
        job.invokeOnCompletion { if (it != null) fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true) }
    }

    private suspend fun readResumeRecord(attempt: Attempt): ResumeGuardRecord? = when (val result = guards.read(attempt.context.ownerUid)) {
        is ResumeGuardRead.Found -> result.record.takeIf { it.isValid() && it.ownerUid == attempt.context.ownerUid && it.state == ResumeGuardState.ALLOW }
        is ResumeGuardRead.Failed -> throw CollectionPreparationException(result.error)
        ResumeGuardRead.Invalid, ResumeGuardRead.Missing -> null
    }

    private suspend fun checkInitialEnvironment(attempt: Attempt, settings: CollectionSettings) {
        val record = if (attempt.entryReason == SessionEntryReason.PROCESS_RESTORE) readResumeRecord(attempt) else null
        if (!synchronized(lock) { acceptCompletion(attempt) }) return
        val access = try {
            currentCoroutineContext().ensureActive()
            accessPort.readAccessState().also { currentCoroutineContext().ensureActive() }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) {
            finishPreparation(attempt, settings, null, AppError(AppCode.READ_FAILED, true), null)
            return
        }
        val candidate = synchronized(lock) {
            if (!acceptCompletion(attempt)) return
            access.permissionGranted && resumeCandidate(attempt, settings, record)
        }
        if (!candidate) {
            finishPreparation(attempt, settings, access.permissionGranted, null, null)
            return
        }
        synchronized(lock) {
            if (!acceptCompletion(attempt)) return
            if (!commands.trySubmit({ verifyRestore(attempt, checkNotNull(record), access.permissionGranted) }, {
                fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
            })) fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
        }
    }

    private suspend fun verifyRestore(attempt: Attempt, record: ResumeGuardRecord, permissionGranted: Boolean) {
        if (!synchronized(lock) { acceptCompletion(attempt) }) return
        try {
            val settings = controlStore.verifyStorage(attempt.context.ownerUid)
            validateSettings(settings)
            if (ownPackageName in settings.selectedPackages) throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))
            preparationWork(attempt) {
                val confirmed = readResumeRecord(attempt)
                finishPreparation(attempt, settings, permissionGranted, null, record.takeIf { it == confirmed })
            }
        } catch (cancelled: CancellationException) {
            fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
            throw cancelled
        } catch (failure: CollectionControlException) {
            fail(attempt, failure.error, blockResume = true)
        } catch (_: Exception) {
            fail(attempt, AppError(AppCode.INITIALIZATION_FAILED, true), blockResume = true)
        }
    }

    /** Caller holds admissionLock; current intent/guard metadata is never inferred from stored ON alone. */
    private fun resumeCandidate(attempt: Attempt, settings: CollectionSettings, record: ResumeGuardRecord?): Boolean =
        attempt.entryReason == SessionEntryReason.PROCESS_RESTORE && latestControl == null &&
            environmentVersion === attempt.environmentVersion && guards.checkpoint(attempt.context.ownerUid) === attempt.guardCheckpoint &&
            attempt.guardCheckpoint?.state != ResumeGuardState.BLOCK && settings.collectionRequested &&
            settings.selectedPackages.isNotEmpty() && record != null && record.controlRevision == settings.controlRevision

    private fun finishPreparation(
        attempt: Attempt, loaded: CollectionSettings, permission: Boolean?, environmentError: AppError?, record: ResumeGuardRecord?,
    ) = synchronized(lock) {
        if (!acceptCompletion(attempt)) return@synchronized
        if (!commands.isAvailable) {
            fail(attempt, AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true), blockResume = true)
            return@synchronized
        }
        val previous = mutableState.value
        // STOP may already have committed while the SDK or final file read was waiting.
        val settings = (previous.settings as? LoadState.Content)?.value?.takeIf { it.controlRevision >= loaded.controlRevision } ?: loaded
        val sameEnvironment = environmentVersion === attempt.environmentVersion
        val granted = if (sameEnvironment) permission == true else previous.permissionGranted
        val knownPermission = if (sameEnvironment) permission != null else true
        val error = if (sameEnvironment) environmentError else previous.environmentError
        val resume = granted && error == null && resumeCandidate(attempt, settings, record) &&
            guards.adoptRestored(checkNotNull(record), attempt.guardCheckpoint)
        val retainedFailure = previous.controlWriteError?.let {
            if (!settings.collectionRequested && it.restartMayResume) it.copy(restartMayResume = false) else it
        }
        pending = null
        mutableState.value = previous.copy(
            initialization = InitializationState.READY,
            settings = LoadState.Content(settings.copy(selectedPackages = settings.selectedPackages.toSet())),
            permissionGranted = granted, environmentError = error, effectiveDesired = resume, activeSessionId = null,
            controlWriteError = if (latestControl == null) retainedFailure?.takeIf { it.restartMayResume && !resume } else retainedFailure,
        )
        if (settings.collectionRequested && latestControl == null && ((knownPermission && !granted) || settings.selectedPackages.isEmpty()))
            requestStop(attempt.context)
        attempt.completion.complete(CommandResult.Applied(mutableState.value))
    }

    /** Called only under lock, before storage and before publishing its result. */
    private fun acceptCompletion(attempt: Attempt): Boolean {
        if (pending !== attempt) {
            attempt.completion.complete(CommandResult.Superseded)
            return false
        }
        if (!isAuthenticated(attempt.context)) {
            pending = null
            mutableState.value = CollectionSnapshot()
            attempt.completion.complete(CommandResult.Superseded)
            return false
        }
        return true
    }

    private fun fail(attempt: Attempt, error: AppError, blockResume: Boolean = false) = synchronized(lock) {
        if (pending !== attempt) {
            attempt.completion.complete(CommandResult.Superseded)
            return@synchronized
        }
        if (!acceptCompletion(attempt)) return@synchronized
        pending = null
        val restartRisk = blockResume || mutableState.value.controlWriteError?.restartMayResume == true
        mutableState.value = mutableState.value.copy(
            initialization = InitializationState.FAILED,
            settings = LoadState.Error(error),
            effectiveDesired = false,
            activeSessionId = null,
            controlWriteError = mutableState.value.controlWriteError?.takeIf { it.kind == ControlWriteKind.STOP }
                ?: ControlWriteFailure(attempt.completion.ticket.requestId, ControlWriteKind.INITIALIZE, error, restartMayResume = restartRisk),
        )
        val failureId = mutableState.value.controlWriteError?.failedRequestId
        if (restartRisk) guards.block(attempt.context.ownerUid) { confirmed ->
            val failure = mutableState.value.controlWriteError
            if (confirmed && isCurrent(attempt.context) && failure != null && failure.failedRequestId == failureId)
                mutableState.value = mutableState.value.copy(controlWriteError = failure.copy(restartMayResume = false))
        }
        attempt.completion.complete(CommandResult.Failed(error))
    }

    private fun currentError(): AppError =
        (mutableState.value.settings as? LoadState.Error)?.error ?: AppError(AppCode.INITIALIZATION_FAILED, true)

    private fun isAuthenticated(context: UserContext): Boolean = authenticatedContext() == context

    private fun rejected(code: AppCode): CommandTicket<CollectionSnapshot> =
        completedTicket(CommandResult.Rejected(Rejection(code)))
}
