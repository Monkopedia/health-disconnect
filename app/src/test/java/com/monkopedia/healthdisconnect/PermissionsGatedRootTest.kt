package com.monkopedia.healthdisconnect

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.health.connect.client.HealthConnectClient
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.monkopedia.healthdisconnect.ui.theme.HealthDisconnectTheme
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Issue #94: until the grant check answers, the app must not assume it is permitted. Neither the
 * permitted UI, the permission request, nor the startup reads may run while the grant is unknown.
 */
@RunWith(AndroidJUnit4::class)
class PermissionsGatedRootTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val permissionGrant = MutableSharedFlow<PermissionGrant>(replay = 1)
    private val permissionsViewModel = mockk<PermissionsViewModel>(relaxed = true).also {
        every { it.availabilityStatus } returns HealthConnectClient.SDK_AVAILABLE
        every { it.permissionGrant } returns permissionGrant
    }
    private val healthDataModel = mockk<HealthDataModel>(relaxed = true)

    @Test
    fun unknownGrant_showsOnlyTheLoadingState() {
        render()

        composeRule.onNodeWithTag(CHECKING_PERMISSIONS_TAG).assertIsDisplayed()
        assertTextAbsent(PERMITTED_TEXT)
        assertTextAbsent(app.getString(R.string.permissions_grant))
        coVerify(exactly = 0) { healthDataModel.refreshMetricsWithData() }
    }

    @Test
    fun neededGrant_showsTheRequestWithoutEverStartingTheReads() {
        render()
        permissionGrant.tryEmit(PermissionGrant.Needed)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(app.getString(R.string.permissions_grant)).assertIsDisplayed()
        assertTextAbsent(PERMITTED_TEXT)
        assertLoadingAbsent()
        coVerify(exactly = 0) { healthDataModel.refreshMetricsWithData() }
    }

    @Test
    fun grantedGrant_showsThePermittedUiAndStartsTheReads() {
        render()
        permissionGrant.tryEmit(PermissionGrant.Granted)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(PERMITTED_TEXT).assertIsDisplayed()
        assertLoadingAbsent()
        coVerify(exactly = 1) { healthDataModel.refreshMetricsWithData() }
    }

    private fun render() {
        composeRule.setContent {
            HealthDisconnectTheme(dynamicColor = false) {
                PermissionsGatedRoot(
                    permittedContent = { Text(PERMITTED_TEXT) },
                    permissionsViewModel = permissionsViewModel,
                    healthDataModel = healthDataModel
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertTextAbsent(text: String) {
        assertTrue(
            "Expected '$text' to be absent",
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        )
    }

    private fun assertLoadingAbsent() {
        assertTrue(
            "Expected the loading state to be gone",
            composeRule.onAllNodesWithTag(CHECKING_PERMISSIONS_TAG).fetchSemanticsNodes().isEmpty()
        )
    }

    private companion object {
        const val PERMITTED_TEXT = "Permitted content"
    }
}
