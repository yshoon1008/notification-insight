package com.team8.notificationinsight.probe

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.AccessSnapshot
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import kotlinx.coroutines.CancellationException

internal class AndroidNotificationAccessPort(context: Context) : NotificationAccessPort {
    private val appContext = context.applicationContext
    private val component = ComponentName(appContext, ProbeNotificationListener::class.java)
    private val settingsLauncher = AccessSettingsLauncher(
        openNotificationAccess = { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
        openGeneralSettings = { open(Settings.ACTION_SETTINGS) },
    )

    override fun readAccessState(): AccessSnapshot {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            checkNotNull(appContext.getSystemService(NotificationManager::class.java))
                .isNotificationListenerAccessGranted(component)
        } else {
            // API 26: compare components, rather than granting every service in the package.
            Settings.Secure.getString(appContext.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true
        }
        return AccessSnapshot(permissionGranted = granted)
    }

    override fun openAccessSettings(): CommandResult<Unit> = settingsLauncher.open()

    private fun open(action: String) {
        appContext.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Independent of Android so both launch failures can be verified without opening settings. */
internal class AccessSettingsLauncher(
    private val openNotificationAccess: () -> Unit,
    private val openGeneralSettings: () -> Unit,
) {
    fun open(): CommandResult<Unit> {
        for (launch in listOf(openNotificationAccess, openGeneralSettings)) {
            try {
                launch()
                // Opening settings is neither a permission grant nor a collection start.
                return CommandResult.Applied(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Try the next destination. Never expose platform exception text.
            }
        }
        return CommandResult.Failed(AppError(AppCode.SETTINGS_UNAVAILABLE, retryable = true))
    }
}
