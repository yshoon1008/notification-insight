package com.team8.notificationinsight.core.model

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Content<T>(val value: T) : LoadState<T>
    data class Error(val error: AppError) : LoadState<Nothing>
}

enum class AppCode {
    INVALID_INPUT, DUPLICATE_KEYWORD, NOT_FOUND, BUSY,
    STALE_CONTEXT, NOT_INITIALIZED, PERMISSION_REQUIRED, NO_SELECTED_APPS, NOT_ANALYZABLE,
    AUTHENTICATION_FAILED, AUTH_STATE_UNAVAILABLE,
    READ_FAILED, SETTINGS_UNAVAILABLE, WRITE_FAILED, START_PERSIST_FAILED, STOP_PERSIST_FAILED,
    INITIALIZATION_FAILED, ANALYSIS_FAILED, ANALYSIS_INTERRUPTED,
    COMMAND_QUEUE_UNAVAILABLE, CAPTURE_QUEUE_UNAVAILABLE, DATA_INVALID,
    // Only an unconnected scaffold/fake may return this; it is never a saved domain result.
    IMPLEMENTATION_UNAVAILABLE,
}

data class AppError(val code: AppCode, val retryable: Boolean, val inputField: String? = null)
data class Rejection(val code: AppCode, val inputField: String? = null)
