package com.monkopedia.healthdisconnect

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.monkopedia.healthdisconnect.ui.theme.HealthDisconnectTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PR #155 review (issue #94): returning to the screen must re-check the grant, even when the user
 * was away for less than the view model's stop timeout and the upstream never stopped. Otherwise a
 * grant changed in Health Connect's settings stays hidden until the next 30 s poll.
 */
@RunWith(AndroidJUnit4::class)
class PermissionsResumeRecheckTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val checks = AtomicInteger(0)
    @Volatile private var granted: Set<String> = emptySet()
    private lateinit var permissionsViewModel: PermissionsViewModel
    private val healthDataModel = mockk<HealthDataModel>(relaxed = true)

    @Before
    fun setUp() {
        val permissionController = mockk<PermissionController>()
        val client = mockk<HealthConnectClient>(relaxed = true)
        every { client.permissionController } returns permissionController
        coEvery { permissionController.getGrantedPermissions() } coAnswers {
            checks.incrementAndGet()
            granted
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
    fun resume_afterGrantChangedElsewhere_showsTheNewAnswerWithoutWaitingForThePoll() {
        composeRule.setContent {
            HealthDisconnectTheme(dynamicColor = false) {
                PermissionsGatedRoot(
                    permittedContent = { Text(PERMITTED_TEXT) },
                    permissionsViewModel = permissionsViewModel,
                    healthDataModel = healthDataModel
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { checks.get() >= 1 }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.permissions_grant)).assertIsDisplayed()

        // The user leaves for Health Connect's settings, grants, and comes back at once. Pausing
        // keeps the screen STARTED, so the upstream stays subscribed and the poll is not due.
        val checksBeforeResume = checks.get()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        granted = PermissionsViewModel.PERMISSIONS
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 2_000) { checks.get() > checksBeforeResume }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(PERMITTED_TEXT).assertIsDisplayed()
    }

    private companion object {
        const val PERMITTED_TEXT = "Permitted content"
    }
}
