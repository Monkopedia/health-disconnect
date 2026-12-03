package com.monkopedia.healthdisconnect

import android.app.Application
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.monkopedia.healthdisconnect.ui.EntriesExportModeDialog
import com.monkopedia.healthdisconnect.ui.theme.HealthDisconnectTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #129: the raw export's `Samples` column is opt-in, and the choice is remembered. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class EntriesExportIncludeSamplesTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun clearPreferences() = runBlocking {
        app.entriesExportDataStore.edit { it.clear() }
        Unit
    }

    @Test
    fun includeSamplesIsOffByDefault() = runBlocking {
        assertFalse(app.includeRawSamplesFlow().first())
    }

    @Test
    fun checkingTheBoxPersistsAndIsShownNextTime() {
        showDialog()
        composeRule.onNodeWithTag("entries_export_include_samples").assertIsOff().performClick()
        composeRule.waitForIdle()

        runBlocking { withTimeout(10_000) { app.includeRawSamplesFlow().first { it } } }
        composeRule.onNodeWithTag("entries_export_include_samples").assertIsOn()
    }

    @Test
    fun storedChoiceIsShownWhenTheDialogOpens() {
        runBlocking { app.setIncludeRawSamples(true) }

        showDialog()

        composeRule.onNodeWithTag("entries_export_include_samples").assertIsOn()
    }

    private fun showDialog() {
        composeRule.setContent {
            HealthDisconnectTheme(dynamicColor = false) {
                EntriesExportModeDialog(
                    testTagPrefix = "entries_export",
                    onDismiss = {},
                    onExportModeSelected = {}
                )
            }
        }
    }
}
