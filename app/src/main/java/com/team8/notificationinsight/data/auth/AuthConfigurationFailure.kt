package com.team8.notificationinsight.data.auth

private val configurationCodes = setOf(
    "ERROR_CONFIGURATION_NOT_FOUND",
    "ERROR_OPERATION_NOT_ALLOWED",
    "ERROR_APP_NOT_AUTHORIZED",
    "ERROR_INVALID_API_KEY",
    "ERROR_API_NOT_AVAILABLE",
)

// Some SDK versions wrap the backend code in a generic FirebaseException.
// Inspect only known configuration codes. Never persist or expose the raw message.
private val wrappedConfigurationCode = Regex(
    """\[\s*(CONFIGURATION_NOT_FOUND|OPERATION_NOT_ALLOWED|APP_NOT_AUTHORIZED|API_KEY_INVALID|INVALID_API_KEY)\s*\]"""
)

internal fun isAuthConfigurationFailure(errorCode: String?, message: String?): Boolean =
    errorCode in configurationCodes || (message != null && wrappedConfigurationCode.containsMatchIn(message))
