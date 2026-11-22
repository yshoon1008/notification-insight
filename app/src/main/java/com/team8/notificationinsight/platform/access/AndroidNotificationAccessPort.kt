package com.team8.notificationinsight.platform.access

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

/** The root supplies the actual service component; this adapter neither binds it nor reads payloads. */
internal class AndroidNotificationAccessPort(context: Context, private val component: ComponentName) : NotificationAccessPort {
    private val appContext = context.applicationContext
    private val settingsLauncher = AccessSettingsLauncher(
        { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
        { open(Settings.ACTION_SETTINGS) },
    )

    init { require(component.packageName == appContext.packageName) }

    override fun readAccessState(): AccessSnapshot {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            checkNotNull(appContext.getSystemService(NotificationManager::class.java))
                .isNotificationListenerAccessGranted(component)
        } else {
            Settings.Secure.getString(appContext.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true
        }
        return AccessSnapshot(granted)
    }

    override fun openAccessSettings(): CommandResult<Unit> = settingsLauncher.open()

    private fun open(action: String) {
        appContext.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

internal class AccessSettingsLauncher(
    private val openNotificationAccess: () -> Unit,
    private val openGeneralSettings: () -> Unit,
) {
    fun open(): CommandResult<Unit> {
        for (launch in listOf(openNotificationAccess, openGeneralSettings)) {
            try {
                launch()
                return CommandResult.Applied(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Try the next destination; never expose platform exception text.
            }
        }
        return CommandResult.Failed(AppError(AppCode.SETTINGS_UNAVAILABLE, true))
    }
}
