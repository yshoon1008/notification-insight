package com.team8.notificationinsight.platform.catalog

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.team8.notificationinsight.core.contract.AppCatalogPort
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppDescriptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Launcher-visible apps for this Android user, not a complete installed-package inventory. */
class AndroidAppCatalogPort(
    context: Context,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AppCatalogPort {
    private val appContext = context.applicationContext
    private val catalog = VisibleAppCatalog(appContext.packageName, ::queryCandidates, dispatcher)

    override suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>> = catalog.loadVisibleApps()

    private fun queryCandidates(): List<CatalogCandidate> {
        val manager = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            manager.queryIntentActivities(intent, 0)
        }
        return matches.mapNotNull { match ->
            val activity = match.activityInfo ?: return@mapNotNull null
            CatalogCandidate(activity.packageName) {
                activity.applicationInfo?.loadLabel(manager)?.toString()
            }
        }
    }
}
