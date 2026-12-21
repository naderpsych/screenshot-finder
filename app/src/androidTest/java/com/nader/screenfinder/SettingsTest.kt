package com.nader.screenfinder

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test

class SettingsTest {
    @get:Rule(order = 0)
    val permission = GrantPermissionRule.grant(com.nader.screenfinder.scan.ScanWorker.perm)
    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test fun openAndCloseSettings() {
        compose.onNodeWithContentDescription("הגדרות").assertIsDisplayed().performClick()
        compose.onNodeWithText("בדוק עדכונים").assertIsDisplayed()
        compose.onNodeWithText("Screenote Fast · גרסה ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
        compose.onNodeWithText("אודות האפליקציה").performClick()
        compose.onNodeWithText("הסתר מידע").assertIsDisplayed().performClick()
        compose.onNodeWithText("סגור").performClick()
        compose.onNodeWithText("בדוק עדכונים").assertDoesNotExist()
    }
}
