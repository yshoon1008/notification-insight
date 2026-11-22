package com.team8.notificationinsight.data.auth

import com.team8.notificationinsight.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionEntryReasonTrackerTest {
    private val existing = SessionState.Active(UserContext("synthetic-a", "context-a"), SessionEntryReason.PROCESS_RESTORE)

    @Test fun firstExistingUserIsAProcessRestore() {
        assertEquals(SessionEntryReason.PROCESS_RESTORE, SessionEntryReasonTracker().snapshot(null, "synthetic-a"))
    }

    @Test fun firstSignedOutSnapshotPreventsLaterLoginFromBeingARestore() {
        val tracker = SessionEntryReasonTracker()
        tracker.snapshot(null, null)
        assertEquals(SessionEntryReason.ACCOUNT_SWITCH, tracker.snapshot(null, "synthetic-a"))
    }

    @Test fun anExplicitAuthenticationAttemptConsumesTheRestoreOpportunity() {
        val tracker = SessionEntryReasonTracker()
        tracker.explicitEntry()
        assertEquals(SessionEntryReason.ACCOUNT_SWITCH, tracker.snapshot(null, "synthetic-a"))
    }

    @Test fun sameUidRefreshKeepsTheOriginalEntryReason() {
        val tracker = SessionEntryReasonTracker()
        tracker.snapshot(null, "synthetic-a")
        assertEquals(SessionEntryReason.PROCESS_RESTORE, tracker.snapshot(existing, "synthetic-a"))
        val signedIn = existing.copy(entryReason = SessionEntryReason.SIGN_IN)
        assertEquals(SessionEntryReason.SIGN_IN, tracker.snapshot(signedIn, "synthetic-a"))
    }

    @Test fun uidSwitchAndLogoutRecheckCannotBecomeFreshProcessRestoration() {
        val tracker = SessionEntryReasonTracker()
        tracker.snapshot(null, "synthetic-a")
        assertEquals(SessionEntryReason.ACCOUNT_SWITCH, tracker.snapshot(existing, "synthetic-b"))
        tracker.snapshot(existing, null)
        assertEquals(SessionEntryReason.ACCOUNT_SWITCH, tracker.snapshot(null, "synthetic-a"))
    }
}
