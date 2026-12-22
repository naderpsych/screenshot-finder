package com.nader.screenfinder

import androidx.compose.ui.test.*
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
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

    @Test fun zoomAndInformation() {
        compose.runOnUiThread {
            compose.activity.setContent {
                var zoom by remember { mutableStateOf(Zoom()) }
                var info by remember { mutableStateOf(false) }
                PhotoViewer(-1L,zoom,{ zoom=it },{ info=true },Modifier.fillMaxSize())
                if (info) PhotoInfo(-1L,emptyList()) { info=false }
            }
        }
        compose.onNodeWithText("הגדל").performClick()
        compose.onNodeWithText("איפוס").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("צילום מסך").performTouchInput { doubleClick() }
        compose.onNodeWithText("איפוס").assertIsDisplayed()
        compose.onNodeWithText("מידע").performClick()
        compose.onNodeWithText("מידע על הצילום").assertIsDisplayed()
        compose.onNodeWithText("סגור").performClick()
        compose.onNodeWithText("איפוס").assertIsDisplayed()
    }
}
