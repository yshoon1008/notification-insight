package com.team8.notificationinsight.data.analysis

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.dao.AnalysisDao
import com.team8.notificationinsight.data.rules.RuleCommands
import com.team8.notificationinsight.data.rules.storeError
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** One app-scope scheduler. DB admission shares the existing FIFO; pure computation does not hold it. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class AnalysisRunner(private val store: AnalysisStore, private val pending: AnalysisDao,
    private val analyzer: ImportanceAnalyzer, private val commands: RuleCommands, private val scope: CoroutineScope) : AnalysisController {
    private data class Key(val context: UserContext, val id: String)
    private class Run(val expectedWaiting: AnalysisAttemptRef?) { val started = CommandCompletion<AnalysisAttemptRef>(); val done = CompletableDeferred<Unit>() }
    private val runs = mutableMapOf<Key, Run>()
    private val refreshes = MutableStateFlow(0L)
    private val mutableFailure = MutableStateFlow<AnalysisIssue?>(null)
    override val failure = mutableFailure.asStateFlow()
    private var recoveredContext: UserContext? = null // Only the shared queue consumer accesses this.

    init { scope.launch {
        commands.contexts.distinctUntilChanged().collectLatest { context ->
            mutableFailure.value = null
            if (context == null || commands.current() != context) return@collectLatest
            val seen = mutableSetOf<com.team8.notificationinsight.data.local.dao.PendingAnalysisRow>()
            var lastRefresh = -1L
            refreshes.flatMapLatest { refresh ->
                flow {
                    val recovered = commands.submit(context) { ensureRecovered(context); CommandResult.Applied(Unit) }.awaitResult()
                    if (recovered !is CommandResult.Applied) {
                        if (recovered is CommandResult.Failed) report(context, recovered.error)
                        return@flow
                    }
                    emitAll(pending.observeWaiting(context.ownerUid).map { refresh to it })
                }.catch { error ->
                    if (error is CancellationException) throw error
                    report(context, storeError(error, AppCode.READ_FAILED))
                }
            }.collect { (refresh, rows) ->
                if (lastRefresh != refresh) { seen.clear(); lastRefresh = refresh }
                for (row in rows) {
                    if (commands.current() != context) break
                    if (!seen.add(row)) continue
                    enqueue(context, row.recordId, AnalysisAttemptRef(RecordRef(context.ownerUid, row.recordId), row.version, row.generation)).awaitResult()
                    synchronized(commands.queue.admissionLock) { runs[Key(context, row.recordId)]?.done }?.await()
                }
            }
        }
    } }

    override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> {
        val result = enqueue(context, recordId)
        if (commands.current() == context) refreshes.update { it + 1 }
        return result
    }
    private fun enqueue(context: UserContext, id: String, expectedWaiting: AnalysisAttemptRef? = null): CommandTicket<AnalysisAttemptRef> = synchronized(commands.queue.admissionLock) {
        if (commands.current() != context) return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        if (id.isBlank()) return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT)))
        val key = Key(context, id)
        if (runs.containsKey(key)) return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.BUSY)))
        val run = Run(expectedWaiting)
        runs[key] = run
        val job = scope.launch { execute(context, RecordRef(context.ownerUid, id), run) }
        job.invokeOnCompletion { error ->
            if (error != null) run.started.complete(CommandResult.Failed(AppError(AppCode.ANALYSIS_INTERRUPTED, true)))
            synchronized(commands.queue.admissionLock) { if (runs[key] === run) runs.remove(key) }
            run.done.complete(Unit)
        }
        run.started.ticket
    }
    private suspend fun execute(context: UserContext, ref: RecordRef, run: Run) {
        when (val result = commands.submit(context) { ensureRecovered(context); CommandResult.Applied(store.prepareAnalysis(ref, run.expectedWaiting)) }.awaitResult()) {
            is CommandResult.Failed -> { report(context, result.error); run.started.complete(CommandResult.Failed(result.error)) }
            is CommandResult.Rejected -> run.started.complete(CommandResult.Rejected(result.reason))
            CommandResult.Superseded -> run.started.complete(CommandResult.Superseded)
            is CommandResult.Applied -> when (val preparation = result.value) {
                is AnalysisPreparation.Skipped -> run.started.complete(CommandResult.Rejected(Rejection(preparation.reason)))
                is AnalysisPreparation.Failed -> { report(context, preparation.error); run.started.complete(CommandResult.Failed(preparation.error)) }
                is AnalysisPreparation.Ready -> {
                    val input = preparation.input
                    run.started.complete(CommandResult.Applied(input.attempt))
                    val output = try { withContext(Dispatchers.Default) { analyzer.analyze(input) } }
                        catch (cancelled: CancellationException) { throw cancelled
                        } catch (_: Exception) { fail(context, input.attempt, AppError(AppCode.ANALYSIS_FAILED, true)); return }
                    val applied = commands.submit(context) { CommandResult.Applied(store.applyAnalysis(input, output)) }.awaitResult()
                    if (applied is CommandResult.Failed) fail(context, input.attempt, applied.error)
                }
            }
        }
    }
    private suspend fun fail(context: UserContext, attempt: AnalysisAttemptRef, error: AppError) {
        report(context, error)
        commands.submit(context) { CommandResult.Applied(store.applyAnalysisFailure(attempt, error.code)) }.awaitResult()
    }
    private fun report(context: UserContext, error: AppError) {
        if (commands.current() == context) mutableFailure.value = AnalysisIssue(context, error)
    }
    private suspend fun ensureRecovered(context: UserContext) {
        if (recoveredContext == context) return
        store.recoverInterruptedAnalysis(context)
        recoveredContext = context
    }
}
