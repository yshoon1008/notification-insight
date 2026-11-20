package com.team8.notificationinsight.data.auth

import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.android.gms.tasks.Task
import com.team8.notificationinsight.core.contract.CommandCompletion
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.SessionController
import com.team8.notificationinsight.core.contract.completedTicket
import com.team8.notificationinsight.core.model.*
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Firebase 이메일·비밀번호 인증(T-07, AUTH-01~08).
 *
 * - 재실행: Firebase가 기기에 남긴 로그인을 확인하기 전까지 Checking이다(AUTH-02). 확인되면 새 contextId로 Active.
 *   네트워크가 끊겨도 저장된 로그인은 유지된다(AUTH-06).
 * - 신규 로그인·가입은 Firebase 응답이 성공일 때만 Active로 바꾼다. 실패를 성공으로 가정하지 않는다(AUTH-01).
 * - 토큰 만료·계정 비활성으로 로그인이 사라지면 SignedOut으로 바꿔 개인 화면을 닫는다(AUTH-07). 기록은 지우지 않는다.
 * - 비밀번호는 Firebase에 넘기기만 하고 저장·로그하지 않는다(AUTH-08).
 *
 * 로그아웃 시 수집 중지 저장(stopPersisted)은 CollectionController(양승훈, T-06·T-17) 연결 뒤에 채운다.
 *
 * @param auth 설정 파일(google-services.json)이 없어 Firebase를 쓸 수 없으면 null. 그때는 Unavailable로 둔다.
 */
class FirebaseSessionController(private val auth: FirebaseAuth?) : SessionController {
    private val _state = MutableStateFlow<SessionState>(
        if (auth == null) SessionState.Unavailable(unavailable) else SessionState.Checking,
    )
    override val state: StateFlow<SessionState> = _state.asStateFlow()

    init {
        auth?.addAuthStateListener { firebase ->
            val uid = firebase.currentUser?.uid
            val current = _state.value
            when {
                // 첫 확인: 기기에 남은 로그인을 복원하거나 미로그인으로 확정한다.
                current is SessionState.Checking ->
                    _state.value = if (uid != null) active(uid, SessionEntryReason.PROCESS_RESTORE) else SessionState.SignedOut
                // 사용 중에 로그인이 사라짐(토큰 만료·계정 비활성 등).
                current is SessionState.Active && uid == null -> _state.value = SessionState.SignedOut
            }
        }
    }

    override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> {
        val problem = validateSignIn(input.email, input.password)
        if (problem != null) return completedTicket(CommandResult.Rejected(problem))
        val firebase = auth ?: return completedTicket(CommandResult.Failed(unavailable))
        return authenticate(firebase.signInWithEmailAndPassword(input.email.trim(), input.password), SessionEntryReason.SIGN_IN)
    }

    override fun signUp(input: SignUpInput): CommandTicket<UserContext> {
        val problem = validateSignUp(input.email, input.password, input.confirmation)
        if (problem != null) return completedTicket(CommandResult.Rejected(problem))
        val firebase = auth ?: return completedTicket(CommandResult.Failed(unavailable))
        return authenticate(firebase.createUserWithEmailAndPassword(input.email.trim(), input.password), SessionEntryReason.SIGN_UP)
    }

    override fun retrySessionCheck(): CommandTicket<Unit> {
        val firebase = auth ?: return completedTicket(CommandResult.Failed(unavailable))
        val uid = firebase.currentUser?.uid
        val current = _state.value
        if (current !is SessionState.Active || current.context.ownerUid != uid) {
            _state.value = if (uid != null) active(uid, SessionEntryReason.PROCESS_RESTORE) else SessionState.SignedOut
        }
        return completedTicket(CommandResult.Applied(Unit))
    }

    override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> {
        val current = _state.value
        if (current !is SessionState.Active || current.context != context) {
            return completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        }
        _state.value = SessionState.SigningOut
        auth?.signOut()
        _state.value = SessionState.SignedOut
        return completedTicket(CommandResult.Applied(SignOutReceipt(authenticationEnded = true, stopPersisted = false, warningCode = null)))
    }

    private fun authenticate(task: Task<AuthResult>, reason: SessionEntryReason): CommandTicket<UserContext> {
        val completion = CommandCompletion<UserContext>()
        task.addOnCompleteListener { done ->
            val uid = if (done.isSuccessful) done.result?.user?.uid else null // 실패한 작업의 result는 예외를 던진다
            val result = if (uid != null) {
                val previous = (_state.value as? SessionState.Active)?.context?.ownerUid
                val next = active(uid, if (previous != null && previous != uid) SessionEntryReason.ACCOUNT_SWITCH else reason)
                _state.value = next
                CommandResult.Applied(next.context)
            } else {
                authFailure(done.exception)
            }
            completion.complete(result)
        }
        return completion.ticket
    }

    private fun active(uid: String, reason: SessionEntryReason) =
        SessionState.Active(UserContext(uid, UUID.randomUUID().toString()), reason)

    companion object {
        private val unavailable = AppError(AppCode.AUTH_STATE_UNAVAILABLE, retryable = false)

        /** 설정 파일이 들어 있으면 Firebase가 앱 시작 때 스스로 초기화한다. 없으면 getInstance가 IllegalStateException을 던진다. */
        fun create(): FirebaseSessionController =
            FirebaseSessionController(try { FirebaseAuth.getInstance() } catch (e: IllegalStateException) { null })

        /** Firebase 오류를 형식·인증·네트워크로 나눈다(AUTH-08). 원문 메시지는 쓰지 않는다. */
        fun authFailure(e: Exception?): CommandResult<Nothing> = when (e) {
            is FirebaseAuthWeakPasswordException -> CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT, "password"))
            is FirebaseAuthUserCollisionException -> CommandResult.Rejected(Rejection(AppCode.AUTHENTICATION_FAILED, "email"))
            is FirebaseAuthInvalidCredentialsException, is FirebaseAuthInvalidUserException ->
                CommandResult.Rejected(Rejection(AppCode.AUTHENTICATION_FAILED))
            // 네트워크·요청 과다·그 밖의 오류: 인증이 틀린 게 아니므로 다시 시도할 수 있다.
            else -> CommandResult.Failed(AppError(AppCode.AUTHENTICATION_FAILED, retryable = true))
        }
    }
}
