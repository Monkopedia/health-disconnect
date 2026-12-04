package com.monkopedia.healthdisconnect

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.monkopedia.healthdisconnect.ui.theme.HealthDisconnectTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PR #155 review (issue #94): a composition recreated by a configuration change must see the last
 * grant answer at once, not start again from [PermissionGrant.Unknown] and flash the checking state.
 *
 * Only the first grant check answers; every later one never returns. A screen that re-derives the
 * grant per composition would therefore sit on the checking state after recreation, while one that
 * reads the view model's retained state shows the last answer immediately.
 */
@RunWith(AndroidJUnit4::class)
class PermissionsGrantRetainedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val checks = AtomicInteger(0)
    private lateinit var permissionsViewModel: PermissionsViewModel
    private val healthDataModel = mockk<HealthDataModel>(relaxed = true)
    private var shown by mutableStateOf(true)

    @Before
    fun setUp() {
        val permissionController = mockk<PermissionController>()
        val client = mockk<HealthConnectClient>(relaxed = true)
        every { client.permissionController } returns permissionController
        coEvery { permissionController.getGrantedPermissions() } coAnswers {
            if (checks.incrementAndGet() == 1) emptySet() else awaitCancellation()
        }
        mockkObject(HealthConnectClient.Companion)
        every { HealthConnectClient.Companion.getSdkStatus(any(), any()) } returns
            HealthConnectClient.SDK_AVAILABLE
        permissionsViewModel = PermissionsViewModel(context = app, healthConnectClient = client)
    }

    @After
    fun tearDown() {
        unmockkObject(HealthConnectClient.Companion)
    }

    @Test
    fun recreatedComposition_afterNeeded_showsTheRequestWithoutChecking() {
        render()
        composeRule.onNodeWithText(app.getString(R.string.permissions_grant)).assertIsDisplayed()

        recreate()

        assertCheckingAbsent()
        composeRule.onNodeWithText(app.getString(R.string.permissions_grant)).assertIsDisplayed()
    }

    @Test
    fun recreatedComposition_afterIgnore_showsThePermittedUiWithoutChecking() {
        render()
        composeRule.onNodeWithText(app.getString(R.string.permissions_grant)).assertIsDisplayed()
        permissionsViewModel.ignorePermissions()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(PERMITTED_TEXT).assertIsDisplayed()

        recreate()

        assertCheckingAbsent()
        composeRule.onNodeWithText(PERMITTED_TEXT).assertIsDisplayed()
    }

    private fun render() {
        composeRule.setContent {
            HealthDisconnectTheme(dynamicColor = false) {
                if (shown) {
                    PermissionsGatedRoot(
                        permittedContent = { Text(PERMITTED_TEXT) },
                        permissionsViewModel = permissionsViewModel,
                        healthDataModel = healthDataModel
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { checks.get() >= 1 }
        composeRule.waitForIdle()
    }

    /** Disposes the gated root and composes a fresh one, as a configuration change does. */
    private fun recreate() {
        shown = false
        composeRule.waitForIdle()
        shown = true
        composeRule.waitForIdle()
    }

    private fun assertCheckingAbsent() {
        assertTrue(
            "A recreated composition must not fall back to the checking state",
            composeRule.onAllNodesWithTag(CHECKING_PERMISSIONS_TAG).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithText(PERMITTED_TEXT).fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithText(app.getString(R.string.permissions_grant))
                    .fetchSemanticsNodes().isNotEmpty()
        )
    }

    private companion object {
        const val PERMITTED_TEXT = "Permitted content"
    }
}
