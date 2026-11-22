package com.team8.notificationinsight.probe

import com.team8.notificationinsight.platform.access.ListenerConnectionState
import kotlinx.coroutines.flow.StateFlow

/** Process memory only. A screen must never reset or infer the service's connection. */
internal class ProbeConnectionState(val source: ListenerConnectionState = ListenerConnectionState()) {
    private val defaultOwner = Any()
    val connected: StateFlow<Boolean> = source.connected

    fun onConnected(owner: Any = defaultOwner) { source.onConnected(owner) }
    fun onDisconnected(owner: Any = defaultOwner) { source.onDisconnected(owner) }

    companion object {
        val process = ProbeConnectionState(ListenerConnectionState.process)
    }
}
