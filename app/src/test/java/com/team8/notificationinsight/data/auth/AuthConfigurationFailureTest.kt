package com.team8.notificationinsight.data.auth

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.auth.AuthMode
import com.team8.notificationinsight.ui.auth.authFeedback
import org.junit.Assert.*
import org.junit.Test

class AuthConfigurationFailureTest {
    @Test fun disabledProviderAndInvalidAppConfigurationAreRecognized() {
        for (code in listOf("ERROR_OPERATION_NOT_ALLOWED", "ERROR_CONFIGURATION_NOT_FOUND",
            "ERROR_INVALID_API_KEY", "ERROR_APP_NOT_AUTHORIZED")) {
            assertTrue(isAuthConfigurationFailure(code, null))
        }
    }

    @Test fun aWrappedBackendConfigurationCodeIsRecognizedWithoutExposingTheMessage() {
        assertTrue(isAuthConfigurationFailure(null, "An internal error has occurred. [ CONFIGURATION_NOT_FOUND ]"))
        val result = FirebaseSessionController.authFailure(IllegalStateException("Internal failure [CONFIGURATION_NOT_FOUND]"))
        assertEquals(CommandResult.Failed(AppError(AppCode.AUTH_STATE_UNAVAILABLE, false)), result)
        val feedback = authFeedback(result, AuthMode.SIGN_UP)!!.second
        assertFalse(feedback.contains("CONFIGURATION_NOT_FOUND"))
    }

    @Test fun credentialNetworkAndUnknownErrorsAreNotMisclassifiedAsConfiguration() {
        for (code in listOf("ERROR_INVALID_CREDENTIAL", "ERROR_USER_NOT_FOUND", "ERROR_NETWORK_REQUEST_FAILED")) {
            assertFalse(isAuthConfigurationFailure(code, "Unknown failure"))
        }
        assertFalse(isAuthConfigurationFailure(null, null))
        assertFalse(isAuthConfigurationFailure(null, "CONFIGURATION_NOT_FOUND.example"))
    }

    @Test fun configurationAndUnknownFailuresDoNotClaimTheNetworkIsBroken() {
        for (mode in AuthMode.entries) {
            val settings = authFeedback(CommandResult.Failed(AppError(AppCode.AUTH_STATE_UNAVAILABLE, false)), mode)!!.second
            assertTrue(settings.contains("설정"))
            assertFalse(settings.contains("네트워크"))
            val unknown = authFeedback(CommandResult.Failed(AppError(AppCode.AUTHENTICATION_FAILED, true)), mode)!!.second
            assertFalse(unknown.contains("네트워크"))
        }
    }
}
