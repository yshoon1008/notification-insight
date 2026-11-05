package com.team8.notificationinsight.probe

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.AccessSnapshot
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NotificationAccessProbeTest {
    @Test fun initialStateWaitsForAReadAndARealConnectionCallback() = runBlocking {
        val model = NotificationAccessProbeViewModel(FakeAccessPort(), ProbeConnectionState().connected)
        val state = model.state.first()
        assertEquals(LoadState.Loading, state.access)
        assertFalse(state.listenerConnected)
        assertNull(state.settingsLaunchError)
    }

    @Test fun deniedAndFailedReadsAreDifferentAndTheNextForegroundRetries() = runBlocking {
        val port = FakeAccessPort()
        val model = NotificationAccessProbeViewModel(port, ProbeConnectionState().connected)
        model.onForeground()
        assertEquals(LoadState.Content(AccessSnapshot(false)), model.state.first().access)
        port.readFailure = SecurityException("private platform detail")
        model.onForeground()
        assertEquals(LoadState.Error(AppError(AppCode.READ_FAILED, true)), model.state.first().access)
        port.readFailure = null
        port.granted = true
        model.onForeground()
        assertEquals(LoadState.Content(AccessSnapshot(true)), model.state.first().access)
        assertEquals(3, port.reads)
    }

    @Test fun permissionAndConnectionRemainIndependent() = runBlocking {
        val port = FakeAccessPort().apply { granted = true }
        val connection = ProbeConnectionState()
        val model = NotificationAccessProbeViewModel(port, connection.connected)
        model.onForeground()
        assertFalse(model.state.first().listenerConnected)
        connection.onConnected()
        assertTrue(model.state.first().listenerConnected)
        connection.onDisconnected()
        assertFalse(model.state.first().listenerConnected)
        assertEquals(LoadState.Content(AccessSnapshot(true)), model.state.first().access)
    }

    @Test fun recreatingAScreenPreservesConnectionButANewProcessStartsDisconnected() = runBlocking {
        val connection = ProbeConnectionState()
        connection.onConnected()
        val firstScreen = NotificationAccessProbeViewModel(FakeAccessPort(), connection.connected)
        val recreated = NotificationAccessProbeViewModel(FakeAccessPort(), connection.connected)
        assertTrue(firstScreen.state.first().listenerConnected)
        assertTrue(recreated.state.first().listenerConnected)
        val newProcess = NotificationAccessProbeViewModel(FakeAccessPort(), ProbeConnectionState().connected)
        assertFalse(newProcess.state.first().listenerConnected)
    }

    @Test fun openingSettingsDoesNotGrantPermissionAndReturnRequiresAFreshRead() = runBlocking {
        val port = FakeAccessPort()
        val model = NotificationAccessProbeViewModel(port, ProbeConnectionState().connected)
        model.onForeground()
        model.openAccessSettings()
        assertEquals(1, port.launches)
        assertEquals(1, port.reads)
        assertEquals(LoadState.Content(AccessSnapshot(false)), model.state.first().access)
        port.granted = true
        model.onForeground()
        val state = model.state.first()
        assertEquals(LoadState.Content(AccessSnapshot(true)), state.access)
        assertFalse(state.listenerConnected)
    }

    @Test fun settingsFailureIsSafeAndASuccessfulRetryClearsIt() = runBlocking {
        val port = FakeAccessPort()
        val model = NotificationAccessProbeViewModel(port, ProbeConnectionState().connected)
        val error = AppError(AppCode.SETTINGS_UNAVAILABLE, true)
        port.launchResult = CommandResult.Failed(error)
        model.openAccessSettings()
        assertEquals(error, model.state.first().settingsLaunchError)
        port.launchResult = CommandResult.Applied(Unit)
        model.openAccessSettings()
        assertNull(model.state.first().settingsLaunchError)
    }

    @Test fun unexpectedLaunchExceptionsBecomeSafeErrors() = runBlocking {
        val port = FakeAccessPort().apply { launchFailure = SecurityException("private detail") }
        val model = NotificationAccessProbeViewModel(port, ProbeConnectionState().connected)
        model.openAccessSettings()
        assertEquals(AppError(AppCode.SETTINGS_UNAVAILABLE, true), model.state.first().settingsLaunchError)
    }

    @Test fun cancellationIsNotReportedAsAReadOrLaunchError() {
        val cancelled = CancellationException("cancelled")
        val port = FakeAccessPort().apply { readFailure = cancelled; launchFailure = cancelled }
        val model = NotificationAccessProbeViewModel(port, ProbeConnectionState().connected)
        assertSame(cancelled, assertThrows(CancellationException::class.java) { model.onForeground() })
        assertSame(cancelled, assertThrows(CancellationException::class.java) { model.openAccessSettings() })
    }

    @Test fun primarySettingsSuccessDoesNotOpenFallback() {
        val calls = mutableListOf<String>()
        val launcher = AccessSettingsLauncher({ calls += "access" }, { calls += "general" })
        assertEquals(CommandResult.Applied(Unit), launcher.open())
        assertEquals(listOf("access"), calls)
    }

    @Test fun primarySettingsFailureUsesGeneralSettings() {
        val calls = mutableListOf<String>()
        val launcher = AccessSettingsLauncher(
            { calls += "access"; throw SecurityException("unavailable") },
            { calls += "general" },
        )
        assertEquals(CommandResult.Applied(Unit), launcher.open())
        assertEquals(listOf("access", "general"), calls)
    }

    @Test fun bothSettingsFailuresReturnAnErrorWithoutPlatformText() {
        val calls = mutableListOf<String>()
        val launcher = AccessSettingsLauncher(
            { calls += "access"; throw IllegalStateException("private primary detail") },
            { calls += "general"; throw SecurityException("private fallback detail") },
        )
        assertEquals(CommandResult.Failed(AppError(AppCode.SETTINGS_UNAVAILABLE, true)), launcher.open())
        assertEquals(listOf("access", "general"), calls)
    }

    @Test fun cancelledLaunchDoesNotTryFallback() {
        var fallbackCalled = false
        val launcher = AccessSettingsLauncher(
            { throw CancellationException("cancelled") }, { fallbackCalled = true },
        )
        assertThrows(CancellationException::class.java) { launcher.open() }
        assertFalse(fallbackCalled)
    }

    private class FakeAccessPort : NotificationAccessPort {
        var granted = false
        var reads = 0
        var launches = 0
        var readFailure: RuntimeException? = null
        var launchFailure: RuntimeException? = null
        var launchResult: CommandResult<Unit> = CommandResult.Applied(Unit)

        override fun readAccessState(): AccessSnapshot {
            reads++
            readFailure?.let { throw it }
            return AccessSnapshot(granted)
        }

        override fun openAccessSettings(): CommandResult<Unit> {
            launches++
            launchFailure?.let { throw it }
            return launchResult
        }
    }
}
