package com.team8.notificationinsight.data.auth

import com.team8.notificationinsight.core.model.SessionEntryReason
import com.team8.notificationinsight.core.model.SessionState

/** Called under the authentication owner's lock. Later session checks are never fresh-process restoration. */
internal class SessionEntryReasonTracker {
    private var initialSnapshot = true

    fun explicitEntry() { initialSnapshot = false }

    fun snapshot(previous: SessionState.Active?, ownerUid: String?): SessionEntryReason {
        val mayRestore = initialSnapshot
        initialSnapshot = false
        if (previous != null && previous.context.ownerUid == ownerUid) return previous.entryReason
        return if (mayRestore && previous == null && !ownerUid.isNullOrBlank()) SessionEntryReason.PROCESS_RESTORE
        else SessionEntryReason.ACCOUNT_SWITCH
    }
}
