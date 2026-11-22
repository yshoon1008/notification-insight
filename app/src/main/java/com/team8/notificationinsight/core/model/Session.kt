package com.team8.notificationinsight.core.model

enum class SessionEntryReason { PROCESS_RESTORE, SIGN_IN, SIGN_UP, ACCOUNT_SWITCH }
sealed interface SessionState {
    data object Checking : SessionState
    data object SignedOut : SessionState
    data class Active(val context: UserContext, val entryReason: SessionEntryReason) : SessionState
    data object SigningOut : SessionState
    data class Unavailable(val error: AppError) : SessionState
}

// Avoid generated data-class toString/copy/component functions for credentials.
class EmailPasswordInput(val email: String, val password: String) {
    override fun toString(): String = "EmailPasswordInput(REDACTED)"
}
class SignUpInput(val email: String, val password: String, val confirmation: String) {
    override fun toString(): String = "SignUpInput(REDACTED)"
}
/** DB OFF success and future-process protection are deliberately separate. */
data class CollectionStopReceipt(val stopPersisted: Boolean, val restartMayResume: Boolean, val error: AppError? = null)

data class SignOutReceipt(
    val authenticationEnded: Boolean, val stopPersisted: Boolean, val warningCode: AppCode?,
    val restartMayResume: Boolean = false,
)
