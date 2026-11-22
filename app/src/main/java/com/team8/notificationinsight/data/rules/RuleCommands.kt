package com.team8.notificationinsight.data.rules

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.coordination.SerialCommandQueue
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.dao.PreferencesDataException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*

internal class RuleStoreException(val error: AppError) : IllegalStateException("Rule storage failed")

/** Admission bridge to the existing queue, not an additional worker or permission owner. */
internal class RuleCommands(val queue: SerialCommandQueue, val current: () -> UserContext?, val contexts: Flow<UserContext?>) {
    fun <T> submit(context: UserContext, operation: suspend () -> CommandResult<T>): CommandTicket<T> = synchronized(queue.admissionLock) {
        if (current() != context) return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        val completion = CommandCompletion<T>()
        fun unavailable() { completion.complete(if (current() == context) CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)) else CommandResult.Superseded) }
        if (!queue.trySubmit(execute = {
            if (current() != context) completion.complete(CommandResult.Superseded) else {
                val result = try { operation() } catch (cancelled: CancellationException) {
                    unavailable(); throw cancelled
                } catch (failure: Exception) { CommandResult.Failed(storeError(failure, AppCode.WRITE_FAILED)) }
                completion.complete(if (current() == context) result else CommandResult.Superseded)
            }
        }, unavailable = ::unavailable)) unavailable()
        completion.ticket
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun <T> observe(context: UserContext, values: () -> Flow<T>): Flow<LoadState<T>> = contexts
        .onStart { emit(current()) }.distinctUntilChanged().flatMapLatest {
            if (current() != context) flowOf(LoadState.Error(AppError(AppCode.STALE_CONTEXT, false))) else flow {
                emit(LoadState.Loading)
                emitAll(values().map<T, LoadState<T>> { LoadState.Content(it) })
            }.catch { failure ->
                if (failure is CancellationException) throw failure
                emit(LoadState.Error(storeError(failure, AppCode.READ_FAILED)))
            }
        }.buffer(0).map { if (current() == context) it else LoadState.Error(AppError(AppCode.STALE_CONTEXT, false)) }
}

internal fun storeError(failure: Throwable, fallback: AppCode): AppError = when (failure) {
    is RuleStoreException -> failure.error
    is DbEnumConversionException, is PreferencesDataException, is ArithmeticException -> AppError(AppCode.DATA_INVALID, false)
    else -> AppError(fallback, true)
}
