package com.team8.notificationinsight.ui.common

import com.team8.notificationinsight.core.model.*
import org.junit.Assert.*
import org.junit.Test

class CollectionPersistenceNoticeTest {
    private val user = UserContext("synthetic-a", "synthetic-context")
    private fun failed(kind: ControlWriteKind, risk: Boolean) = CollectionSnapshot(context = user,
        controlWriteError = ControlWriteFailure("synthetic-request", kind, AppError(AppCode.WRITE_FAILED, true), risk))

    @Test fun everyUnconfirmedStopKindExplainsRestartRiskAndAllowsSavingStop() {
        for (kind in ControlWriteKind.entries) {
            val snapshot = failed(kind, true)
            assertEquals(RESTART_MAY_RESUME_NOTICE, collectionPersistenceNotice(user, snapshot))
            assertTrue(canRequestCollectionStop(user, snapshot, false))
        }
    }

    @Test fun confirmedBlockWithDbFailureDoesNotClaimDbSavedOrRestartRisk() {
        val message = collectionPersistenceNotice(user, failed(ControlWriteKind.STOP, false))!!
        assertTrue(message.contains("자동 재개는 차단"))
        assertTrue(message.contains("저장하지 못"))
        assertFalse(message.contains("재개될 수"))
    }

    @Test fun otherContextOrCurrentOnCannotShowAnOldStopWarning() {
        val snapshot = failed(ControlWriteKind.STOP, true)
        assertNull(collectionPersistenceNotice(user.copy(contextId = "other"), snapshot))
        assertFalse(canRequestCollectionStop(user.copy(contextId = "other"), snapshot, true))
        assertNull(collectionPersistenceNotice(user, snapshot.copy(effectiveDesired = true)))
    }

    @Test fun ordinaryStoppedStateHasNoRiskMessageOrExtraStopAction() {
        val snapshot = CollectionSnapshot(context = user)
        assertNull(collectionPersistenceNotice(user, snapshot))
        assertFalse(canRequestCollectionStop(user, snapshot, false))
        assertTrue(canRequestCollectionStop(user, snapshot, true))
        assertTrue(canRequestCollectionStop(user, snapshot.copy(effectiveDesired = true), false))
    }

    @Test fun logoutSeparatesSuccessfulStopBlockedOnlyAndUnconfirmedProtection() {
        assertNull(signOutPersistenceNotice(SignOutReceipt(true, true, null)))
        val blocked = signOutPersistenceNotice(SignOutReceipt(true, false, AppCode.WRITE_FAILED))!!
        assertTrue(blocked.startsWith("로그아웃했습니다."))
        assertTrue(blocked.contains("자동 재개는 차단"))
        assertFalse(blocked.contains("재개될 수"))
        assertEquals("로그아웃했습니다. $RESTART_MAY_RESUME_NOTICE",
            signOutPersistenceNotice(SignOutReceipt(true, false, AppCode.WRITE_FAILED, true)))
    }

    @Test fun incompleteAuthenticationDoesNotClaimLogoutCompleted() {
        assertEquals("로그아웃 상태를 확인하지 못했습니다. 다시 확인해 주세요.",
            signOutPersistenceNotice(SignOutReceipt(false, false, AppCode.AUTH_STATE_UNAVAILABLE, true)))
    }
}
