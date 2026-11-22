package com.team8.notificationinsight.data.auth

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class UnconfiguredAuthenticationTest {
    @Test fun missingConfigurationNeverAuthenticatesOrStartsCollection(): Unit = runBlocking {
        val job = SupervisorJob()
        try {
            val session = FirebaseSessionController(null, CoroutineScope(job + Dispatchers.Default)) { error("No authenticated owner") }
            assertTrue(session.state.value is SessionState.Unavailable)
            val result = session.signIn(EmailPasswordInput("synthetic@example.invalid", "synthetic-password")).awaitResult()
            assertEquals(AppCode.AUTH_STATE_UNAVAILABLE, (result as CommandResult.Failed).error.code)
            assertTrue(session.state.value is SessionState.Unavailable)
        } finally { job.cancelAndJoin() }
    }
}
