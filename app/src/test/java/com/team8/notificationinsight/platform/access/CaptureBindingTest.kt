package com.team8.notificationinsight.platform.access

import com.team8.notificationinsight.core.contract.NotificationCapturePort
import com.team8.notificationinsight.core.model.*
import org.junit.Assert.*
import org.junit.Test

class CaptureBindingTest {
    private class Port : NotificationCapturePort {
        val connections = mutableListOf<Boolean>()
        override fun listenerConnectionChanged(connected: Boolean) { connections += connected }
        override fun tryAcquirePermit(packageName: String): CapturePermit? = null
        override fun offerPosted(permit: CapturePermit, observation: PostedObservation): CaptureReceipt = error("No payload in connection test")
        override fun offerRemoved(permit: CapturePermit, observation: RemovedObservation): CaptureReceipt = error("No payload in connection test")
    }

    @Test fun bindingDoesNotInferAConnectionAndOnlyTheCurrentListenerCanCapture() {
        val source = ListenerConnectionState()
        val owner = Any()
        val port = Port()
        val binding = source.bindCapture(port)
        assertEquals(listOf(false), port.connections)
        assertNull(source.currentCapture(owner))
        source.onConnected(owner)
        assertSame(port, source.currentCapture(owner))
        assertTrue(source.isCurrentCapture(owner, port))
        assertNull(source.currentCapture(Any()))
        source.onDisconnected(owner)
        assertNull(source.currentCapture(owner))
        binding.close()
    }

    @Test fun rootReplacementAndStaleCloseCannotRouteToOrUnbindTheWrongOwner() {
        val source = ListenerConnectionState()
        val owner = Any()
        source.onConnected(owner)
        val first = Port()
        val second = Port()
        val oldBinding = source.bindCapture(first)
        val currentBinding = source.bindCapture(second)
        assertFalse(source.isCurrentCapture(owner, first))
        oldBinding.close()
        assertSame(second, source.currentCapture(owner))
        currentBinding.close()
        assertNull(source.currentCapture(owner))
        assertTrue(source.connected.value) // Unbinding a consumer does not fabricate an OS disconnect.
    }

    @Test fun oldServiceCallbacksCannotReadTheReplacementServicesCapturePort() {
        val source = ListenerConnectionState()
        val oldOwner = Any()
        val newOwner = Any()
        val port = Port()
        source.bindCapture(port)
        source.onConnected(oldOwner)
        source.onConnected(newOwner)
        assertNull(source.currentCapture(oldOwner))
        source.onDisconnected(oldOwner)
        assertSame(port, source.currentCapture(newOwner))
        assertEquals(listOf(false, true, false, true), port.connections)
    }

    @Test fun aReadOnlyProbeBindingNeverExposesACapturePort() {
        val source = ListenerConnectionState()
        val owner = Any()
        source.onConnected(owner)
        source.bind { }
        assertNull(source.currentCapture(owner))
    }
}
