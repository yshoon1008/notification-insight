package com.team8.notificationinsight.data.auth

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.*
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Firebase email/password owner. The app supplies the shared-queue OFF persistence for logout. */
class FirebaseSessionController(
    private val auth: FirebaseAuth?,
    private val appScope: CoroutineScope,
    private val stopCollection: (UserContext) -> CommandTicket<CollectionStopReceipt>,
) : SessionController {
    private val lock = Any()
    private val unavailable = AppError(AppCode.AUTH_STATE_UNAVAILABLE, auth != null)
    private var closed = false
    private var pendingAuth: CommandCompletion<UserContext>? = null
    private var pendingLogout: CommandCompletion<SignOutReceipt>? = null
    private var logoutIntent: UserContext? = null
    private val entryReasons = SessionEntryReasonTracker()
    private val mutableState = MutableStateFlow<SessionState>(if (auth == null) SessionState.Unavailable(unavailable) else SessionState.Checking)
    override val state: StateFlow<SessionState> = mutableState.asStateFlow()
    private val listener = FirebaseAuth.AuthStateListener { firebase -> synchronized(lock) {
        if (!closed && pendingAuth == null && pendingLogout == null && logoutIntent == null) refreshFrom(firebase)
    } }

    init {
        auth?.addAuthStateListener(listener)
        requireNotNull(appScope.coroutineContext[Job]).invokeOnCompletion {
            synchronized(lock) {
                closed = true
                pendingAuth?.complete(CommandResult.Failed(unavailable)); pendingAuth = null
                pendingLogout?.complete(CommandResult.Failed(unavailable)); pendingLogout = null
                mutableState.value = SessionState.Unavailable(unavailable)
            }
            auth?.removeAuthStateListener(listener)
        }
    }

    override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> = synchronized(lock) {
        validateSignIn(input.email, input.password)?.let { return@synchronized completedTicket(CommandResult.Rejected(it)) }
        authenticate(SessionEntryReason.SIGN_IN) { it.signInWithEmailAndPassword(input.email.trim(), input.password) }
    }

    override fun signUp(input: SignUpInput): CommandTicket<UserContext> = synchronized(lock) {
        validateSignUp(input.email, input.password, input.confirmation)?.let { return@synchronized completedTicket(CommandResult.Rejected(it)) }
        authenticate(SessionEntryReason.SIGN_UP) { it.createUserWithEmailAndPassword(input.email.trim(), input.password) }
    }

    private fun authenticate(reason: SessionEntryReason, start: (FirebaseAuth) -> Task<AuthResult>): CommandTicket<UserContext> {
        val firebase = auth ?: return completedTicket(CommandResult.Failed(unavailable))
        if (closed) return completedTicket(CommandResult.Failed(unavailable))
        if (pendingAuth != null || pendingLogout != null || logoutIntent != null || mutableState.value != SessionState.SignedOut)
            return completedTicket(CommandResult.Rejected(Rejection(AppCode.BUSY)))
        val completion = CommandCompletion<UserContext>()
        entryReasons.explicitEntry()
        pendingAuth = completion
        try {
            start(firebase).addOnCompleteListener { done -> synchronized(lock) {
                if (pendingAuth !== completion) return@synchronized
                pendingAuth = null
                val uid = if (done.isSuccessful) done.result?.user?.uid else null
                val result = if (uid != null && firebase.currentUser?.uid == uid) {
                    val active = active(uid, reason)
                    mutableState.value = active
                    CommandResult.Applied(active.context)
                } else {
                    refreshFrom(firebase)
                    if (done.isSuccessful) CommandResult.Superseded else authFailure(done.exception)
                }
                completion.complete(result)
            } }
        } catch (failure: Exception) {
            pendingAuth = null
            completion.complete(authFailure(failure))
        }
        return completion.ticket
    }

    override fun retrySessionCheck(): CommandTicket<Unit> = synchronized(lock) {
        val firebase = auth ?: return@synchronized completedTicket(CommandResult.Failed(unavailable))
        if (closed) return@synchronized completedTicket(CommandResult.Failed(unavailable))
        if (pendingAuth != null || pendingLogout != null) return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.BUSY)))
        val intent = logoutIntent
        if (intent == null) {
            refreshFrom(firebase)
            completedTicket(CommandResult.Applied(Unit))
        } else {
            val retry = beginLogout(intent, firebase)
            val completion = CommandCompletion<Unit>()
            val job = appScope.launch {
                val mapped: CommandResult<Unit> = when (val result = retry.awaitResult()) {
                    is CommandResult.Applied -> CommandResult.Applied(Unit)
                    is CommandResult.Failed -> CommandResult.Failed(result.error)
                    is CommandResult.Rejected -> CommandResult.Rejected(result.reason)
                    CommandResult.Superseded -> CommandResult.Superseded
                }
                completion.complete(mapped)
            }
            job.invokeOnCompletion { if (it != null) completion.complete(CommandResult.Failed(unavailable)) }
            completion.ticket
        }
    }

    override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> = synchronized(lock) {
        val firebase = auth ?: return@synchronized completedTicket(CommandResult.Failed(unavailable))
        if (closed) return@synchronized completedTicket(CommandResult.Failed(unavailable))
        if (pendingLogout != null || pendingAuth != null) return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.BUSY)))
        val active = mutableState.value as? SessionState.Active
        if (active?.context != context || firebase.currentUser?.uid != context.ownerUid)
            return@synchronized completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        beginLogout(context, firebase)
    }

    private fun beginLogout(context: UserContext, firebase: FirebaseAuth): CommandTicket<SignOutReceipt> {
        entryReasons.explicitEntry()
        val completion = CommandCompletion<SignOutReceipt>()
        pendingLogout = completion
        logoutIntent = context
        // This immediately gates the root, even before its StateFlow observer is dispatched.
        mutableState.value = SessionState.SigningOut
        val stop = try { stopCollection(context) } catch (_: Exception) {
            completedTicket(CommandResult.Failed(AppError(AppCode.WRITE_FAILED, true)))
        }
        val job = appScope.launch {
            val result = stop.awaitResult()
            synchronized(lock) {
                if (pendingLogout !== completion) return@synchronized
                if (firebase.currentUser?.uid?.let { it != context.ownerUid } == true) {
                    pendingLogout = null; logoutIntent = null
                    refreshFrom(firebase)
                    completion.complete(CommandResult.Superseded)
                    return@synchronized
                }
                try {
                    firebase.signOut()
                    check(firebase.currentUser == null)
                    pendingLogout = null; logoutIntent = null
                    mutableState.value = SessionState.SignedOut
                    completion.complete(CommandResult.Applied(receiptAfterAuthenticationEnded(result)))
                } catch (_: Exception) {
                    pendingLogout = null
                    mutableState.value = SessionState.Unavailable(unavailable)
                    completion.complete(CommandResult.Failed(unavailable))
                    // Keep logoutIntent. Rechecking must finish logout, never reopen an old ACTIVE.
                }
            }
        }
        job.invokeOnCompletion { failure -> if (failure != null) synchronized(lock) {
            if (pendingLogout === completion) {
                pendingLogout = null
                mutableState.value = SessionState.Unavailable(unavailable)
                completion.complete(CommandResult.Failed(unavailable))
            }
        } }
        return completion.ticket
    }

    private fun refreshFrom(firebase: FirebaseAuth) {
        val uid = firebase.currentUser?.uid
        val previous = mutableState.value as? SessionState.Active
        val entryReason = entryReasons.snapshot(previous, uid)
        mutableState.value = when {
            uid == null -> SessionState.SignedOut
            previous?.context?.ownerUid == uid -> previous
            else -> active(uid, entryReason)
        }
    }

    private fun active(uid: String, reason: SessionEntryReason) = SessionState.Active(UserContext(uid, UUID.randomUUID().toString()), reason)

    companion object {
        internal fun receiptAfterAuthenticationEnded(result: CommandResult<CollectionStopReceipt>): SignOutReceipt {
            val stopped = (result as? CommandResult.Applied)?.value
            val saved = stopped?.stopPersisted == true
            val warning = if (saved) null else stopped?.error?.code ?: (result as? CommandResult.Failed)?.error?.code ?: AppCode.WRITE_FAILED
            return SignOutReceipt(true, saved, warning, stopped?.restartMayResume ?: true)
        }

        fun create(scope: CoroutineScope, stopCollection: (UserContext) -> CommandTicket<CollectionStopReceipt>): FirebaseSessionController =
            FirebaseSessionController(try { FirebaseAuth.getInstance() } catch (_: IllegalStateException) { null }, scope, stopCollection)

        fun authFailure(e: Exception?): CommandResult<Nothing> {
            if (isAuthConfigurationFailure((e as? FirebaseAuthException)?.errorCode, e?.message))
                return CommandResult.Failed(AppError(AppCode.AUTH_STATE_UNAVAILABLE, false))
            return when (e) {
                is FirebaseAuthWeakPasswordException -> CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT, "password"))
                is FirebaseAuthUserCollisionException -> CommandResult.Rejected(Rejection(AppCode.AUTHENTICATION_FAILED, "email"))
                is FirebaseAuthInvalidCredentialsException, is FirebaseAuthInvalidUserException -> CommandResult.Rejected(Rejection(AppCode.AUTHENTICATION_FAILED))
                else -> CommandResult.Failed(AppError(AppCode.AUTHENTICATION_FAILED, true))
            }
        }
    }
}
