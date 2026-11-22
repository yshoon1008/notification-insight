package com.team8.notificationinsight.data.records

import android.util.JsonReader
import android.util.JsonToken
import com.team8.notificationinsight.core.model.*
import java.io.StringReader
import kotlinx.coroutines.CancellationException

/** Reads only the shared format v2. No fallback to empty reasons or current scoring settings. */
internal object AnalysisReasonsReader {
    fun decode(json: String): AnalysisReasons = try {
        JsonReader(StringReader(json)).use { reader ->
            reader.isLenient = false
            val root = readValue(reader, 0).objectValue()
            checkData(reader.peek() == JsonToken.END_DOCUMENT)
            root.exactKeys("formatVersion", "baseScore", "scoring", "appContribution", "increaseContribution",
                "decreaseContribution", "categoryContribution", "category", "matchedKeywords", "exceptionReasons")
            checkData(root.int("formatVersion") == 2 && root.int("baseScore") == 30)
            val settings = root.getValue("scoring").objectValue()
            settings.exactKeys("keywordPoints", "appPoints", "categoryPoints")
            val scoring = ScoringSettings(settings.int("keywordPoints"), settings.int("appPoints"), settings.int("categoryPoints"))
            checkData(scoring.isValid)
            val keywords = root.getValue("matchedKeywords").listValue().map {
                val item = it.objectValue()
                item.exactKeys("keywordId", "phrase", "direction")
                MatchedKeyword(item.string("keywordId"), item.string("phrase"), KeywordDirection.valueOf(item.string("direction")))
                    .also { keyword -> checkData(keyword.keywordId.isNotBlank() && keyword.phrase.isNotBlank()) }
            }
            checkData(keywords.map { it.keywordId }.distinct().size == keywords.size)
            val exceptions = root.getValue("exceptionReasons").listValue().map {
                AnalysisExceptionReason.valueOf(it as? String ?: throw RecordDataException())
            }
            checkData(exceptions.distinct().size == exceptions.size)
            val category = root.getValue("category")
            checkData(category == null || category is String)
            AnalysisReasons(2, 30, scoring, root.int("appContribution"), root.int("increaseContribution"),
                root.int("decreaseContribution"), category as String?, root.int("categoryContribution"), keywords, exceptions.toSet())
                .also { reasons ->
                    checkData(reasons.appContribution in setOf(-scoring.appPoints, 0, scoring.appPoints))
                    checkData(reasons.increaseContribution in setOf(0, scoring.keywordPoints))
                    checkData(reasons.decreaseContribution in setOf(0, -scoring.keywordPoints))
                    checkData(reasons.categoryContribution in setOf(-scoring.categoryPoints, 0, scoring.categoryPoints))
                }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Discard parser text/cause: it can contain stored phrases or raw content.
        throw RecordDataException()
    }

    private fun readValue(reader: JsonReader, depth: Int): Any? {
        checkData(depth <= 8) // Format v2 has a fixed shallow shape.
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                val fields = linkedMapOf<String, Any?>()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    checkData(!fields.containsKey(name))
                    fields[name] = readValue(reader, depth + 1)
                }
                reader.endObject(); fields
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                val items = mutableListOf<Any?>()
                while (reader.hasNext()) items += readValue(reader, depth + 1)
                reader.endArray(); items
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString().let {
                checkData(it.matches(Regex("-?(0|[1-9][0-9]*)")))
                it.toLongOrNull() ?: throw RecordDataException()
            }
            JsonToken.NULL -> { reader.nextNull(); null }
            else -> throw RecordDataException()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.objectValue(): Map<String, Any?> = this as? Map<String, Any?> ?: throw RecordDataException()
    private fun Any?.listValue(): List<*> = this as? List<*> ?: throw RecordDataException()
    private fun Map<String, Any?>.exactKeys(vararg keys: String) = checkData(this.keys == keys.toSet())
    private fun Map<String, Any?>.int(key: String): Int = (getValue(key) as? Long)
        ?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: throw RecordDataException()
    private fun Map<String, Any?>.string(key: String): String = getValue(key) as? String ?: throw RecordDataException()
}

internal fun checkData(condition: Boolean) { if (!condition) throw RecordDataException() }
