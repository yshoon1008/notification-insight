package com.team8.notificationinsight.probe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.team8.notificationinsight.core.contract.AppCatalogPort
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppDescriptor
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class AppCatalogProbeViewModel(
    private val catalog: AppCatalogPort,
    private val scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow<LoadState<List<AppDescriptor>>>(LoadState.Loading)
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var request: Job? = null

    fun refresh() {
        val currentGeneration = ++generation
        request?.cancel()
        mutableState.value = LoadState.Loading
        request = (scopeOverride ?: viewModelScope).launch {
            val result = try {
                when (val value = catalog.loadVisibleApps()) {
                    is CommandResult.Applied -> LoadState.Content(value.value)
                    is CommandResult.Failed -> LoadState.Error(value.error)
                    else -> LoadState.Error(AppError(AppCode.READ_FAILED, retryable = true))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LoadState.Error(AppError(AppCode.READ_FAILED, retryable = true))
            }
            if (currentGeneration == generation) mutableState.value = result
        }
    }

    override fun onCleared() {
        generation++
        request?.cancel()
    }
}
