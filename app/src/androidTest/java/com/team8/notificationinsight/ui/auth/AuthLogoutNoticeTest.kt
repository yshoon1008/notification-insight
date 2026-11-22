package com.team8.notificationinsight.ui.auth

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.common.RESTART_MAY_RESUME_NOTICE
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthLogoutNoticeTest {
    private val user = UserContext("synthetic-a", "synthetic-context")
    private class Sessions(user: UserContext) : SessionController {
        override val state = MutableStateFlow<SessionState>(SessionState.Active(user, SessionEntryReason.SIGN_IN))
        val logout = CommandCompletion<SignOutReceipt>()
        val login = CommandCompletion<UserContext>()
        override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> { state.value = SessionState.SigningOut; return logout.ticket }
        override fun signIn(input: EmailPasswordInput) = login.ticket
        override fun signUp(input: SignUpInput) = login.ticket
        override fun retrySessionCheck() = completedTicket(CommandResult.Applied(Unit))
    }
    private fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    private fun fixture(block: (AuthViewModel, Sessions) -> Unit) {
        val sessions = Sessions(user)
        val model = AuthViewModel(sessions, AuthMode.SIGN_IN)
        val store = ViewModelStore().also { it.put("auth", model) }
        try { main { model.signOut(user) }; block(model, sessions) }
        finally { main { store.clear() } }
    }
    private fun finish(sessions: Sessions, receipt: SignOutReceipt) {
        main { sessions.state.value = SessionState.SignedOut; sessions.logout.complete(CommandResult.Applied(receipt)) }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    @Test fun unconfirmedProtectionIsVisibleAfterLogout() = fixture { model, sessions ->
        finish(sessions, SignOutReceipt(true, false, AppCode.WRITE_FAILED, true))
        assertEquals("로그아웃했습니다. $RESTART_MAY_RESUME_NOTICE", model.form.value.message)
    }

    @Test fun blockOnlySuccessIsDistinctFromDbSaved() = fixture { model, sessions ->
        finish(sessions, SignOutReceipt(true, false, AppCode.WRITE_FAILED))
        assertTrue(model.form.value.message!!.contains("자동 재개는 차단"))
        assertFalse(model.form.value.message!!.contains("재개될 수"))
    }

    @Test fun confirmedDbStopHasNoFailureNotice() = fixture { model, sessions ->
        finish(sessions, SignOutReceipt(true, true, null))
        assertNull(model.form.value.message)
    }

    @Test fun aNewLoginSubmissionCannotReceiveThePreviousLogoutNotice() = fixture { model, sessions ->
        main {
            sessions.state.value = SessionState.SignedOut
            model.editEmail("synthetic@example.test"); model.editPassword("synthetic-password"); model.submit()
            sessions.logout.complete(CommandResult.Applied(SignOutReceipt(true, false, AppCode.WRITE_FAILED, true)))
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        assertTrue(model.form.value.submitting)
        assertNull(model.form.value.message)
    }

    @Test fun anotherActiveAccountCannotReceiveAStaleLogoutNotice() = fixture { model, sessions ->
        main {
            sessions.state.value = SessionState.Active(UserContext("synthetic-b", "other-context"), SessionEntryReason.SIGN_IN)
            sessions.logout.complete(CommandResult.Applied(SignOutReceipt(true, false, AppCode.WRITE_FAILED, true)))
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        assertNull(model.form.value.message)
    }
}
