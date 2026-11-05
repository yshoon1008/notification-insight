package com.team8.notificationinsight.probe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.R
import com.team8.notificationinsight.core.model.LoadState

@Composable
internal fun NotificationAccessProbeScreen(
    state: ProbeUiState,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.probe_back)) }
        Text(stringResource(R.string.probe_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.probe_description))
        when (val access = state.access) {
            LoadState.Loading -> {
                CircularProgressIndicator()
                Text(stringResource(R.string.probe_access_loading))
            }
            is LoadState.Error -> Text(
                stringResource(R.string.probe_access_failed), color = MaterialTheme.colorScheme.error,
            )
            is LoadState.Content -> Text(stringResource(
                if (access.value.permissionGranted) R.string.probe_access_granted else R.string.probe_access_required,
            ))
        }
        Text(stringResource(if (state.listenerConnected) R.string.probe_connected else R.string.probe_disconnected))
        Text(stringResource(R.string.probe_collection_off), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.probe_off_explanation))
        Text(stringResource(R.string.probe_privacy))
        Button(onClick = onOpenSettings) { Text(stringResource(R.string.probe_settings)) }
        Text(stringResource(R.string.probe_settings_hint), style = MaterialTheme.typography.bodySmall)
        if (state.settingsLaunchError != null) {
            Text(stringResource(R.string.probe_settings_failed), color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(onClick = onRefresh) { Text(stringResource(R.string.probe_refresh)) }
    }
}
