package com.team8.notificationinsight.data.analysis

import android.util.JsonWriter
import com.team8.notificationinsight.core.model.AnalysisReasons
import com.team8.notificationinsight.data.records.AnalysisReasonsReader
import com.team8.notificationinsight.data.records.RecordDataException
import java.io.StringWriter

internal object AnalysisReasonsWriter {
    fun encode(reasons: AnalysisReasons): String {
        val text = StringWriter()
        JsonWriter(text).use { writer ->
            writer.beginObject().name("formatVersion").value(reasons.formatVersion.toLong())
            writer.name("baseScore").value(reasons.baseScore.toLong())
            writer.name("scoring").beginObject()
            writer.name("keywordPoints").value(reasons.scoring.keywordPoints.toLong())
            writer.name("appPoints").value(reasons.scoring.appPoints.toLong())
            writer.name("categoryPoints").value(reasons.scoring.categoryPoints.toLong()).endObject()
            writer.name("appContribution").value(reasons.appContribution.toLong())
            writer.name("increaseContribution").value(reasons.increaseContribution.toLong())
            writer.name("decreaseContribution").value(reasons.decreaseContribution.toLong())
            writer.name("categoryContribution").value(reasons.categoryContribution.toLong())
            writer.name("category")
            if (reasons.category == null) writer.nullValue() else writer.value(reasons.category)
            writer.name("matchedKeywords").beginArray()
            reasons.matchedKeywords.forEach { keyword ->
                writer.beginObject().name("keywordId").value(keyword.keywordId)
                writer.name("phrase").value(keyword.phrase)
                writer.name("direction").value(keyword.direction.name).endObject()
            }
            writer.endArray().name("exceptionReasons").beginArray()
            reasons.exceptionReasons.sortedBy { it.ordinal }.forEach { writer.value(it.name) }
            writer.endArray().endObject()
        }
        return text.toString().also { if (AnalysisReasonsReader.decode(it) != reasons) throw RecordDataException() }
    }
}
