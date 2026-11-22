package com.team8.notificationinsight.data.auth

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import org.junit.Assert.*
import org.junit.Test

class SignOutPersistenceReceiptTest {
    private val error = AppError(AppCode.WRITE_FAILED, true)

    @Test fun confirmedDbOffHasNoStopWarning() {
        assertEquals(SignOutReceipt(true, true, null), FirebaseSessionController.receiptAfterAuthenticationEnded(
            CommandResult.Applied(CollectionStopReceipt(true, false)),
        ))
    }

    @Test fun blockOnlySuccessPreservesTheDbFailureWithoutClaimingRestartRisk() {
        assertEquals(SignOutReceipt(true, false, AppCode.WRITE_FAILED, false), FirebaseSessionController.receiptAfterAuthenticationEnded(
            CommandResult.Applied(CollectionStopReceipt(false, false, error)),
        ))
    }

    @Test fun bothPersistenceFailuresReportRestartRiskAfterAuthenticationEnds() {
        assertEquals(SignOutReceipt(true, false, AppCode.WRITE_FAILED, true), FirebaseSessionController.receiptAfterAuthenticationEnded(
            CommandResult.Applied(CollectionStopReceipt(false, true, error)),
        ))
    }

    @Test fun unavailableStopOutcomeDoesNotClaimDurableProtection() {
        val receipt = FirebaseSessionController.receiptAfterAuthenticationEnded(CommandResult.Failed(error))
        assertTrue(receipt.authenticationEnded)
        assertFalse(receipt.stopPersisted)
        assertTrue(receipt.restartMayResume)
    }
}
