package com.team8.notificationinsight.data.collection

import android.content.Context
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One instance per Application runtime; the mutex does not provide cross-process locking. */
internal class AtomicFileResumeGuardStore(
    private val directory: () -> File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val atomicFileFactory: (File) -> AtomicFile = ::AtomicFile,
) : ResumeGuardStore {
    constructor(context: Context) : this(applicationDirectory(context.applicationContext))

    private val mutex = Mutex()

    override suspend fun read(ownerUid: String): ResumeGuardRead = withContext(ioDispatcher) {
        mutex.withLock {
            if (ownerUid.isBlank()) return@withLock ResumeGuardRead.Failed(invalidInput())
            try {
                currentCoroutineContext().ensureActive()
                val file = guardFile(ownerUid)
                val result = readRecord(atomicFileFactory(file), file, ownerUid)
                currentCoroutineContext().ensureActive()
                result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ResumeGuardRead.Failed(AppError(AppCode.READ_FAILED, true))
            }
        }
    }

    override suspend fun writeIfCurrent(
        record: ResumeGuardRecord,
        isCurrent: () -> Boolean,
    ): ResumeGuardWrite = withContext(ioDispatcher) {
        mutex.withLock {
            var atomic: AtomicFile? = null
            var pending: FileOutputStream? = null
            try {
                currentCoroutineContext().ensureActive()
                if (!isCurrent()) return@withLock ResumeGuardWrite.Superseded
                val bytes = encode(record) ?: return@withLock ResumeGuardWrite.Failed(invalidInput())
                val file = guardFile(record.ownerUid)
                val parent = checkNotNull(file.parentFile)
                if ((!parent.isDirectory && !parent.mkdirs()) || !parent.isDirectory) throw IOException()
                atomic = atomicFileFactory(file)
                if (!isCurrent()) return@withLock ResumeGuardWrite.Superseded
                val stream = atomic.startWrite()
                pending = stream
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
                currentCoroutineContext().ensureActive()
                if (!isCurrent()) return@withLock ResumeGuardWrite.Superseded
                atomic.finishWrite(stream)
                pending = null // finishWrite owns closing the stream.
                val persisted = readRecord(atomic, file, record.ownerUid)
                currentCoroutineContext().ensureActive()
                if (!isCurrent()) return@withLock ResumeGuardWrite.Superseded
                if (persisted == ResumeGuardRead.Found(record)) ResumeGuardWrite.Confirmed
                else ResumeGuardWrite.Failed(writeFailed())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ResumeGuardWrite.Failed(writeFailed())
            } finally {
                // No raw exception/path/UID is exposed. Cleanup is not proof that a commit did not occur.
                pending?.let { stream -> runCatching { atomic?.failWrite(stream) } }
            }
        }
    }

    private fun guardFile(ownerUid: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(ownerUid.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(directory(), "$hash.json")
    }

    private fun readRecord(atomic: AtomicFile, file: File, ownerUid: String): ResumeGuardRead {
        val input = try {
            atomic.openRead()
        } catch (missing: FileNotFoundException) {
            // FileNotFoundException also means permission errors or a directory in place of a file.
            if (isAbsent(file) && isAbsent(File(file.path + ".bak"))) return ResumeGuardRead.Missing
            throw missing
        }
        val bytes = input.use {
            val buffer = ByteArray(MAX_BYTES + 1)
            var size = 0
            while (size < buffer.size) {
                val count = it.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
            if (size > MAX_BYTES) return ResumeGuardRead.Invalid
            buffer.copyOf(size)
        }
        return decode(bytes, ownerUid)?.let(ResumeGuardRead::Found) ?: ResumeGuardRead.Invalid
    }

    private fun isAbsent(file: File): Boolean = try {
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        false
    } catch (_: NoSuchFileException) {
        true
    }

    private fun encode(record: ResumeGuardRecord): ByteArray? {
        if (!record.isValid() || record.ownerUid.length > MAX_BYTES || record.operationId.length > MAX_BYTES) return null
        return try {
            val text = StringWriter().also { output ->
                JsonWriter(output).use { writer ->
                    writer.beginObject()
                    writer.name("formatVersion").value(record.formatVersion.toLong())
                    writer.name("ownerUid").value(record.ownerUid)
                    writer.name("state").value(record.state.name)
                    writer.name("controlRevision")
                    if (record.controlRevision == null) writer.nullValue() else writer.value(record.controlRevision)
                    writer.name("operationId").value(record.operationId)
                    writer.endObject()
                }
            }.toString()
            val encoded = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
            if (encoded.remaining() > MAX_BYTES) null
            else ByteArray(encoded.remaining()).also { encoded.get(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun decode(bytes: ByteArray, ownerUid: String): ResumeGuardRecord? = try {
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        JsonReader(StringReader(text)).use { reader ->
            reader.isLenient = false
            reader.beginObject()
            val seen = mutableSetOf<String>()
            var version: Long? = null
            var storedUid: String? = null
            var state: ResumeGuardState? = null
            var revision: Long? = null
            var operation: String? = null
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (!seen.add(name)) return null
                when (name) {
                    "formatVersion" -> version = readInteger(reader) ?: return null
                    "ownerUid" -> storedUid = readString(reader) ?: return null
                    "state" -> state = ResumeGuardState.valueOf(readString(reader) ?: return null)
                    "controlRevision" -> if (reader.peek() == JsonToken.NULL) reader.nextNull()
                        else revision = readInteger(reader) ?: return null
                    "operationId" -> operation = readString(reader) ?: return null
                    else -> return null
                }
            }
            reader.endObject()
            if (reader.peek() != JsonToken.END_DOCUMENT || seen != FIELDS || version != 1L || storedUid != ownerUid) return null
            val record = ResumeGuardRecord(1, storedUid, state ?: return null, revision, operation ?: return null)
            record.takeIf { it.isValid() }
        }
    } catch (_: Exception) {
        null
    }

    private fun readString(reader: JsonReader): String? =
        if (reader.peek() == JsonToken.STRING) reader.nextString() else null

    private fun readInteger(reader: JsonReader): Long? {
        if (reader.peek() != JsonToken.NUMBER) return null
        val raw = reader.nextString()
        return if (INTEGER.matches(raw)) raw.toLongOrNull() else null
    }

    private companion object {
        const val MAX_BYTES = 8192
        val INTEGER = Regex("0|[1-9][0-9]*")
        val FIELDS = setOf("formatVersion", "ownerUid", "state", "controlRevision", "operationId")
        fun invalidInput() = AppError(AppCode.INVALID_INPUT, false)
        fun writeFailed() = AppError(AppCode.WRITE_FAILED, true)
        fun applicationDirectory(app: Context): () -> File = { File(app.noBackupFilesDir, "collection_resume") }
    }
}
