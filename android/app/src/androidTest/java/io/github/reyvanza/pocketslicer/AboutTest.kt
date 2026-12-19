package io.github.reyvanza.pocketslicer

import android.app.Application
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.crash.PocketSlicerApp
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The About screen: credit, version, licence texts, and the opt-in crash reports (off by default). */
@RunWith(AndroidJUnit4::class)
class AboutTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun creditLicenceAndCrashReports() {
        val reports = PocketSlicerApp.reports(TestModels.target.applicationContext as Application)
        reports.setEnabled(false)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("menu").performClick()
            compose.onNodeWithTag("about").performClick()
            compose.onNodeWithText("Powered by the OrcaSlicer engine 2.5.3").assertExists()
            compose.onNode(hasText("Version ${BuildConfig.VERSION_NAME}", substring = true)).assertExists()

            compose.onNodeWithTag("licence").performClick()
            compose.onNode(hasText("GNU AFFERO GENERAL PUBLIC LICENSE", substring = true)).assertExists()
            compose.onNodeWithText("‹ Back").performClick()
            compose.onNodeWithTag("notices").performClick()
            compose.onNode(hasText("OrcaSlicer 2.5.3", substring = true)).assertExists()
            compose.onNodeWithText("‹ Back").performClick()

            compose.onNodeWithTag("crashReports").performScrollTo().assertIsOff().performClick().assertIsOn()
            assertTrue(reports.enabled)
            // A crash is kept once the user has opted in.
            reports.recordCrash("test", "main", IllegalStateException("on-phone test"))
            assertTrue(reports.list().single().readText().contains("on-phone test"))
            compose.onNodeWithTag("crashReports").performClick().assertIsOff()
            assertFalse(reports.enabled)
            assertTrue(reports.list().isEmpty())
        }
    }
}
