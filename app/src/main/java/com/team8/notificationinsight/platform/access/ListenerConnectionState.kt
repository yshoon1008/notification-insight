package com.team8.notificationinsight.platform.access

import com.team8.notificationinsight.core.contract.NotificationCapturePort
import com.team8.notificationinsight.core.model.CaptureReceipt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process facts. The StateFlow is for display; the one synchronous sink receives every transition. */
internal class ListenerConnectionState {
    private class Binding(val consume: (Boolean) -> Unit, val capture: NotificationCapturePort? = null)
    private val lock = Any()
    private val mutableConnected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = mutableConnected.asStateFlow()
    private var owner: Any? = null
    private var binding: Binding? = null

    /** Root only, outside the command admission lock. The sink must not call back into this source. */
    fun bind(consume: (Boolean) -> Unit): AutoCloseable = install(Binding(consume))

    /** Authenticated app root only. Never bind a sample/fake collector or bind from a screen. */
    fun bindCapture(port: NotificationCapturePort): AutoCloseable = install(Binding(port::listenerConnectionChanged, port))

    private fun install(next: Binding): AutoCloseable = synchronized(lock) {
        binding = next
        next.consume(mutableConnected.value)
        AutoCloseable { synchronized(lock) { if (binding === next) binding = null } }
    }

    fun currentCapture(listenerOwner: Any): NotificationCapturePort? = synchronized(lock) {
        binding?.capture.takeIf { owner === listenerOwner && mutableConnected.value }
    }

    fun isCurrentCapture(listenerOwner: Any, port: NotificationCapturePort): Boolean = synchronized(lock) {
        owner === listenerOwner && mutableConnected.value && binding?.capture === port
    }

    /** Only the short port admission call belongs here; never copy SDK payloads under this lock. */
    fun deliverCapture(listenerOwner: Any, port: NotificationCapturePort, deliver: () -> CaptureReceipt): CaptureReceipt? = synchronized(lock) {
        if (owner === listenerOwner && mutableConnected.value && binding?.capture === port) deliver() else null
    }

    fun onConnected(listenerOwner: Any) = synchronized(lock) {
        if (owner === listenerOwner) return@synchronized
        if (owner != null) publish(false)
        owner = listenerOwner
        publish(true)
    }

    fun onDisconnected(listenerOwner: Any) = synchronized(lock) {
        if (owner !== listenerOwner) return@synchronized
        owner = null
        publish(false)
    }

    private fun publish(connected: Boolean) {
        mutableConnected.value = connected
        // No scope.launch/Flow conflation between a real disconnect and reconnect.
        binding?.consume?.invoke(connected)
    }

    companion object {
        /** Shared by the application root and the service; independent instances remain testable. */
        val process = ListenerConnectionState()
    }
}
