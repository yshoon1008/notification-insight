package com.team8.notificationinsight.data.collection

import android.content.Context
import android.content.ContextWrapper
import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AtomicFileResumeGuardStoreTest {
    private lateinit var app: Context
    private lateinit var directory: File
    private val uid = "synthetic/owner-a"

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        directory = File(app.noBackupFilesDir, "resume-guard-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
    }

    @After fun cleanUp() {
        check(directory.canonicalFile.parentFile == app.noBackupFilesDir.canonicalFile)
        check(directory.name.startsWith("resume-guard-test-"))
        directory.deleteRecursively()
    }

    private fun store(factory: (File) -> AtomicFile = ::AtomicFile) =
        AtomicFileResumeGuardStore({ directory }, atomicFileFactory = factory)

    private fun allow(operation: String = "allow-1", owner: String = uid) =
        ResumeGuardRecord(1, owner, ResumeGuardState.ALLOW, 7, operation)

    private fun block(operation: String = "block-1") =
        ResumeGuardRecord(1, uid, ResumeGuardState.BLOCK, null, operation)

    private fun file(owner: String = uid, parent: File = directory): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(parent, "$hash.json")
    }

    private fun json(owner: String = uid) =
        """{"formatVersion":1,"ownerUid":"$owner","state":"ALLOW","controlRevision":7,"operationId":"allow-1"}"""

    @Test fun missingRecordDoesNotCreateAnAllowOrDirectory() = runBlocking {
        val absent = File(directory, "absent")
        assertEquals(ResumeGuardRead.Missing, AtomicFileResumeGuardStore({ absent }).read(uid))
        assertFalse(absent.exists())
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun allowIsConfirmedAndSurvivesStoreRecreation() = runBlocking {
        assertEquals(ResumeGuardWrite.Confirmed, store().writeIfCurrent(allow()) { true })
        assertEquals(ResumeGuardRead.Found(allow()), store().read(uid))
        assertEquals(file().name, directory.listFiles()!!.single().name)
        assertTrue(file().name.matches(Regex("[0-9a-f]{64}\\.json")))
    }

    @Test fun contextConstructorUsesTheApplicationNoBackupDirectory() = runBlocking {
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = directory
        }
        val storage = AtomicFileResumeGuardStore(isolated)
        assertEquals(ResumeGuardWrite.Confirmed, storage.writeIfCurrent(allow()) { true })
        assertTrue(file(parent = File(directory, "collection_resume")).isFile)
    }

    @Test fun latestBlockReplacesAllowAndRejectsOldAllow() = runBlocking {
        val storage = store()
        storage.writeIfCurrent(allow()) { true }
        assertEquals(ResumeGuardWrite.Confirmed, storage.writeIfCurrent(block()) { true })
        assertEquals(ResumeGuardWrite.Superseded, storage.writeIfCurrent(allow("old")) { false })
        assertEquals(ResumeGuardRead.Found(block()), storage.read(uid))
    }

    @Test fun accountsUseSeparateFilesAndNeverSubstituteTheStoredOwner() = runBlocking {
        val storage = store()
        storage.writeIfCurrent(allow()) { true }
        assertEquals(ResumeGuardRead.Missing, storage.read("synthetic-b"))
        val other = allow(owner = "synthetic-b")
        storage.writeIfCurrent(other) { true }
        assertEquals(ResumeGuardRead.Found(allow()), storage.read(uid))
        assertEquals(ResumeGuardRead.Found(other), storage.read("synthetic-b"))
        file().writeText(json("wrong-owner"))
        assertEquals(ResumeGuardRead.Invalid, storage.read(uid))
    }

    @Test fun malformedUnsupportedAndOversizedRecordsAreInvalid() = runBlocking {
        val valid = json()
        val cases = listOf(
            "", "{", "[]", "$valid {}", valid.dropLast(1),
            valid.replace("\"formatVersion\":1", "\"formatVersion\":2"),
            valid.replace("\"formatVersion\":1", "\"formatVersion\":\"1\""),
            valid.replace("\"formatVersion\":1", "\"formatVersion\":1.0"),
            valid.replace("\"controlRevision\":7", "\"controlRevision\":-1"),
            valid.replace("\"controlRevision\":7", "\"controlRevision\":7.5"),
            valid.replace("\"controlRevision\":7", "\"controlRevision\":1e2"),
            valid.replace("\"controlRevision\":7", "\"controlRevision\":9223372036854775808"),
            valid.replace("\"controlRevision\":7", "\"controlRevision\":null"),
            valid.replace("ALLOW", "BLOCK"), valid.replace("ALLOW", "unknown"),
            valid.replace("\"operationId\":\"allow-1\"", "\"operationId\":\" \""),
            valid.replace(",\"operationId\":\"allow-1\"", ""),
            valid.replace("{", "{\"state\":\"BLOCK\","),
            valid.dropLast(1) + ",\"extra\":true}",
            valid.replace('"', '\''), "/* comment */$valid", " ".repeat(8193)
        )
        for ((index, text) in cases.withIndex()) {
            file().writeText(text)
            assertEquals("invalid fixture $index", ResumeGuardRead.Invalid, store().read(uid))
        }
        file().writeBytes(byteArrayOf(0xc3.toByte(), 0x28))
        assertEquals(ResumeGuardRead.Invalid, store().read(uid))
    }

    @Test fun corruptRecordCanBeReplacedByAnExplicitValidWrite() = runBlocking {
        file().writeText("truncated")
        val storage = store()
        assertEquals(ResumeGuardRead.Invalid, storage.read(uid))
        assertEquals(ResumeGuardWrite.Confirmed, storage.writeIfCurrent(allow()) { true })
        assertEquals(ResumeGuardRead.Found(allow()), storage.read(uid))
    }

    @Test fun invalidOutgoingRecordsDoNotChangeThePreviousBlock() = runBlocking {
        val storage = store()
        storage.writeIfCurrent(block()) { true }
        for (invalid in listOf(
            allow().copy(formatVersion = 2), allow().copy(controlRevision = -1),
            allow().copy(controlRevision = null), block().copy(controlRevision = 0),
            allow().copy(ownerUid = " "), allow().copy(operationId = ""),
            allow().copy(operationId = "x".repeat(8193))
        )) {
            assertEquals(ResumeGuardWrite.Failed(AppError(AppCode.INVALID_INPUT, false)),
                storage.writeIfCurrent(invalid) { true })
        }
        assertEquals(ResumeGuardRead.Found(block()), storage.read(uid))
        assertEquals(ResumeGuardRead.Failed(AppError(AppCode.INVALID_INPUT, false)), storage.read(""))
    }

    @Test fun supersededBeforeIoDoesNotTouchTheFilesystem() = runBlocking {
        val storage = store { error("Superseded requests must not create AtomicFile") }
        assertEquals(ResumeGuardWrite.Superseded, storage.writeIfCurrent(allow()) { false })
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun requestSupersededDuringWritingDoesNotCommit() = runBlocking {
        store().writeIfCurrent(block()) { true }
        val current = AtomicBoolean(true)
        val storage = store { path -> object : AtomicFile(path) {
            override fun startWrite(): FileOutputStream = super.startWrite().also { current.set(false) }
        } }
        assertEquals(ResumeGuardWrite.Superseded, storage.writeIfCurrent(allow()) { current.get() })
        assertEquals(ResumeGuardRead.Found(block()), store().read(uid))
    }

    @Test fun supersededAfterCommitIsNotConfirmedAndDoesNotPromiseRollback() = runBlocking {
        val current = AtomicBoolean(true)
        val storage = store { path -> object : AtomicFile(path) {
            override fun finishWrite(stream: FileOutputStream) {
                super.finishWrite(stream)
                current.set(false)
            }
        } }
        assertEquals(ResumeGuardWrite.Superseded, storage.writeIfCurrent(allow()) { current.get() })
        assertEquals(ResumeGuardRead.Found(allow()), store().read(uid))
        assertEquals(ResumeGuardWrite.Confirmed, store().writeIfCurrent(block()) { true })
        assertEquals(ResumeGuardWrite.Superseded, storage.writeIfCurrent(allow("old")) { false })
        assertEquals(ResumeGuardRead.Found(block()), store().read(uid))
    }

    @Test fun readAndWriteExceptionsReturnOnlySafeErrors() = runBlocking {
        file().writeText(json())
        val broken = store { path -> object : AtomicFile(path) {
            override fun openRead(): FileInputStream = throw IOException("synthetic private path")
            override fun startWrite(): FileOutputStream = throw IOException("synthetic private path")
        } }
        assertEquals(ResumeGuardRead.Failed(AppError(AppCode.READ_FAILED, true)), broken.read(uid))
        assertEquals(ResumeGuardWrite.Failed(AppError(AppCode.WRITE_FAILED, true)),
            broken.writeIfCurrent(block()) { true })
        assertEquals(ResumeGuardRead.Found(allow()), store().read(uid))
    }

    @Test fun uncommittedFinishCannotConfirmAnOlderOperationWithTheSameValues() = runBlocking {
        store().writeIfCurrent(allow("old-operation")) { true }
        val broken = store { path -> object : AtomicFile(path) {
            override fun finishWrite(stream: FileOutputStream) = super.failWrite(stream)
        } }
        assertEquals(ResumeGuardWrite.Failed(AppError(AppCode.WRITE_FAILED, true)),
            broken.writeIfCurrent(allow("new-operation")) { true })
        assertEquals(ResumeGuardRead.Found(allow("old-operation")), store().read(uid))
    }

    @Test fun readbackFailureDoesNotConfirmEvenWhenTheWriteReachedDisk() = runBlocking {
        var committed = false
        val broken = store { path -> object : AtomicFile(path) {
            override fun finishWrite(stream: FileOutputStream) {
                super.finishWrite(stream)
                committed = true
            }
            override fun openRead(): FileInputStream {
                if (committed) throw IOException("synthetic readback failure")
                return super.openRead()
            }
        } }
        assertEquals(ResumeGuardWrite.Failed(AppError(AppCode.WRITE_FAILED, true)),
            broken.writeIfCurrent(allow()) { true })
        assertEquals(ResumeGuardRead.Found(allow()), store().read(uid))
    }

    @Test fun legacyBackupIsRecoveredThroughAtomicFileAndOrphanNewDoesNotAllowResume() = runBlocking {
        File(file().path + ".bak").writeText(json())
        assertEquals(ResumeGuardRead.Found(allow()), store().read(uid))
        val other = "synthetic-other"
        File(file(other).path + ".new").writeText(json(other))
        assertEquals(ResumeGuardRead.Missing, store().read(other))
    }

    @Test fun fileInsteadOfDirectoryIsAnIoFailureRatherThanMissing() = runBlocking {
        val invalidDirectory = File(directory, "not-a-directory").also { it.writeText("fixture") }
        val storage = AtomicFileResumeGuardStore({ invalidDirectory })
        assertEquals(ResumeGuardRead.Failed(AppError(AppCode.READ_FAILED, true)), storage.read(uid))
        assertEquals(ResumeGuardWrite.Failed(AppError(AppCode.WRITE_FAILED, true)),
            storage.writeIfCurrent(allow()) { true })
    }

    @Test fun readsAndWritesWaitForTheSameMutex() = runBlocking {
        withTimeout(10_000) {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val starts = AtomicInteger()
            val storage = store { path -> object : AtomicFile(path) {
                override fun startWrite(): FileOutputStream {
                    if (starts.incrementAndGet() == 1) {
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return super.startWrite()
                }
            } }
            val first = async(Dispatchers.IO) { storage.writeIfCurrent(allow()) { true } }
            try {
                check(entered.await(5, TimeUnit.SECONDS))
                val readerStarted = CompletableDeferred<Unit>()
                val writerStarted = CompletableDeferred<Unit>()
                val reader = async(Dispatchers.IO) { readerStarted.complete(Unit); storage.read(uid) }
                val writer = async(Dispatchers.IO) { writerStarted.complete(Unit); storage.writeIfCurrent(block()) { true } }
                readerStarted.await()
                writerStarted.await()
                assertNull(withTimeoutOrNull(100) { reader.await() })
                assertNull(withTimeoutOrNull(100) { writer.await() })
                assertEquals(1, starts.get())
                release.countDown()
                assertEquals(ResumeGuardWrite.Confirmed, first.await())
                assertTrue(reader.await() is ResumeGuardRead.Found)
                assertEquals(ResumeGuardWrite.Confirmed, writer.await())
                assertEquals(ResumeGuardRead.Found(block()), storage.read(uid))
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun cancellationBeforeCommitCleansThePendingWriteAndIsNotAConfirmation() = runBlocking {
        store().writeIfCurrent(block()) { true }
        lateinit var writer: Job
        val storage = store { path -> object : AtomicFile(path) {
            override fun startWrite(): FileOutputStream = super.startWrite().also { writer.cancel() }
        } }
        var confirmed = false
        writer = launch(start = CoroutineStart.LAZY) {
            storage.writeIfCurrent(allow()) { true }
            confirmed = true
        }
        writer.start()
        writer.join()
        assertTrue(writer.isCancelled)
        assertFalse(confirmed)
        assertEquals(ResumeGuardRead.Found(block()), store().read(uid))
    }
}
