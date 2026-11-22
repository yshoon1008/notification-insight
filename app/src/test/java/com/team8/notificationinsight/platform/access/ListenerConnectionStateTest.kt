package com.team8.notificationinsight.platform.access

import org.junit.Assert.*
import org.junit.Test

class ListenerConnectionStateTest {
    @Test fun synchronousSinkSeesEveryShortDisconnectAndReconnect() {
        val source = ListenerConnectionState()
        val events = mutableListOf<Boolean>()
        val binding = source.bind { events += it }
        val owner = Any()
        source.onConnected(owner)
        source.onDisconnected(owner)
        source.onConnected(owner)
        assertEquals(listOf(false, true, false, true), events)
        binding.close()
    }

    @Test fun oldListenerDestroyCannotDisconnectItsReplacement() {
        val source = ListenerConnectionState()
        val events = mutableListOf<Boolean>()
        source.bind { events += it }
        val old = Any()
        val next = Any()
        source.onConnected(old)
        source.onConnected(next)
        source.onDisconnected(old)
        assertTrue(source.connected.value)
        assertEquals(listOf(false, true, false, true), events)
    }

    @Test fun closingAnOldBindingDoesNotRemoveTheNewRootBinding() {
        val source = ListenerConnectionState()
        val oldEvents = mutableListOf<Boolean>()
        val newEvents = mutableListOf<Boolean>()
        val old = source.bind { oldEvents += it }
        val current = source.bind { newEvents += it }
        old.close()
        source.onConnected(Any())
        assertEquals(listOf(false), oldEvents)
        assertEquals(listOf(false, true), newEvents)
        current.close()
    }

    @Test fun bindingReadsTheProcessFactButANewProcessStartsDisconnected() {
        val source = ListenerConnectionState()
        source.onConnected(Any())
        var current = false
        source.bind { current = it }
        assertTrue(current)
        assertFalse(ListenerConnectionState().connected.value)
    }
}
