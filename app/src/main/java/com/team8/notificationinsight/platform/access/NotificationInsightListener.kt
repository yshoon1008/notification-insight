package com.team8.notificationinsight.platform.access

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.team8.notificationinsight.app.NotificationInsightApplication

/** The registered listener prepares the same process owner as the Activity; capture stays gated until verified. */
open class NotificationInsightListener : NotificationListenerService() {
    private val owner = Any()
    private val connections = ListenerConnectionState.process
    private val events by lazy { AndroidNotificationEventAdapter(this, connections, owner) }
    override fun onCreate() { super.onCreate(); initializeRuntime() }
    internal open fun initializeRuntime() { (application as NotificationInsightApplication).runtime }
    override fun onListenerConnected() { super.onListenerConnected(); connections.onConnected(owner); current = java.lang.ref.WeakReference(this) }
    override fun onListenerDisconnected() { clearCurrent(); connections.onDisconnected(owner); super.onListenerDisconnected() }
    override fun onDestroy() { clearCurrent(); connections.onDisconnected(owner); super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) { events.onPosted(sbn) }
    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) { events.onRemoved(sbn, reason) }
    private fun clearCurrent() { if (current?.get() === this) current = null }
    companion object {
        @Volatile private var current: java.lang.ref.WeakReference<NotificationInsightListener>? = null
        internal fun connectedInstance(): NotificationInsightListener? = current?.get()
    }
}
