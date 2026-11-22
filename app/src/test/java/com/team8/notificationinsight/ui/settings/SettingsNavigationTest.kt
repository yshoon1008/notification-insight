package com.team8.notificationinsight.ui.settings

import org.junit.Assert.*
import org.junit.Test

class SettingsNavigationTest {
    @Test fun menuReturnsToTheUnderlyingTab() { assertNull(settingsParent("menu", false)) }
    @Test fun directCollectionEntryReturnsToTheUnderlyingTab() { assertNull(settingsParent("collection", false)) }
    @Test fun collectionFromSettingsReturnsToTheSameMenu() { assertEquals("menu", settingsParent("collection", true)) }
    @Test fun settingChildrenIncludingDirectAppSelectionReturnToMenu() {
        for (page in listOf("app_selection", "app_importance", "scoring")) assertEquals("menu", settingsParent(page, false))
    }
}
