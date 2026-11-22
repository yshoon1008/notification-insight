package com.team8.notificationinsight.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.team8.notificationinsight.core.contract.RuleRepository
import com.team8.notificationinsight.core.model.UserContext
import com.team8.notificationinsight.core.model.SessionState
import com.team8.notificationinsight.ui.auth.*
import com.team8.notificationinsight.ui.collection.CollectionRecordsViewModel
import com.team8.notificationinsight.ui.keywords.*

@Composable
internal fun CollectionAppEntry(onSamples: (() -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as NotificationInsightApplication
    val runtime = remember(app) { app.runtime }
    val auth: AuthViewModel = viewModel(key = "live-auth", factory = remember(runtime) {
        viewModelFactory { initializer { AuthViewModel(runtime.sessions, AuthMode.SIGN_IN) } }
    })
    val model: CollectionRecordsViewModel = viewModel(key = "live-records", factory = remember(runtime) {
        viewModelFactory { initializer { CollectionRecordsViewModel(runtime.sessions, runtime.collection, runtime.records,
            runtime.apps, runtime.access, runtime.calendar, runtime.analysis) } }
    })
    val session by runtime.sessions.state.collectAsStateWithLifecycle()
    val form by auth.form.collectAsStateWithLifecycle()
    val snapshot by model.collectionState.collectAsStateWithLifecycle()
    val records by model.recordState.collectAsStateWithLifecycle()
    val apps by model.apps.collectAsStateWithLifecycle()
    val action by model.action.collectAsStateWithLifecycle()
    val analysisIssue by model.analysisFailure.collectAsStateWithLifecycle()
    LifecycleResumeEffect(model) { model.onForeground(); onPauseOrDispose { } }
    val active = session as? SessionState.Active
    LaunchedEffect(active?.context) { if (active != null) model.onForeground() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            if (active == null) {
                if (onSamples != null && (session == SessionState.SignedOut || session is SessionState.Unavailable))
                    TextButton(onClick = onSamples) { Text("샘플 화면 보기") }
                AuthScreen(form, session, auth::editEmail, auth::editPassword, auth::editConfirmation,
                    auth::submit, auth::switchMode, { auth.retry(); Unit })
            } else key(active.context.contextId) {
                val context = active.context
                AuthenticatedRecordRoutes(context, runtime, model, snapshot, records, apps, action, analysisIssue) { auth.signOut(context) }
            }
        }
    }
}

@Composable
internal fun KeywordsRoute(context: UserContext, rules: RuleRepository, onBack: () -> Unit) {
    val store = remember(context) { ViewModelStore() }
    DisposableEffect(store) { onDispose { store.clear() } }
    val owner = remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
    val model: KeywordViewModel = viewModel(viewModelStoreOwner = owner, factory = remember(context, rules) {
        viewModelFactory { initializer { KeywordViewModel(context, rules) } }
    })
    val state by model.state.collectAsStateWithLifecycle()
    val actions = remember(model) { KeywordActions(model::retry, model::addSuggestion, model::openEdit, model::setEnabled,
        model::delete, model::dismissMessage, model::openNew, model::cancelEdit, model::editPhrase, model::editDirection, model::saveEdit) }
    KeywordScreen(state, actions, onBack)
}
