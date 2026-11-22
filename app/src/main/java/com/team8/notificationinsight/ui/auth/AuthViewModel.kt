package com.team8.notificationinsight.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.SessionController
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.auth.MIN_PASSWORD_LENGTH
import com.team8.notificationinsight.ui.common.signOutPersistenceNotice
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class AuthMode { SIGN_IN, SIGN_UP }

/** 로그인·가입 폼 상태. 비밀번호는 화면에만 두고, 성공하면 지운다(화면 흐름 5.1). */
data class AuthFormState(
    val mode: AuthMode = AuthMode.SIGN_IN,
    val email: String = "",
    val password: String = "",
    val confirmation: String = "",
    val submitting: Boolean = false,
    /** 문제가 있는 입력칸("email"·"password"·"confirmation")과 안내 문구 */
    val fieldError: Pair<String, String>? = null,
    val message: String? = null,
) {
    override fun toString(): String = "AuthFormState(mode=$mode, submitting=$submitting)"
}

/** 거절·실패를 입력칸 오류 또는 화면 아래 문구로 바꾼다(AUTH-08). 성공은 null. */
fun authFeedback(result: CommandResult<*>, mode: AuthMode): Pair<String?, String>? = when (result) {
    is CommandResult.Applied, CommandResult.Superseded -> null
    is CommandResult.Rejected -> when (result.reason.code to result.reason.inputField) {
        AppCode.INVALID_INPUT to "email" -> "email" to "이메일 형식을 확인해 주세요."
        AppCode.INVALID_INPUT to "password" ->
            "password" to if (mode == AuthMode.SIGN_UP) "비밀번호는 ${MIN_PASSWORD_LENGTH}자 이상이어야 해요." else "비밀번호를 입력해 주세요."
        AppCode.INVALID_INPUT to "confirmation" -> "confirmation" to "비밀번호가 서로 달라요."
        AppCode.AUTHENTICATION_FAILED to "email" -> "email" to "이미 가입된 이메일이에요."
        else -> null to "이메일 또는 비밀번호가 맞지 않아요."
    }
    is CommandResult.Failed -> null to
        if (result.error.code == AppCode.AUTH_STATE_UNAVAILABLE) "로그인을 사용할 수 없어요. 앱 관리자에게 설정을 확인해 주세요."
        else if (mode == AuthMode.SIGN_UP) "회원가입을 완료하지 못했어요. 잠시 후 다시 시도해 주세요."
        else "로그인을 완료하지 못했어요. 잠시 후 다시 시도해 주세요."
}

/** 로그인·가입 화면 ViewModel(T-07). SessionController만 부른다. */
class AuthViewModel(private val session: SessionController, initialMode: AuthMode) : ViewModel() {
    private val _form = MutableStateFlow(AuthFormState(mode = initialMode))
    val form: StateFlow<AuthFormState> = _form.asStateFlow()
    val sessionState: StateFlow<SessionState> = session.state
    private var logoutNoticeRequest: Any? = null

    fun editEmail(value: String) = _form.update { it.copy(email = value, fieldError = null, message = null) }
    fun editPassword(value: String) = _form.update { it.copy(password = value, fieldError = null, message = null) }
    fun editConfirmation(value: String) = _form.update { it.copy(confirmation = value, fieldError = null, message = null) }

    /** 폼을 바꾸면 이메일만 남기고 비밀번호는 지운다. 제출 중에는 바꾸지 않는다. */
    fun switchMode() = _form.update {
        if (it.submitting) it
        else AuthFormState(mode = if (it.mode == AuthMode.SIGN_IN) AuthMode.SIGN_UP else AuthMode.SIGN_IN, email = it.email)
    }

    fun submit() {
        val f = _form.value
        if (f.submitting) return
        logoutNoticeRequest = null
        _form.update { it.copy(submitting = true, fieldError = null, message = null) }
        val ticket = when (f.mode) {
            AuthMode.SIGN_IN -> session.signIn(EmailPasswordInput(f.email, f.password))
            AuthMode.SIGN_UP -> session.signUp(SignUpInput(f.email, f.password, f.confirmation))
        }
        viewModelScope.launch {
            val feedback = authFeedback(ticket.awaitResult(), f.mode)
            _form.update {
                when {
                    feedback == null -> AuthFormState(mode = it.mode, email = it.email) // 성공: 비밀번호 지움
                    feedback.first != null -> it.copy(submitting = false, fieldError = feedback.first!! to feedback.second)
                    else -> it.copy(submitting = false, message = feedback.second)
                }
            }
        }
    }

    fun signOut(expected: UserContext) {
        val active = sessionState.value as? SessionState.Active ?: return
        if (active.context != expected) return
        val request = Any().also { logoutNoticeRequest = it }
        val ticket = session.signOut(active.context)
        _form.update { AuthFormState(mode = AuthMode.SIGN_IN) } // 로그아웃하면 폼을 처음 상태로(화면 흐름 5.2)
        viewModelScope.launch {
            val result = ticket.awaitResult()
            if (logoutNoticeRequest !== request || sessionState.value is SessionState.Active || sessionState.value == SessionState.SigningOut) return@launch
            val message = when (result) {
                is CommandResult.Applied -> signOutPersistenceNotice(result.value)
                is CommandResult.Failed -> "로그아웃 상태를 확인하지 못했습니다. 다시 확인해 주세요."
                else -> null
            }
            if (message != null) _form.update { it.copy(message = message) }
        }
    }

    fun retry() = session.retrySessionCheck()
}
