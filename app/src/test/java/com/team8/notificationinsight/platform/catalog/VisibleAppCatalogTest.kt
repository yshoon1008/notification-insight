package com.team8.notificationinsight.platform.catalog

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VisibleAppCatalogTest {
    @Test fun ownPackageAndDuplicateActivitiesAreExcludedBeforeReadingLabels() = runBlocking {
        var forbiddenReads = 0
        val result = catalog {
            listOf(
                CatalogCandidate("self") { forbiddenReads++; "Self" },
                CatalogCandidate("sample.school") { "School" },
                CatalogCandidate("sample.school") { forbiddenReads++; "Other launcher" },
                CatalogCandidate("") { forbiddenReads++; "Invalid" },
            )
        }.loadVisibleApps() as CommandResult.Applied
        assertEquals(listOf("sample.school"), result.value.map { it.packageName })
        assertEquals(0, forbiddenReads)
        assertNull(result.value.single().iconReference)
    }

    @Test fun unreadableOrBlankLabelsKeepThePackage() = runBlocking {
        val result = catalog {
            listOf(
                CatalogCandidate("sample.one") { throw SecurityException("private detail") },
                CatalogCandidate("sample.two") { "   " },
                CatalogCandidate("sample.three") { null },
            )
        }.loadVisibleApps() as CommandResult.Applied
        assertEquals(3, result.value.size)
        assertTrue(result.value.all { it.label == null })
    }

    @Test fun displayOrderUsesLabelOrPackageAndPackageBreaksTies() = runBlocking {
        val reader = catalog {
            listOf(
                CatalogCandidate("sample.z") { "Zoo" },
                CatalogCandidate("sample.b") { "ALPHA" },
                CatalogCandidate("sample.a") { "Alpha" },
                CatalogCandidate("beta.sample") { null },
            )
        }
        val result = reader.loadVisibleApps() as CommandResult.Applied
        assertEquals(listOf("sample.a", "sample.b", "beta.sample", "sample.z"), result.value.map { it.packageName })
        assertEquals(result, reader.loadVisibleApps())
    }

    @Test fun emptyQueryIsSuccessful() = runBlocking {
        assertEquals(CommandResult.Applied(emptyList<Any>()), catalog { emptyList() }.loadVisibleApps())
    }

    @Test fun failedQueryIsNotAnEmptyListAndDoesNotExposeTheException() = runBlocking {
        val result = catalog { throw SecurityException("private app list detail") }.loadVisibleApps()
        assertEquals(CommandResult.Failed(AppError(AppCode.READ_FAILED, true)), result)
    }

    @Test fun queryCancellationIsPropagated() = runBlocking {
        val cancelled = CancellationException("cancelled")
        try {
            catalog { throw cancelled }.loadVisibleApps()
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancelled, actual)
        }
    }

    @Test fun labelCancellationIsNotTreatedAsMissingLabel() = runBlocking {
        val cancelled = CancellationException("cancelled")
        try {
            catalog { listOf(CatalogCandidate("sample.school") { throw cancelled }) }.loadVisibleApps()
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancelled, actual)
        }
    }

    private fun catalog(query: () -> List<CatalogCandidate>) =
        VisibleAppCatalog("self", query, Dispatchers.Unconfined)
}
