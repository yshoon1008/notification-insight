package com.team8.notificationinsight.probe

import androidx.lifecycle.ViewModel
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.AccessSnapshot
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

internal data class ProbeUiState(
    val access: LoadState<AccessSnapshot> = LoadState.Loading,
    val listenerConnected: Boolean = false,
    val settingsLaunchError: AppError? = null,
)

internal class NotificationAccessProbeViewModel(
    private val accessPort: NotificationAccessPort,
    private val connected: StateFlow<Boolean>,
) : ViewModel() {
    private val access = MutableStateFlow<LoadState<AccessSnapshot>>(LoadState.Loading)
    private val settingsError = MutableStateFlow<AppError?>(null)

    // No screen-owned coroutine or restored Boolean is allowed to own the connection fact.
    val currentState: ProbeUiState
        get() = ProbeUiState(access.value, connected.value, settingsError.value)

    val state: Flow<ProbeUiState> = combine(access, connected, settingsError) { grant, connection, error ->
        ProbeUiState(grant, connection, error)
    }

    fun onForeground() {
        access.value = LoadState.Loading
        access.value = try {
            LoadState.Content(accessPort.readAccessState())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LoadState.Error(AppError(AppCode.READ_FAILED, retryable = true))
        }
    }

    fun openAccessSettings() {
        settingsError.value = try {
            when (val result = accessPort.openAccessSettings()) {
                is CommandResult.Applied -> null
                is CommandResult.Failed -> result.error
                else -> AppError(AppCode.SETTINGS_UNAVAILABLE, retryable = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppError(AppCode.SETTINGS_UNAVAILABLE, retryable = true)
        }
    }
}
