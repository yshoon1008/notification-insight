package com.team8.notificationinsight.platform.time

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.team8.notificationinsight.core.model.CalendarContext
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-owned calendar signals; foreground catch-up is also requested by the entry screen. */
internal class AndroidCalendarSource(context: Context, private val scope: CoroutineScope) : CalendarRefreshSource {
    private val app = context.applicationContext
    private val lock = Any()
    private val state = MutableStateFlow(current(0))
    private var timer: Job? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { refreshNow() }
    }
    init {
        ContextCompat.registerReceiver(app, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        refreshNow()
        requireNotNull(scope.coroutineContext[Job]).invokeOnCompletion {
            synchronized(lock) { timer?.cancel() }
            app.unregisterReceiver(receiver)
        }
    }
    override fun observe() = state.asStateFlow()
    override fun refreshNow(): Unit = synchronized(lock) {
        if (!scope.isActive) return@synchronized
        val next = current(Math.addExact(state.value.calendarRevision, 1))
        state.value = next
        timer?.cancel()
        val midnight = LocalDate.parse(next.referenceDate).plusDays(1).atStartOfDay(ZoneId.of(next.zoneId)).toInstant().toEpochMilli()
        timer = scope.launch { delay((midnight - System.currentTimeMillis()).coerceAtLeast(1)); refreshNow() }
    }
    private fun current(revision: Long): CalendarContext {
        val zone = ZoneId.systemDefault()
        return CalendarContext(LocalDate.now(zone).toString(), zone.id, revision)
    }
}
