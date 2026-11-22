package com.team8.notificationinsight.app

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.team8.notificationinsight.core.model.UserContext
import com.team8.notificationinsight.ui.settings.*

/** The authenticated root owns entry/back state; each child owns only its screen ViewModels. */
@Composable
internal fun RuleSettingsRoute(
    context: UserContext,
    runtime: CollectionAppRuntime,
    page: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
    onDeleteAll: () -> Unit,
    onSignOut: () -> Unit,
    busy: Boolean,
    message: String?,
) {
    when (page) {
        "app_importance" -> {
            val owner = settingsOwner(context, page)
            val model: AppImportanceViewModel = viewModel(viewModelStoreOwner = owner,
                factory = remember(context, runtime) {
                    viewModelFactory { initializer { AppImportanceViewModel(context, runtime.rules, runtime.apps, runtime.scoring) } }
                })
            val state by model.state.collectAsStateWithLifecycle()
            AppImportanceScreen(state, model::setImportance, model::retry, onBack)
        }
        "scoring" -> {
            val owner = settingsOwner(context, page)
            val model: ScoringSettingsViewModel = viewModel(viewModelStoreOwner = owner,
                factory = remember(context, runtime) {
                    viewModelFactory { initializer { ScoringSettingsViewModel(context, runtime.scoring) } }
                })
            val state by model.state.collectAsStateWithLifecycle()
            ScoringSettingsScreen(state, model::step, model::useDefaults, model::save, model::retry, onBack)
        }
        else -> RuleSettingsMenuScreen(enabled,
            { onSelect("app_importance") }, { onSelect("scoring") }, onBack,
            { onSelect("collection") }, { onSelect("app_selection") }, { onSelect("keywords") },
            onDeleteAll, onSignOut, busy, message)
    }
}

@Composable
private fun settingsOwner(context: UserContext, page: String): ViewModelStoreOwner {
    val store = remember(context, page) { ViewModelStore() }
    DisposableEffect(store) { onDispose { store.clear() } }
    return remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
}
