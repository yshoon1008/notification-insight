package com.team8.notificationinsight.probe

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Connection probe only: notification payloads are ignored, never inspected or submitted. */
class ProbeNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        ProbeConnectionState.process.onConnected()
    }

    override fun onListenerDisconnected() {
        ProbeConnectionState.process.onDisconnected()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        ProbeConnectionState.process.onDisconnected()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = Unit

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit
}
