package com.team8.notificationinsight

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.team8.notificationinsight.app.CollectionAppEntry
import com.team8.notificationinsight.ui.theme.NotificationInsightTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NotificationInsightTheme { CollectionAppEntry() }
        }
    }
}
