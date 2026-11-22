package com.team8.notificationinsight.platform.access

import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.contract.NotificationCapturePort
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** In-memory SDK objects only: no device notification posting, access changes, or real accounts. */
@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class AndroidNotificationEventAdapterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val pkg = "synthetic.external"

    private class Text(var value: String, val onRead: () -> Unit = {}) : CharSequence {
        var reads = 0
        override val length get() = value.length
        override fun get(index: Int) = value[index]
        override fun subSequence(startIndex: Int, endIndex: Int) = value.subSequence(startIndex, endIndex)
        override fun toString(): String { reads++; onRead(); return value }
    }

    private class Port : NotificationCapturePort {
        var allowed = true
        var permits = 0
        var beforePermit: () -> Unit = {}
        var receipt: CaptureReceipt = CaptureReceipt.Accepted(7)
        val posted = mutableListOf<PostedObservation>()
        val removed = mutableListOf<RemovedObservation>()
        val order = mutableListOf<String>()
        private var issued: CapturePermit? = null
        override fun listenerConnectionChanged(connected: Boolean) = Unit
        override fun tryAcquirePermit(packageName: String): CapturePermit? {
            permits++
            beforePermit()
            if (!allowed) return null
            return object : CapturePermit {
                override val context = UserContext("synthetic-user", "synthetic-context")
                override val collectionSessionId = "synthetic-session"
                override val packageName = packageName
                override val appAdmissionId = "synthetic-admission"
            }.also { issued = it }
        }
        override fun offerPosted(permit: CapturePermit, observation: PostedObservation): CaptureReceipt {
            assertSame(issued, permit)
            posted += observation; order += "posted"
            return receipt
        }
        override fun offerRemoved(permit: CapturePermit, observation: RemovedObservation): CaptureReceipt {
            assertSame(issued, permit)
            removed += observation; order += "removed"
            return receipt
        }
    }

    private inner class Fixture(bind: Boolean = true) {
        val source = ListenerConnectionState()
        val owner = Any()
        val port = Port()
        var clockReads = 0
        var labelReads = 0
        var label: () -> String? = { "Synthetic app" }
        var mono: () -> Long? = { 200L }
        init { source.onConnected(owner); if (bind) source.bindCapture(port) }
        val adapter = AndroidNotificationEventAdapter(
            context, source, owner,
            epochMillis = { clockReads++; 1_000L },
            monotonicMillis = { mono() },
            labelForPackage = { labelReads++; label() },
        )
    }

    private fun sbn(title: CharSequence? = null, body: CharSequence? = null, packageName: String = pkg,
                    category: String? = null, flags: Int = 0, bigText: CharSequence? = null): StatusBarNotification {
        val notification = Notification().apply {
            extras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, title)
                putCharSequence(Notification.EXTRA_TEXT, body)
                putCharSequence(Notification.EXTRA_BIG_TEXT, bigText)
            }
            this.category = category
            this.flags = flags
            `when` = 25L
        }
        return StatusBarNotification(packageName, packageName, 9, "synthetic-tag", Process.myUid(),
            0, 0, notification, Process.myUserHandle(), 50L)
    }

    @Test fun unboundOrNullCallbacksNeverReadPayloadOrClocks() {
        val f = Fixture(bind = false)
        val title = Text("Synthetic title")
        assertNull(f.adapter.onPosted(sbn(title)))
        assertNull(f.adapter.onRemoved(sbn(title), 2))
        assertNull(f.adapter.onPosted(null))
        assertNull(f.adapter.onRemoved(null, 2))
        assertEquals(0, title.reads)
        assertEquals(0, f.clockReads)
        assertEquals(0, f.port.permits)
        assertEquals(0, f.labelReads)
    }

    @Test fun deniedPermitAndOwnAppNeverReadTextOrLabel() {
        val f = Fixture()
        f.port.allowed = false
        val title = Text("Synthetic title")
        val body = Text("Synthetic body")
        assertNull(f.adapter.onPosted(sbn(title, body)))
        assertNull(f.adapter.onRemoved(sbn(title, body), 2))
        assertEquals(2, f.port.permits)
        assertNull(f.adapter.onPosted(sbn(title, body, context.packageName)))
        assertEquals(2, f.port.permits)
        assertEquals(0, title.reads + body.reads + f.labelReads)
        assertTrue(f.port.order.isEmpty())
    }

    @Test fun postedCopiesImmutableTextAndUsesCallbackClocksAndRawMetadata() {
        val f = Fixture()
        val title = Text("Synthetic title")
        val body = Text("Synthetic body")
        val event = sbn(title, body, category = "vendor-unknown",
            flags = Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT)
        assertEquals(CaptureReceipt.Accepted(7), f.adapter.onPosted(event))
        title.value = "Changed later"; body.value = "Changed later"
        val copied = f.port.posted.single()
        assertEquals("Synthetic title", copied.title)
        assertEquals("Synthetic body", copied.body)
        assertEquals("Synthetic app", copied.appLabel)
        assertEquals(event.key, copied.systemKey)
        assertEquals(pkg, copied.packageName)
        assertEquals("vendor-unknown", copied.category)
        assertTrue(copied.isGroupSummary && copied.isOngoing)
        assertEquals(1_000L, copied.observedAt)
        assertEquals(200L, copied.monotonicMillis)
        assertEquals(1, title.reads)
        assertEquals(1, body.reads)
    }

    @Test fun absentFieldsRemainNullAndBigTextDoesNotSubstituteForBody() {
        val f = Fixture()
        f.label = { null }
        f.mono = { -1L }
        val bigText = Text("Synthetic expanded content")
        f.adapter.onPosted(sbn(bigText = bigText))
        val copied = f.port.posted.single()
        assertNull(copied.title); assertNull(copied.body); assertNull(copied.appLabel)
        assertNull(copied.category)
        assertNull(copied.monotonicMillis)
        assertEquals(0, bigText.reads)
    }

    @Test fun bindingReplacementDuringCopyNeverDeliversOldPayloadToEitherRoot() {
        val f = Fixture()
        val replacement = Port()
        f.label = { f.source.bindCapture(replacement); "Synthetic app" }
        assertNull(f.adapter.onPosted(sbn("Synthetic title")))
        assertTrue(f.port.posted.isEmpty())
        assertTrue(replacement.posted.isEmpty())
        assertEquals(0, replacement.permits)
    }

    @Test fun disconnectDuringPermitAcquisitionPreventsPayloadCopy() {
        val f = Fixture()
        val title = Text("Synthetic title")
        f.port.beforePermit = { f.source.onDisconnected(f.owner) }
        assertNull(f.adapter.onPosted(sbn(title)))
        assertEquals(0, title.reads + f.labelReads)
        assertTrue(f.port.order.isEmpty())
    }

    @Test fun removedUsesOnlyMatchingMetadataAndPreservesUnknownReason() {
        val f = Fixture()
        val title = Text("Synthetic title") { error("Removal must not copy text") }
        f.label = { error("Removal must not resolve a label") }
        val event = sbn(title, title)
        assertEquals(CaptureReceipt.Accepted(7), f.adapter.onRemoved(event, 98_765))
        val copied = f.port.removed.single()
        assertEquals(event.key, copied.systemKey)
        assertEquals(pkg, copied.packageName)
        assertEquals(98_765, copied.rawReason)
        assertEquals(1_000L, copied.observedAt)
        assertEquals(200L, copied.monotonicMillis)
        assertEquals(0, title.reads + f.labelReads)
    }

    @Test fun optionalReadFailuresRemainNullWithoutInventedContentOrTime() {
        val f = Fixture()
        f.label = { throw SecurityException("Synthetic denial") }
        f.mono = { throw IllegalStateException("Synthetic clock failure") }
        val title = Text("Synthetic title") { throw IllegalArgumentException("Synthetic text failure") }
        f.adapter.onPosted(sbn(title, "Synthetic body"))
        val copied = f.port.posted.single()
        assertNull(copied.title); assertNull(copied.appLabel); assertNull(copied.monotonicMillis)
        assertEquals("Synthetic body", copied.body)
    }

    @Test fun receiptsAreNotRetriedAndSequentialCallbacksKeepAdmissionOrder() {
        val f = Fixture()
        f.port.receipt = CaptureReceipt.Failed(AppError(AppCode.WRITE_FAILED, true))
        val event = sbn("Synthetic title")
        assertEquals(f.port.receipt, f.adapter.onPosted(event))
        f.adapter.onRemoved(event, 2)
        f.adapter.onPosted(event)
        assertEquals(listOf("posted", "removed", "posted"), f.port.order)
        assertEquals(3, f.port.permits)
    }

    @Test fun cancellationIsNotConvertedIntoAnOptionalField() {
        val f = Fixture()
        f.label = { throw CancellationException("Synthetic cancellation") }
        try {
            f.adapter.onPosted(sbn("Synthetic title"))
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertTrue(f.port.order.isEmpty())
        }
    }
}
