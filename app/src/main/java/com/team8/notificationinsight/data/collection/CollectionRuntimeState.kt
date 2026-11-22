package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.*
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Coordinator composition: reconcile grants before publishing state, under its one admission gate. */
internal class CollectionRuntimeState(
    private val admissionLock: Any,
    private val ownPackageName: String,
    private val authenticatedContext: () -> UserContext?,
    private val queueAvailable: () -> Boolean,
) {
    private class Permit(
        val issuer: Any,
        override val context: UserContext,
        override val collectionSessionId: String,
        override val packageName: String,
        override val appAdmissionId: String = UUID.randomUUID().toString(),
    ) : CapturePermit {
        override fun toString(): String = "CapturePermit(REDACTED)"
    }

    private class Session(val context: UserContext, val id: String = UUID.randomUUID().toString()) {
        val grants = mutableMapOf<String, Permit>()
        val posts = mutableMapOf<Pair<String, String>, PostedConnection>()
        val suppressed = mutableSetOf<Pair<String, String>>()
    }

    private val issuer = Any()
    private var session: Session? = null
    private val published = MutableStateFlow(CollectionSnapshot())
    val state: StateFlow<CollectionSnapshot> = published.asStateFlow()
    private val observed = MutableStateFlow<CurrentObservationState?>(null)
    val observations = observed.asStateFlow()
    private var observationRevision = 0L

    var value: CollectionSnapshot
        get() = published.value
        set(snapshot) {
            requireGate()
            val context = snapshot.context
            val settings = (snapshot.settings as? LoadState.Content)?.value
            val selected = settings?.selectedPackages.orEmpty().filterTo(mutableSetOf()) {
                it.isNotBlank() && it != ownPackageName
            }
            val eligible = context != null && authenticatedContext() == context &&
                snapshot.initialization == InitializationState.READY && settings?.collectionRequested == true &&
                snapshot.permissionGranted && snapshot.listenerConnected && snapshot.effectiveDesired &&
                snapshot.storageBlock == null && snapshot.environmentError == null && selected.isNotEmpty() && queueAvailable()
            if (!eligible) {
                session = null
            } else {
                val current = session?.takeIf { it.context == context } ?: Session(checkNotNull(context)).also { session = it }
                current.grants.keys.retainAll(selected)
                current.posts.keys.removeAll { it.first !in selected }
                current.suppressed.removeAll { it.first !in selected }
                for (pkg in selected) {
                    current.grants.getOrPut(pkg) { Permit(issuer, current.context, current.id, pkg) }
                }
            }
            // A caller-supplied session ID is never authority. State and grants change together.
            published.value = snapshot.copy(activeSessionId = session?.id)
            publishObservation()
        }

    fun tryAcquirePermit(packageName: String): CapturePermit? {
        requireGate()
        value = value // Recheck authentication and worker state even without a root callback.
        return session?.grants?.get(packageName)
    }

    /** Null means valid at this admission instant, never queue reservation or storage success. */
    fun validatePermit(permit: CapturePermit, packageName: String, refresh: Boolean = true): CaptureIgnoreReason? {
        requireGate()
        if (refresh) value = value
        // Never evaluate getters on an untrusted implementation of the public interface.
        val issued = permit as? Permit ?: return CaptureIgnoreReason.STALE_PERMIT
        if (issued.issuer !== issuer || issued.packageName != packageName) return CaptureIgnoreReason.STALE_PERMIT
        val current = session ?: return CaptureIgnoreReason.STOPPED
        if (issued.context != current.context || issued.collectionSessionId != current.id) return CaptureIgnoreReason.STALE_PERMIT
        val grant = current.grants[packageName] ?: return CaptureIgnoreReason.UNSELECTED
        if (grant !== issued) return CaptureIgnoreReason.STALE_PERMIT
        return null
    }

    private fun requireGate() { check(Thread.holdsLock(admissionLock)) }

    fun findPostedConnection(packageName: String, systemKey: String): PostedConnection? {
        requireGate()
        return session?.posts?.get(packageName to systemKey)
    }

    fun registerPostedConnection(packageName: String, systemKey: String, connection: PostedConnection) {
        requireGate()
        checkNotNull(session).posts[packageName to systemKey] = connection
        publishObservation()
    }

    fun closePostedConnection(packageName: String, systemKey: String, expected: PostedConnection) {
        requireGate()
        val posts = session?.posts ?: return
        val key = packageName to systemKey
        if (posts[key] === expected) posts.remove(key)
        publishObservation()
    }

    fun suppressForDeletion(recordId: String?) {
        requireGate()
        val current = session ?: return
        val keys = current.posts.filterValues { recordId == null || it.recordId == recordId }.keys.toList()
        current.suppressed.addAll(keys)
        keys.forEach { current.posts.remove(it) }
        publishObservation()
    }

    fun isSuppressed(packageName: String, systemKey: String): Boolean {
        requireGate()
        return session?.suppressed?.contains(packageName to systemKey) == true
    }

    fun releaseSuppression(packageName: String, systemKey: String): Boolean {
        requireGate()
        return session?.suppressed?.remove(packageName to systemKey) == true
    }

    private fun publishObservation() {
        requireGate()
        val context = value.context
        if (context == null || authenticatedContext() != context) { observed.value = null; return }
        val token = ObservationToken(context.contextId, session?.id, observationRevision)
        val records = session?.posts.orEmpty().map { (key, connection) ->
            ActiveRecordObservation(RecordRef(context.ownerUid, connection.recordId), key.second, connection.firstMonotonicMillis, token)
        }.sortedBy { it.ref.recordId }
        val previous = observed.value
        if (previous?.token == token && previous.activeRecords == records) return
        observationRevision = Math.addExact(observationRevision, 1)
        val next = token.copy(observationRevision = observationRevision)
        observed.value = CurrentObservationState(next, records.map { it.copy(token = next) })
    }
}
