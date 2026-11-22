package com.team8.notificationinsight.platform.access

import android.os.SystemClock
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.*

/** Looks up only keys already admitted by the current collector. Never imports historical OS notifications. */
internal class AndroidActiveNotificationPort(private val source: LiveObservationSource) : ActiveNotificationPort {
    override suspend fun queryActiveKeys(request: ActiveKeysRequest): CommandResult<ActiveNotificationSnapshot> = withContext(Dispatchers.Main.immediate) {
        fun valid(): Boolean {
            val current = (source.readCurrent(request.context) as? CommandResult.Applied)?.value ?: return false
            return current.token == request.token && current.token.activeSessionId != null &&
                request.keys.all { key -> current.activeRecords.any { it.systemKey == key } }
        }
        if (!valid()) return@withContext CommandResult.Superseded
        val listener = NotificationInsightListener.connectedInstance()
            ?: return@withContext CommandResult.Failed(AppError(AppCode.READ_FAILED, true))
        try {
            val keys = if (request.keys.isEmpty()) emptySet() else
                listener.getActiveNotifications(request.keys.toTypedArray())?.mapNotNull { it?.key }?.toSet()
                    ?: return@withContext CommandResult.Failed(AppError(AppCode.READ_FAILED, true))
            if (!valid() || NotificationInsightListener.connectedInstance() !== listener) CommandResult.Superseded
            else CommandResult.Applied(ActiveNotificationSnapshot(request.token, keys.intersect(request.keys), System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { CommandResult.Failed(AppError(AppCode.READ_FAILED, true)) }
    }
}
