package com.team8.notificationinsight.probe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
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
import com.team8.notificationinsight.core.model.AppDescriptor
import com.team8.notificationinsight.core.model.LoadState

@Composable
internal fun AppCatalogProbeScreen(
    state: LoadState<List<AppDescriptor>>,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onBack) { Text(stringResource(R.string.probe_back)) }
            Text(stringResource(R.string.catalog_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.catalog_description))
            Text(stringResource(R.string.catalog_read_only), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onRefresh) { Text(stringResource(R.string.catalog_refresh)) }
        }
        when (state) {
            LoadState.Loading -> item {
                CircularProgressIndicator()
                Text(stringResource(R.string.catalog_loading))
            }
            is LoadState.Error -> item {
                Text(stringResource(R.string.catalog_failed), color = MaterialTheme.colorScheme.error)
            }
            is LoadState.Content -> {
                item { Text(stringResource(R.string.catalog_count, state.value.size)) }
                if (state.value.isEmpty()) item { Text(stringResource(R.string.catalog_empty)) }
                items(state.value, key = { it.packageName }) { app ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(app.label ?: app.packageName, style = MaterialTheme.typography.titleMedium)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
