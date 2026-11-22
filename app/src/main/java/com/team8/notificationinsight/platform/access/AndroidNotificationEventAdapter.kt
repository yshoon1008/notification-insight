package com.team8.notificationinsight.platform.access

import android.app.Notification
import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import com.team8.notificationinsight.core.model.CaptureReceipt
import com.team8.notificationinsight.core.model.PostedObservation
import com.team8.notificationinsight.core.model.RemovedObservation
import kotlinx.coroutines.CancellationException

/** Called synchronously on the service callback path. No coroutine per event, queue, or UID fallback. */
internal class AndroidNotificationEventAdapter(
    context: Context,
    private val connections: ListenerConnectionState,
    private val listenerOwner: Any,
    private val epochMillis: () -> Long = System::currentTimeMillis,
    private val monotonicMillis: () -> Long? = { SystemClock.elapsedRealtime() },
    private val labelForPackage: ((String) -> String?)? = null,
) {
    private val appContext = context.applicationContext

    fun onPosted(sbn: StatusBarNotification?): CaptureReceipt? {
        if (sbn == null) return null
        val port = connections.currentCapture(listenerOwner) ?: return null
        val observedAt = epochMillis()
        val monotonic = optional { monotonicMillis()?.takeIf { it >= 0 } }
        val pkg = sbn.packageName
        if (pkg.isBlank() || pkg == appContext.packageName) return null
        val key = sbn.key
        if (key.isBlank()) return null
        val permit = port.tryAcquirePermit(pkg) ?: return null
        if (!connections.isCurrentCapture(listenerOwner, port)) return null
        // Notification/extras/labels are touched only after the original port issued permission.
        val notification = sbn.notification
        val observation = PostedObservation(
            systemKey = key, packageName = pkg,
            appLabel = optional { readLabel(pkg) },
            title = optional { notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() },
            body = optional { notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString() },
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isOngoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0,
            observedAt = observedAt, monotonicMillis = monotonic, category = notification.category,
        )
        // Never hand an old permit/payload to a newly bound root, even if binding changed mid-copy.
        return connections.deliverCapture(listenerOwner, port) { port.offerPosted(permit, observation) }
    }

    fun onRemoved(sbn: StatusBarNotification?, reason: Int): CaptureReceipt? {
        if (sbn == null) return null
        val port = connections.currentCapture(listenerOwner) ?: return null
        val observedAt = epochMillis()
        val monotonic = optional { monotonicMillis()?.takeIf { it >= 0 } }
        val pkg = sbn.packageName
        if (pkg.isBlank() || pkg == appContext.packageName) return null
        val key = sbn.key
        if (key.isBlank()) return null
        val permit = port.tryAcquirePermit(pkg) ?: return null
        if (!connections.isCurrentCapture(listenerOwner, port)) return null
        // Removed SBNs can be light: matching metadata is sufficient, payload is never read.
        val observation = RemovedObservation(key, pkg, reason, observedAt, monotonic)
        return connections.deliverCapture(listenerOwner, port) { port.offerRemoved(permit, observation) }
    }

    @Suppress("DEPRECATION")
    private fun readLabel(pkg: String): String? {
        val custom = labelForPackage
        if (custom != null) return custom(pkg)
        val manager = appContext.packageManager
        return manager.getApplicationLabel(manager.getApplicationInfo(pkg, 0)).toString()
    }

    private inline fun <T> optional(read: () -> T?): T? = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Missing/restricted/malformed optional fields remain unknown, without raw exception logs.
        null
    }
}
