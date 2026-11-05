package com.team8.notificationinsight.platform.catalog

import com.team8.notificationinsight.core.contract.AppCatalogPort
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppDescriptor
import com.team8.notificationinsight.core.model.AppError
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class CatalogCandidate(val packageName: String, val readLabel: () -> String?)

/** No persistence or logging: installed-app information is kept in the returned snapshot only. */
internal class VisibleAppCatalog(
    private val ownPackage: String,
    private val query: () -> List<CatalogCandidate>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AppCatalogPort {
    override suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>> = withContext(dispatcher) {
        try {
            val seen = mutableSetOf<String>()
            val apps = query().mapNotNull { candidate ->
                ensureActive()
                val packageName = candidate.packageName
                if (packageName.isBlank() || packageName == ownPackage || !seen.add(packageName)) {
                    return@mapNotNull null
                }
                val label = try {
                    candidate.readLabel()?.takeIf { it.isNotBlank() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                AppDescriptor(packageName, label, iconReference = null)
            }.sortedWith(compareBy<AppDescriptor> {
                (it.label ?: it.packageName).lowercase(Locale.ROOT)
            }.thenBy { it.packageName })
            CommandResult.Applied(apps)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CommandResult.Failed(AppError(AppCode.READ_FAILED, retryable = true))
        }
    }
}
