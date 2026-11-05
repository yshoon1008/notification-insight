package com.team8.notificationinsight.probe

import com.team8.notificationinsight.core.contract.AppCatalogPort
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppDescriptor
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class AppCatalogProbeTest {
    @Test fun loadingIsVisibleUntilTheQueryCompletes() = runBlocking {
        val pending = CompletableDeferred<CommandResult<List<AppDescriptor>>>()
        val model = AppCatalogProbeViewModel(port { pending.await() }, this)
        assertEquals(LoadState.Loading, model.state.value)
        model.refresh()
        yield()
        assertEquals(LoadState.Loading, model.state.value)
        val apps = listOf(AppDescriptor("sample.school", "School"))
        pending.complete(CommandResult.Applied(apps))
        yield()
        assertEquals(LoadState.Content(apps), model.state.value)
    }

    @Test fun emptyAndFailedQueriesAreDistinctAndRetryCanRecover() = runBlocking {
        var response: CommandResult<List<AppDescriptor>> = CommandResult.Applied(emptyList())
        val model = AppCatalogProbeViewModel(port { response }, this)
        model.refresh(); yield()
        assertEquals(LoadState.Content(emptyList<AppDescriptor>()), model.state.value)
        val error = AppError(AppCode.READ_FAILED, true)
        response = CommandResult.Failed(error)
        model.refresh(); yield()
        assertEquals(LoadState.Error(error), model.state.value)
        val apps = listOf(AppDescriptor("sample.school", null))
        response = CommandResult.Applied(apps)
        model.refresh(); yield()
        assertEquals(LoadState.Content(apps), model.state.value)
    }

    @Test fun aLatePreviousResultCannotOverwriteTheLatestQuery() = runBlocking {
        val late = CompletableDeferred<CommandResult<List<AppDescriptor>>>()
        val latest = listOf(AppDescriptor("sample.latest", "Latest"))
        var calls = 0
        val model = AppCatalogProbeViewModel(port {
            calls++
            if (calls == 1) withContext(NonCancellable) { late.await() }
            else CommandResult.Applied(latest)
        }, this)
        model.refresh(); yield()
        model.refresh(); yield()
        assertEquals(LoadState.Content(latest), model.state.value)
        late.complete(CommandResult.Applied(listOf(AppDescriptor("sample.old", "Old"))))
        yield(); yield()
        assertEquals(2, calls)
        assertEquals(LoadState.Content(latest), model.state.value)
    }

    @Test fun cancellationDoesNotBecomeAReadError() = runBlocking {
        val model = AppCatalogProbeViewModel(port { throw CancellationException("cancelled") }, this)
        model.refresh(); yield()
        assertEquals(LoadState.Loading, model.state.value)
    }

    @Test fun unexpectedExceptionsAreSafeErrors() = runBlocking {
        val model = AppCatalogProbeViewModel(port { throw SecurityException("private list detail") }, this)
        model.refresh(); yield()
        assertEquals(LoadState.Error(AppError(AppCode.READ_FAILED, true)), model.state.value)
    }

    private fun port(query: suspend () -> CommandResult<List<AppDescriptor>>) = object : AppCatalogPort {
        override suspend fun loadVisibleApps() = query()
    }
}
