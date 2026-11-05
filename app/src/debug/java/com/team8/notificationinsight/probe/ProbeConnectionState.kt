package com.team8.notificationinsight.probe

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process memory only. A screen must never reset or infer the service's connection. */
internal class ProbeConnectionState {
    private val mutableConnected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = mutableConnected.asStateFlow()

    fun onConnected() { mutableConnected.value = true }
    fun onDisconnected() { mutableConnected.value = false }

    companion object {
        val process = ProbeConnectionState()
    }
}
