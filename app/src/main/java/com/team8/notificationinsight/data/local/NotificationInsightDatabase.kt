package com.team8.notificationinsight.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.team8.notificationinsight.data.local.converter.DbEnumConverters
import com.team8.notificationinsight.data.local.dao.NotificationProjectionDao
import com.team8.notificationinsight.data.local.dao.NotificationWriteDao
import com.team8.notificationinsight.data.local.dao.PreferencesDao
import com.team8.notificationinsight.data.local.dao.RulesDao
import com.team8.notificationinsight.data.local.dao.AnalysisDao
import com.team8.notificationinsight.data.local.entity.AppImportanceEntity
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.KeywordRuleEntity
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.local.view.NotificationProjection

@Database(
    entities = [
        UserPreferencesEntity::class,
        AppPreferencesEntity::class,
        AppImportanceEntity::class,
        KeywordRuleEntity::class,
        NotificationRecordEntity::class,
    ],
    views = [NotificationProjection::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(DbEnumConverters::class)
internal abstract class NotificationInsightDatabase : RoomDatabase() {
    abstract fun notificationProjectionDao(): NotificationProjectionDao
    abstract fun notificationWriteDao(): NotificationWriteDao
    abstract fun preferencesDao(): PreferencesDao
    abstract fun rulesDao(): RulesDao
    abstract fun analysisDao(): AnalysisDao
    abstract fun summaryReadDao(): com.team8.notificationinsight.data.local.dao.SummaryReadDao

    companion object {
        const val FILE_NAME = "notification_insight.db"
    }
}
