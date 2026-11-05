package com.team8.notificationinsight.core.contract

import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.Rejection
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred

sealed interface CommandResult<out T> {
    data class Applied<T>(val value: T) : CommandResult<T>
    data class Rejected(val reason: Rejection) : CommandResult<Nothing>
    data object Superseded : CommandResult<Nothing>
    data class Failed(val error: AppError) : CommandResult<Nothing>
}

interface CommandTicket<out T> {
    val requestId: String
    suspend fun awaitResult(): CommandResult<T>
}

/**
 * Owned by the app/controller, never by the awaiting UI coroutine.
 * This supplies completion, not admission, persistence, or FIFO ordering.
 */
class CommandCompletion<T>(requestId: String = UUID.randomUUID().toString()) {
    private val result = CompletableDeferred<CommandResult<T>>()
    val ticket: CommandTicket<T> = object : CommandTicket<T> {
        override val requestId: String = requestId
        override suspend fun awaitResult(): CommandResult<T> = result.await()
    }

    fun complete(value: CommandResult<T>): Boolean = result.complete(value)
}

fun <T> completedTicket(result: CommandResult<T>): CommandTicket<T> =
    CommandCompletion<T>().also { it.complete(result) }.ticket
