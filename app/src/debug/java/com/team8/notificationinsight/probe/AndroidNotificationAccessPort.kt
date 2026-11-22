package com.team8.notificationinsight.probe

import android.content.ComponentName
import android.content.Context
import com.team8.notificationinsight.core.contract.NotificationAccessPort

internal class AndroidNotificationAccessPort(context: Context) : NotificationAccessPort by
    com.team8.notificationinsight.platform.access.AndroidNotificationAccessPort(
        context, ComponentName(context.applicationContext, com.team8.notificationinsight.platform.access.NotificationInsightListener::class.java),
    )

internal typealias AccessSettingsLauncher = com.team8.notificationinsight.platform.access.AccessSettingsLauncher
