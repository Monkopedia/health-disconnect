package com.monkopedia.healthdisconnect.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runComposeUiTest
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.HealthConnectClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.monkopedia.healthdisconnect.DataViewAdapterViewModel
import com.monkopedia.healthdisconnect.AppThemeMode
import com.monkopedia.healthdisconnect.AppThemeViewModel
import com.monkopedia.healthdisconnect.DefaultHealthDataAggregationEngine
import com.monkopedia.healthdisconnect.DefaultHealthRecordMeasurementExtractor
import com.monkopedia.healthdisconnect.HealthDataModel
import com.monkopedia.healthdisconnect.LazyNavigation
import com.monkopedia.healthdisconnect.LazyNavigationModel
import com.monkopedia.healthdisconnect.CheckingPermissions
import com.monkopedia.healthdisconnect.NoSdkAvailable
import com.monkopedia.healthdisconnect.PermissionsRationaleScreen
import com.monkopedia.healthdisconnect.PermissionsViewModel
import com.monkopedia.healthdisconnect.RequestPermissions
import com.monkopedia.healthdisconnect.UpdateRequired
import com.monkopedia.healthdisconnect.model.AggregationMode
import com.monkopedia.healthdisconnect.model.BucketSize
import com.monkopedia.healthdisconnect.model.ChartBackgroundStyle
import com.monkopedia.healthdisconnect.model.ChartRange
import com.monkopedia.healthdisconnect.model.ChartSettings
import com.monkopedia.healthdisconnect.model.ChartType
import com.monkopedia.healthdisconnect.model.MetricChartSettings
import com.monkopedia.healthdisconnect.model.RangeDisplay
import com.monkopedia.healthdisconnect.model.DataView
import com.monkopedia.healthdisconnect.model.DataViewInfo
import com.monkopedia.healthdisconnect.model.DataViewInfoList
import com.monkopedia.healthdisconnect.model.RecordSelection
import com.monkopedia.healthdisconnect.model.SmoothingMode
import com.monkopedia.healthdisconnect.model.TimeWindow
import com.monkopedia.healthdisconnect.model.UnitPreference
import com.monkopedia.healthdisconnect.model.ViewType
import com.monkopedia.healthdisconnect.model.YAxisMode
import com.monkopedia.healthdisconnect.ui.ChartRangeScreen
import com.monkopedia.healthdisconnect.ui.CreateViewView
import com.monkopedia.healthdisconnect.ui.DataViewView
import com.monkopedia.healthdisconnect.ui.EntriesRouteScreen
import com.monkopedia.healthdisconnect.ui.EntriesExportModeDialog
import com.monkopedia.healthdisconnect.entriesExportDataStore
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import com.monkopedia.healthdisconnect.ui.HealthDisconnectIntro
import com.monkopedia.healthdisconnect.ui.LoadingScreen
import com.monkopedia.healthdisconnect.ui.MetricOverTimeChart
import com.monkopedia.healthdisconnect.ui.LocalClock
import com.monkopedia.healthdisconnect.ui.LocalPagerCameraDistance
import com.monkopedia.healthdisconnect.ui.SettingsScreen
import com.monkopedia.healthdisconnect.ui.theme.HealthDisconnectTheme
import androidx.compose.runtime.CompositionLocalProvider
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.junit.runner.RunWith
import io.mockk.every
import io.mockk.mockk
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

abstract class BaseScreenRoborazziTest {
    protected abstract val sizeBucket: String

    private companion object {
        // Screenshot renders are frozen to this instant so both the chart's continuous time axis
        // and the "Last refreshed" header are stable run-to-run. Representative data is generated
        // relative to it (below) so charts fill the plot area instead of squishing to the edge.
        val FIXED_NOW: Instant = Instant.parse("2026-02-15T09:30:00Z")
        // UTC explicitly, not systemDefault(). A fixed instant with a FLOATING zone is what made 60
        // of the 160 baselines unreproducible off-CI: the instant was pinned, the zone was whatever
        // the machine said, so every rendered clock face shifted with the developer's locale. The
        // Gradle config also forces the test JVM to UTC, which is what makes the suite reproducible
        // — but that lives in app/build.gradle.kts, and someone debugging a baseline diff will be
        // reading THIS line. Stating it here too costs nothing and changes no baseline.
        val FIXED_CLOCK: Clock = Clock.fixed(FIXED_NOW, ZoneId.of("UTC"))

        // An infinitely distant camera: the pager page tilt still rotates, but it is projected
        // affinely, so Skia never takes its perspective stage and the RCPPS reciprocal that made
        // these baselines oscillate between two CPU-dependent states never executes. Issue #73.
        //
        // Infinity is not an approximation here, it is the exact limit -- and it has to be, because
        // a large finite distance does NOT work. The perspective row of the layer matrix is
        // proportional to 1/cameraDistance, and no finite float32 makes it underflow to zero:
        // measured with the rcpps-trap harness from #73, cameraDistance = 1e9 x density still
        // SIGTRAPs, and Float.MAX_VALUE overflows RenderNode.setCameraDistance. Only the closed
        // form of the limit -- rotationY of t becomes a horizontal scale of cos(t) -- clears it.
        const val RENDER_CAMERA_DISTANCE = Float.POSITIVE_INFINITY
    }

    @Test
    fun loadingScreen() {
        captureScreen("loading") {
            LoadingScreen()
        }
    }

    @Test
    fun introScreen() {
        captureScreen("intro") {
            HealthDisconnectIntro()
        }
    }

    @Test
    fun noSdkScreen() {
        captureScreen("permissions_no_sdk") {
            NoSdkAvailable()
        }
    }

    @Test
    fun providerUpdateScreen() {
        captureScreen("permissions_update_required") {
            UpdateRequired()
        }
    }

    @Test
    fun requestPermissionsScreen() {
        captureScreen("permissions_request") {
            RequestPermissions()
        }
    }

    /**
     * The checking state shown until the grant check answers (#94). The indicator is an endless
     * animation, so the clock is held still and advanced a fixed 500 ms, far enough for the arc to
     * read as a spinner: the capture is the same frame every run.
     */
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun checkingPermissionsScreen() {
        runComposeUiTest {
            mainClock.autoAdvance = false
            setContent { ScreenFrame { CheckingPermissions() } }
            mainClock.advanceTimeBy(500)
            onRoot().captureRoboImage("src/test/screenshots/permissions_checking_$sizeBucket.png")
        }
    }

    @Test
    fun permissionsRationaleActivityScreen() {
        captureScreen("permissions_rationale_activity") {
            PermissionsRationaleScreen()
        }
    }

    @Test
    fun permissionsRationaleActivityScreenDarkTheme() {
        captureScreen("permissions_rationale_activity_dark", darkTheme = true) {
            PermissionsRationaleScreen()
        }
    }

    @Test
    fun permissionsRationaleActivityScreenLightTheme() {
        captureScreen("permissions_rationale_activity_light", darkTheme = false) {
            PermissionsRationaleScreen()
        }
    }

    @Test
    fun settingsScreen() {
        captureScreen("settings") {
            SettingsScreen(
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                appThemeViewModel = mockAppThemeViewModelForScreens()
            )
        }
    }

    @Test
    fun settingsThemeDropdownExpandedScreen() {
        captureScreen("settings_theme_dropdown_expanded") {
            SettingsScreen(
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                appThemeViewModel = mockAppThemeViewModelForScreens(),
                initialThemeDropdownExpanded = true
            )
        }
    }

    @Test
    fun settingsScreenAdvancedExpanded() {
        captureScreen("settings_advanced") {
            SettingsScreen(
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                appThemeViewModel = mockAppThemeViewModelForScreens(),
                initialDebugExpanded = true,
                previewDebugRows = listOf(
                    "Weight: perm=yes, oldest=2023-01-05 10:00, newest=2026-02-14 09:30",
                    "Blood glucose: perm=yes, oldest=2024-03-01 08:10, newest=2026-02-14 09:35",
                    "Body fat: perm=no, oldest=n/a, newest=n/a"
                )
            )
        }
    }

    @Test
    fun dataViewAdapterLoadingScreen() {
        val viewModel = mockk<DataViewAdapterViewModel>()
        every { viewModel.dataViews } returns MutableStateFlow(null)
        captureScreen("data_view_adapter_loading") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {}
            )
        }
    }

    @Test
    fun dataViewAdapterCreateScreen() {
        val viewModel = mockk<DataViewAdapterViewModel>()
        every { viewModel.dataViews } returns 
            MutableStateFlow(DataViewInfoList(dataViews = emptyMap(), ordering = emptyList()))
        captureScreen("data_view_adapter_create") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {}
            )
        }
    }

    @Test
    fun dataViewAdapterCreateTrailingScreen() {
        val info = DataViewInfo(id = 1, name = "Steps")
        val view = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
        )
        val viewModel = mockk<DataViewAdapterViewModel>()
        every { viewModel.dataViews } returns 
            MutableStateFlow(DataViewInfoList(dataViews = mapOf(1 to info), ordering = listOf(1)))
        every { viewModel.dataView(1) } returns MutableStateFlow(view)
        captureScreen("data_view_adapter_create_trailing") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 1
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerFirstScreen() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Steps"),
                DataViewInfo(id = 2, name = "Weight")
            )
        )
        captureScreen("data_view_adapter_header_first") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 0
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerSecondScreen() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Steps"),
                DataViewInfo(id = 2, name = "Weight")
            )
        )
        captureScreen("data_view_adapter_header_second") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 1
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerCreateScreen() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Steps"),
                DataViewInfo(id = 2, name = "Weight")
            )
        )
        captureScreen("data_view_adapter_header_create") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 2
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerOffset45Screen() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Steps"),
                DataViewInfo(id = 2, name = "Weight")
            )
        )
        captureScreen("data_view_adapter_header_offset_45") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 0,
                initialPageOffsetFraction = 0.45f
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerOffset65Screen() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Steps"),
                DataViewInfo(id = 2, name = "Weight")
            )
        )
        captureScreen("data_view_adapter_header_offset_65") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 1,
                // Equivalent to being ~65% transitioned away from previous page.
                initialPageOffsetFraction = -0.35f
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerOffset65ThreePagesScreen() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Steps"),
                DataViewInfo(id = 2, name = "Weight"),
                DataViewInfo(id = 3, name = "Sleep")
            )
        )
        captureScreen("data_view_adapter_header_offset_65_three_pages") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 1,
                initialPageOffsetFraction = -0.35f
            )
        }
    }

    @Test
    fun dataViewAdapterHeaderPagerLongTitles() {
        val viewModel = mockDataViewAdapterWithViews(
            infos = listOf(
                DataViewInfo(id = 1, name = "Very Long Steps Activity Overview"),
                DataViewInfo(id = 2, name = "Weekly Distance Tracking"),
                DataViewInfo(id = 3, name = "Sleep and Recovery Insights")
            )
        )
        captureScreen("data_view_adapter_header_long_titles") {
            com.monkopedia.healthdisconnect.DataViewAdapter(
                viewModel = viewModel,
                healthDataModel = mockHealthDataModel(),
                permissionsViewModel = mockPermissionsViewModelForScreens(),
                showSettings = {},
                initialPage = 1
            )
        }
    }

    @Test
    fun lazyNavigationLoadingScreen() {
        val viewModel = mockLazyNavigationModel(
            isLoading = true,
            isShowingIntro = false
        )
        captureScreen("lazy_navigation_loading") {
            LazyNavigation(viewModel = viewModel)
        }
    }

    @Test
    fun lazyNavigationIntroScreen() {
        val viewModel = mockLazyNavigationModel(
            isLoading = false,
            isShowingIntro = true
        )
        captureScreen("lazy_navigation_intro") {
            LazyNavigation(viewModel = viewModel)
        }
    }

    @Test
    fun createViewLoadingScreen() {
        val viewModel = mockk<DataViewAdapterViewModel>()
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectMetricsWithData(any()) } returns emptyFlow()
        captureScreen("create_view_loading") {
            CreateViewView(viewModel = viewModel, healthDataModel = healthDataModel)
        }
    }

    @Test
    fun createViewEmptyScreen() {
        val viewModel = mockk<DataViewAdapterViewModel>()
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(emptyList())
        captureScreen("create_view_empty") {
            CreateViewView(viewModel = viewModel, healthDataModel = healthDataModel)
        }
    }

    @Test
    fun createViewOptionsScreen() {
        val viewModel = mockk<DataViewAdapterViewModel>()
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(6))
        captureScreen("create_view_options") {
            CreateViewView(viewModel = viewModel, healthDataModel = healthDataModel)
        }
    }

    @Test
    fun createViewProbeFailedScreen() {
        val viewModel = mockk<DataViewAdapterViewModel>()
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(emptyList())
        every { healthDataModel.collectMetricProbeFailures() } returns flowOf(
            listOf(
                HealthDataModel.MetricProbeFailure(
                    StepsRecord::class,
                    HealthDataModel.ReadFailure.OTHER,
                    "IllegalArgumentException"
                ),
                HealthDataModel.MetricProbeFailure(
                    HeartRateRecord::class,
                    HealthDataModel.ReadFailure.RATE_LIMITED,
                    "IllegalStateException"
                )
            )
        )
        captureScreen("create_view_probe_failed") {
            CreateViewView(viewModel = viewModel, healthDataModel = healthDataModel)
        }
    }

    @Test
    fun entriesRouteLoadingScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Weight"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectData(any(), any()) } returns emptyFlow()
        captureScreen("entries_route_loading") {
            EntriesRouteScreen(
                viewId = 1,
                onBack = {},
                viewModel = viewModel,
                healthDataModel = healthDataModel
            )
        }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun entriesRoutePopulatedScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(WeightRecord::class.qualifiedName!!)),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Weight"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = listOf(
            fakeWeightRecord(72.4, "2026-02-05T08:30:00Z"),
            fakeWeightRecord(71.8, "2026-02-04T08:30:00Z")
        )
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        val screen: @Composable () -> Unit = {
            EntriesRouteScreen(
                viewId = 1,
                onBack = {},
                viewModel = viewModel,
                healthDataModel = healthDataModel
            )
        }
        // Issue #143: the list drops records that are not of the view's own metric, so a fixture of
        // the wrong type recorded an empty list as "populated" and still passed. Fail before
        // capturing unless every fixture record is drawn as a row.
        runComposeUiTest {
            setContent { ScreenFrame(content = screen) }
            onNodeWithTag("entries_item_row_${records.lastIndex}").assertIsDisplayed()
        }
        captureScreen("entries_route_populated", content = screen)
    }

    /** The entries export dialog: the raw export's include-samples checkbox (#129), off by default. */
    @Test
    fun entriesExportDialogScreen() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        runBlocking { app.entriesExportDataStore.edit { it.clear() } }
        captureScreen("entries_export_dialog") {
            EntriesExportModeDialog(
                testTagPrefix = "entries_export",
                onDismiss = {},
                onExportModeSelected = {}
            )
        }
    }

    @Test
    fun entriesRouteDetailsDialogScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(WeightRecord::class.qualifiedName!!)),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Weight"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val selectedRecord = fakeWeightRecord(72.4, "2026-02-05T08:30:00Z")
        every { healthDataModel.collectData(any(), any()) } returns flowOf(listOf(selectedRecord))
        captureScreen("entries_route_details_dialog") {
            EntriesRouteScreen(
                viewId = 1,
                onBack = {},
                viewModel = viewModel,
                healthDataModel = healthDataModel,
                initialSelectedEntry = selectedRecord
            )
        }
    }

    /** A selected week's entries (issue #139): the range in the header, cut short by the cap. */
    @Test
    fun entriesRouteScopedScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            // Weight, so the list keeps these weight records: CLASSES.first() is not WeightRecord.
            records = listOf(RecordSelection(WeightRecord::class.qualifiedName!!)),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Weight"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = listOf(
            fakeWeightRecord(72.4, "2026-01-29T08:30:00Z"),
            fakeWeightRecord(72.1, "2026-01-28T08:30:00Z"),
            fakeWeightRecord(71.8, "2026-01-27T08:30:00Z")
        )
        val week = ChartRange(
            java.time.Instant.parse("2026-01-26T00:00:00Z"),
            java.time.Instant.parse("2026-02-02T00:00:00Z"),
            BucketSize.WEEK
        )
        every { healthDataModel.collectEntriesInRange(any(), any()) } returns flowOf(
            HealthDataModel.LoadedEntries(
                records,
                HealthDataModel.ChartLoadIssues(truncatedSince = java.time.Instant.parse("2026-01-27T08:30:00Z"))
            )
        )
        captureScreen("entries_route_scoped") {
            EntriesRouteScreen(
                viewId = 1,
                onBack = {},
                viewModel = viewModel,
                healthDataModel = healthDataModel,
                range = week
            )
        }
    }

    /** Issue #128: rows show exact values - a grouped large count and a sub-km distance. */
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun entriesRouteExactValuesScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(
                RecordSelection(StepsRecord::class.qualifiedName!!),
                RecordSelection(DistanceRecord::class.qualifiedName!!)
            ),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Walking"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val start = Instant.parse("2026-02-05T08:00:00Z")
        val end = Instant.parse("2026-02-05T09:00:00Z")
        val records = listOf<Record>(
            StepsRecord(
                startTime = start,
                startZoneOffset = java.time.ZoneOffset.UTC,
                endTime = end,
                endZoneOffset = java.time.ZoneOffset.UTC,
                count = 12_345,
                metadata = Metadata.manualEntry()
            ),
            DistanceRecord(
                startTime = start,
                startZoneOffset = java.time.ZoneOffset.UTC,
                endTime = end,
                endZoneOffset = java.time.ZoneOffset.UTC,
                distance = Length.meters(40.0),
                metadata = Metadata.manualEntry()
            ),
            DistanceRecord(
                startTime = start.minusSeconds(86_400),
                startZoneOffset = java.time.ZoneOffset.UTC,
                endTime = end.minusSeconds(86_400),
                endZoneOffset = java.time.ZoneOffset.UTC,
                distance = Length.meters(1_234.0),
                metadata = Metadata.manualEntry()
            )
        )
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        val screen: @Composable () -> Unit = {
            EntriesRouteScreen(
                viewId = 1,
                onBack = {},
                viewModel = viewModel,
                healthDataModel = healthDataModel
            )
        }
        runComposeUiTest {
            setContent { ScreenFrame(content = screen) }
            onNodeWithTag("entries_item_row_${records.lastIndex}").assertIsDisplayed()
        }
        captureScreen("entries_route_exact_values", content = screen)
    }

    @Test
    fun dataViewCollapsedScreen() {
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Sample View"),
            view = DataView(
                id = 1,
                type = ViewType.CHART,
                records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
            )
        )
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
        )
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(emptyList<Record>())
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_collapsed") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewEditingScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = emptyList(),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Edit Me"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(emptyList<Record>())
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_editing") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewConfigRangeDisplayScreen() {
        // A view whose info has a blank name forces isEditing=true so the config panel opens,
        // while non-empty records ensure the per-metric card (with Range display row) renders.
        val minMaxRecord = RecordSelection(PermissionsViewModel.CLASSES.first()).copy(
            metricSettings = MetricChartSettings(aggregation = AggregationMode.MIN_MAX_AVG)
        )
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(minMaxRecord),
            chartSettings = ChartSettings(
                aggregation = AggregationMode.MIN_MAX_AVG,
                rangeDisplay = RangeDisplay.BAND
            )
        )
        // Blank name → DataViewInfo.isConfigValid=false → isEditing starts true
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = ""),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(emptyList<Record>())
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(emptyList())
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(0))
        every { healthDataModel.collectMetricsWithData(any()) } returns
            flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_config_range_display") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewMetricGraphScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
            chartSettings = ChartSettings(timeWindow = TimeWindow.DAYS_30)
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Steps"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = emptyList<Record>()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(
            listOf(
                HealthDataModel.MetricSeries(
                    label = "Steps",
                    unit = "count",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 3400.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 5600.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 6200.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 4800.0)
                    )
                )
            )
        )
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(4))
        every { healthDataModel.aggregateMetricSeries(dataView, records) } returns
            HealthDataModel.MetricSeries(
                label = "Steps",
                unit = "count",
                points = listOf(
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 3400.0),
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 5600.0),
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 6200.0),
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 4800.0)
                )
            )
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_metric_graph") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewMetricGraphIntradayHourlyScreen() {
        // ~24h of hourly heart-rate buckets, exercising the intraday time-of-day X axis.
        captureIntradayGraph(
            name = "data_view_metric_graph_intraday_hourly",
            title = "Heart rate",
            unit = "bpm",
            bucketSize = BucketSize.HOUR,
            timeWindow = TimeWindow.HOURS_24,
            points = hourlyIntradayPoints()
        )
    }

    @Test
    fun dataViewMetricGraphIntradayMinuteScreen() {
        // ~1h of per-minute heart-rate buckets, the finest intraday resolution.
        captureIntradayGraph(
            name = "data_view_metric_graph_intraday_minute",
            title = "Heart rate",
            unit = "bpm",
            bucketSize = BucketSize.MINUTE,
            timeWindow = TimeWindow.HOURS_1,
            points = minuteIntradayPoints()
        )
    }

    // The on-screen chart anchors its intraday axis to the frozen render clock (LocalClock, set to
    // FIXED_NOW below), so the buckets are laid out ending at "now" truncated to the hour/minute —
    // that keeps every point inside the window and the time-of-day axis populated deterministically.

    /** 24 hourly buckets ending at the frozen hour, with a plausible daily HR rhythm. */
    private fun hourlyIntradayPoints(): List<HealthDataModel.MetricPoint> {
        val end = FIXED_NOW.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
        return (0..23).map { hoursAgo ->
            val instant = end.minusSeconds((23 - hoursAgo) * 3600L)
            val value = 58.0 + 22.0 * kotlin.math.sin(hoursAgo / 24.0 * 2 * Math.PI)
            HealthDataModel.MetricPoint(instant, value)
        }
    }

    /** 60 per-minute buckets ending at the frozen minute, with a gentle intra-hour drift. */
    private fun minuteIntradayPoints(): List<HealthDataModel.MetricPoint> {
        val end = FIXED_NOW.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        return (0..59).map { minutesAgo ->
            val instant = end.minusSeconds((59 - minutesAgo) * 60L)
            val value = 72.0 + 14.0 * kotlin.math.sin(minutesAgo / 60.0 * 2 * Math.PI)
            HealthDataModel.MetricPoint(instant, value)
        }
    }

    private fun captureIntradayGraph(
        name: String,
        title: String,
        unit: String,
        bucketSize: BucketSize,
        timeWindow: TimeWindow,
        points: List<HealthDataModel.MetricPoint>
    ) {
        // The bucket must be intraday-compatible with the window (Hour↔24h, Minute↔1h) so the view
        // is a coherent intraday config and the adaptive-window snap leaves the window intact.
        val chartSettings = ChartSettings(timeWindow = timeWindow, bucketSize = bucketSize)
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(
                RecordSelection(PermissionsViewModel.CLASSES.first())
                    .copy(metricSettings = MetricChartSettings(bucketSize = bucketSize, timeWindow = timeWindow))
            ),
            chartSettings = chartSettings
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = title),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = emptyList<Record>()
        val series = HealthDataModel.MetricSeries(label = title, unit = unit, points = points)
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(listOf(series))
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(points.size))
        every { healthDataModel.aggregateMetricSeries(dataView, records) } returns series
        every { healthDataModel.collectMetricsWithData(any()) } returns
            flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen(name) {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                // Intraday windows require history permission (short spans aren't in the no-history
                // allow-list), so grant it or the adaptive-window clamp snaps back to a daily span.
                permissionsViewModel = mockPermissionsViewModelForScreens(
                    grantedPermissions = setOf(PermissionsViewModel.HISTORY_PERMISSION)
                )
            )
        }
    }

    @Test
    fun dataViewMetricGraphMinMaxAvgBandScreen() {
        captureMinMaxAvgGraph("data_view_metric_graph_min_max_avg_band", RangeDisplay.BAND)
    }

    @Test
    fun dataViewMetricGraphMinMaxAvgLinesScreen() {
        captureMinMaxAvgGraph("data_view_metric_graph_min_max_avg_lines", RangeDisplay.LINES)
    }

    private fun captureMinMaxAvgGraph(name: String, rangeDisplay: RangeDisplay) {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
            chartSettings = ChartSettings(
                aggregation = AggregationMode.MIN_MAX_AVG,
                rangeDisplay = rangeDisplay,
                timeWindow = TimeWindow.DAYS_30
            )
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Heart rate"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = emptyList<Record>()
        // One daily min/avg/max sample across the full 30-day window ending at the frozen clock,
        // so the shaded envelope and avg line span the whole plot width instead of a left sliver.
        val today = FIXED_NOW.atZone(ZoneId.of("UTC")).toLocalDate()
        val dates = (0..29).map { today.minusDays((29 - it).toLong()) }
        val avg = dates.indices.map { 66.0 + 6.0 * kotlin.math.sin(it / 5.0) }
        val lows = avg.map { it - 12.0 }
        val highs = avg.map { it + 22.0 }
        val bandSeries = HealthDataModel.MetricSeries(
            label = "Heart rate",
            unit = "bpm",
            points = dates.mapIndexed { i, d -> HealthDataModel.MetricPoint(d, avg[i]) },
            bandMin = dates.mapIndexed { i, d -> HealthDataModel.MetricPoint(d, lows[i]) },
            bandMax = dates.mapIndexed { i, d -> HealthDataModel.MetricPoint(d, highs[i]) }
        )
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(listOf(bandSeries))
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(dates.size))
        every { healthDataModel.aggregateMetricSeries(dataView, records) } returns bandSeries
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen(name) {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewMetricGraphBarsGridScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
            chartSettings = ChartSettings(
                chartType = ChartType.BARS,
                showDataPoints = true,
                yAxisMode = YAxisMode.START_AT_ZERO,
                smoothing = SmoothingMode.MOVING_AVERAGE_3,
                unitPreference = UnitPreference.METRIC,
                backgroundStyle = ChartBackgroundStyle.GRID,
                timeWindow = TimeWindow.DAYS_90
            )
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Distance"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = emptyList<Record>()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(
            listOf(
                HealthDataModel.MetricSeries(
                    label = "Distance",
                    unit = "kilometers",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 4), 2.2),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 11), 3.4),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 18), 4.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 25), 3.1)
                    )
                )
            )
        )
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(4))
        every { healthDataModel.aggregateMetricSeries(dataView, records) } returns
            HealthDataModel.MetricSeries(
                label = "Distance",
                unit = "kilometers",
                points = listOf(
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 4), 2.2),
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 11), 3.4),
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 18), 4.0),
                    HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 25), 3.1)
                )
            )
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_metric_graph_bars_grid") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewMetricGraphWithEntriesScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Steps"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = listOf(
            fakeWeightRecord(72.4, "2026-02-05T08:30:00Z"),
            fakeWeightRecord(71.8, "2026-02-04T08:30:00Z")
        )
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(
            listOf(
                HealthDataModel.MetricSeries(
                    label = "Steps",
                    unit = "count",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 3400.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 5600.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 2200.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 4800.0)
                    )
                )
            )
        )
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(records.size))
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_metric_graph_with_entries") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewMetricGraphMultiSeriesScreen() {
        val firstMetric = PermissionsViewModel.CLASSES.first()
        val secondMetric = PermissionsViewModel.CLASSES.drop(1).firstOrNull() ?: firstMetric
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(
                RecordSelection(firstMetric),
                RecordSelection(secondMetric)
            ),
            chartSettings = ChartSettings(timeWindow = TimeWindow.DAYS_30)
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Activity"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = emptyList<Record>()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(
            listOf(
                HealthDataModel.MetricSeries(
                    label = "Steps",
                    unit = "count",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 3400.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 5600.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 6200.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 4800.0)
                    )
                ),
                HealthDataModel.MetricSeries(
                    label = "Distance",
                    unit = "kilometers",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 2.1),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 3.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 3.5),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 2.8)
                    )
                )
            )
        )
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(8))
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_metric_graph_multi_series") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    @Test
    fun dataViewMetricGraphBarsMultiSeriesScreen() {
        val firstMetric = PermissionsViewModel.CLASSES.first()
        val secondMetric = PermissionsViewModel.CLASSES.drop(1).firstOrNull() ?: firstMetric
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(
                RecordSelection(firstMetric),
                RecordSelection(secondMetric)
            ),
            chartSettings = ChartSettings(
                chartType = ChartType.BARS,
                backgroundStyle = ChartBackgroundStyle.GRID,
                yAxisMode = YAxisMode.START_AT_ZERO,
                timeWindow = TimeWindow.DAYS_30
            )
        )
        val viewModel = mockDataViewAdapterViewModel(
            info = DataViewInfo(id = 1, name = "Activity Bars"),
            view = dataView
        )
        val healthDataModel = mockHealthDataModel()
        val records = emptyList<Record>()
        every { healthDataModel.collectData(any(), any()) } returns flowOf(records)
        every { healthDataModel.collectAggregatedSeries(dataView) } returns flowOf(
            listOf(
                HealthDataModel.MetricSeries(
                    label = "Steps",
                    unit = "count",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 3200.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 5400.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 6100.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 4700.0)
                    )
                ),
                HealthDataModel.MetricSeries(
                    label = "Distance",
                    unit = "kilometers",
                    points = listOf(
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 1), 2.0),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 2), 2.8),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 3), 3.4),
                        HealthDataModel.MetricPoint(LocalDate.of(2026, 2, 4), 2.6)
                    )
                )
            )
        )
        every { healthDataModel.collectRecordCount(dataView) } returns flowOf(HealthDataModel.RecordCount(8))
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        captureScreen("data_view_metric_graph_bars_multi_series") {
            DataViewView(
                viewModel = viewModel,
                page = 0,
                healthDataModel = healthDataModel,
                permissionsViewModel = mockPermissionsViewModelForScreens()
            )
        }
    }

    // The chart readout panel (#137), idle and with a bucket selected, for each chart kind. These
    // render the chart component directly with the selection hoisted, since a screenshot cannot tap.

    @Test
    fun chartReadoutLineIdleScreen() {
        captureReadout("chart_readout_line_idle", readoutLineSeries(), readoutLineSettings(), selectedSlot = null)
    }

    @Test
    fun chartReadoutLineSelectedScreen() {
        captureReadout("chart_readout_line_selected", readoutLineSeries(), readoutLineSettings(), selectedSlot = 6)
    }

    @Test
    fun chartReadoutBarsIdleScreen() {
        captureReadout("chart_readout_bars_idle", readoutBarSeries(), readoutBarSettings(), selectedSlot = null)
    }

    @Test
    fun chartReadoutBarsSelectedScreen() {
        captureReadout("chart_readout_bars_selected", readoutBarSeries(), readoutBarSettings(), selectedSlot = 1)
    }

    @Test
    fun chartReadoutBandIdleScreen() {
        captureReadout("chart_readout_band_idle", readoutBandSeries(), readoutBandSettings(), selectedSlot = null)
    }

    @Test
    fun chartReadoutBandSelectedScreen() {
        captureReadout("chart_readout_band_selected", readoutBandSeries(), readoutBandSettings(), selectedSlot = 3)
    }

    @Test
    fun chartRangeHourByHourScreen() {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
            chartSettings = readoutBandSettings()
        )
        val viewModel = mockDataViewAdapterViewModel(info = DataViewInfo(id = 1, name = "Heart rate"), view = dataView)
        val healthDataModel = mockHealthDataModel()
        val day = readoutBandDay()
        val range = ChartRange(day, day.plusSeconds(24 * 3_600L), BucketSize.HOUR)
        // The same readings as the band readout's week, drawn hour by hour for its selected day.
        val hourly = readoutBandSeries(range)
        every { healthDataModel.collectSeriesInRange(dataView, range) } returns
            flowOf(HealthDataModel.LoadedSeries(listOf(hourly), HealthDataModel.ChartLoadIssues()))
        captureScreen("chart_range_hour_by_hour") {
            ChartRangeScreen(
                viewId = 1,
                range = range,
                onBack = {},
                onOpenRange = {},
                viewModel = viewModel,
                healthDataModel = healthDataModel
            )
        }
    }

    private fun readoutLineSettings() = ChartSettings(timeWindow = TimeWindow.HOURS_24, bucketSize = BucketSize.HOUR)

    private fun readoutLineSeries() = HealthDataModel.MetricSeries(
        label = "Heart rate",
        unit = "bpm",
        points = hourlyIntradayPoints(),
        bucketSize = BucketSize.HOUR
    )

    private fun readoutBarSettings() = ChartSettings(
        chartType = ChartType.BARS,
        aggregation = AggregationMode.SUM,
        bucketSize = BucketSize.WEEK,
        yAxisMode = YAxisMode.START_AT_ZERO,
        timeWindow = TimeWindow.DAYS_90
    )

    /** Four Monday-started weeks of step totals; the second spans a month boundary. */
    private fun readoutBarSeries() = HealthDataModel.MetricSeries(
        label = "Steps",
        unit = "count",
        points = listOf(41_200.0, 52_340.0, 38_800.0, 47_100.0).mapIndexed { week, total ->
            HealthDataModel.MetricPoint(LocalDate.of(2026, 1, 19).plusWeeks(week.toLong()), total)
        },
        yAxisMode = YAxisMode.START_AT_ZERO,
        bucketSize = BucketSize.WEEK,
        aggregation = AggregationMode.SUM
    )

    private fun readoutBandSettings() = ChartSettings(
        aggregation = AggregationMode.MIN_MAX_AVG,
        timeWindow = TimeWindow.DAYS_7
    )

    /** The start of the band readout's selected day (slot 3), in the screenshots' UTC. */
    private fun readoutBandDay(): Instant =
        FIXED_NOW.atZone(ZoneId.of("UTC")).toLocalDate().minusDays(3).atStartOfDay(ZoneId.of("UTC")).toInstant()

    /**
     * A week of heart-rate readings ending at the frozen clock: hourly overnight, every half hour by
     * day, every five minutes through a late-afternoon run. Feb 12's run peaks at 141 bpm at 4:05 PM
     * and its night bottoms out at 52 bpm at 3:12 AM.
     */
    private fun readoutHeartRateReadings(): List<Record> {
        val utc = ZoneId.of("UTC")
        val selectedDay = readoutBandDay()
        val start = selectedDay.minusSeconds(3 * 86_400L)
        return generateSequence(start) { at ->
            val hour = at.atZone(utc).hour
            at.plusSeconds(60L * if (hour < 6) 60 else if (hour in 15..16) 5 else 30)
        }.takeWhile { it < FIXED_NOW }.map { at ->
            val local = at.atZone(utc)
            val day = local.dayOfYear
            val minutes = local.hour * 60 + local.minute
            val bpm = when (local.hour) {
                in 0..5 -> 57.0 + day % 3
                15, 16 -> 96.0 + 18.0 * kotlin.math.sin(minutes / 40.0) + day % 4
                else -> 70.0 + 6.0 * kotlin.math.sin(minutes / 90.0) + day % 3
            }
            restingHeartRate(at, bpm.toLong())
        }.toList() + restingHeartRate(selectedDay.plusSeconds(3 * 3_600L + 12 * 60), 52) +
            restingHeartRate(selectedDay.plusSeconds(16 * 3_600L + 5 * 60), 141)
    }

    private fun restingHeartRate(at: Instant, bpm: Long): Record = RestingHeartRateRecord(
        time = at,
        zoneOffset = java.time.ZoneOffset.UTC,
        beatsPerMinute = bpm,
        metadata = Metadata.manualEntry()
    )

    /**
     * The band readout's heart-rate week as the app aggregates it, or, given [range], that range
     * alone: both come from [readoutHeartRateReadings], so the two screens' numbers agree.
     */
    private fun readoutBandSeries(range: ChartRange? = null): HealthDataModel.MetricSeries {
        val settings = MetricChartSettings(
            aggregation = AggregationMode.MIN_MAX_AVG,
            timeWindow = TimeWindow.ALL,
            bucketSize = range?.bucketSize ?: BucketSize.DAY
        )
        val view = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(RestingHeartRateRecord::class.qualifiedName!!, settings)),
            // The batch aggregation windows by the view's own setting from the real clock; the
            // readings are dated to the frozen one, so take them all.
            chartSettings = readoutBandSettings().copy(timeWindow = TimeWindow.ALL)
        )
        val readings = readoutHeartRateReadings().filter {
            range == null || (it as RestingHeartRateRecord).time.let { at -> at >= range.start && at < range.end }
        }
        return DefaultHealthDataAggregationEngine(DefaultHealthRecordMeasurementExtractor())
            .aggregateMetricSeriesList(view, readings)
            .single()
            .copy(label = "Heart rate")
    }

    private fun captureReadout(
        name: String,
        series: HealthDataModel.MetricSeries,
        settings: ChartSettings,
        selectedSlot: Int?
    ) {
        captureScreen(name) {
            Column(Modifier.padding(horizontal = 11.dp, vertical = 16.dp)) {
                MetricOverTimeChart(
                    seriesList = listOf(series),
                    settings = settings,
                    selectedSlot = selectedSlot,
                    onSelectedSlotChange = {},
                    onOpenEntries = {},
                    onShareClick = {},
                    onOpenRange = {}
                )
            }
        }
    }

    private fun captureScreen(name: String, darkTheme: Boolean = false, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/${name}_$sizeBucket.png") {
            ScreenFrame(darkTheme, content)
        }
    }

    /** The frame every capture renders in, shared so a pre-capture assertion sees the same screen. */
    @Composable
    private fun ScreenFrame(darkTheme: Boolean = false, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalClock provides FIXED_CLOCK,
            LocalPagerCameraDistance provides RENDER_CAMERA_DISTANCE
        ) {
            HealthDisconnectTheme(darkTheme = darkTheme, dynamicColor = false) {
                Surface {
                    content()
                }
            }
        }
    }

    private fun mockDataViewAdapterViewModel(
        info: DataViewInfo,
        view: DataView
    ): DataViewAdapterViewModel {
        val dataViews = DataViewInfoList(
            dataViews = mapOf(info.id to info),
            ordering = listOf(info.id)
        )
        val viewModel = mockk<DataViewAdapterViewModel>()
        every { viewModel.dataViews } returns MutableStateFlow(dataViews)
        every { viewModel.dataView(info.id) } returns MutableStateFlow(view)
        return viewModel
    }

    private fun mockDataViewAdapterWithViews(infos: List<DataViewInfo>): DataViewAdapterViewModel {
        val dataViews = DataViewInfoList(
            dataViews = infos.associateBy { it.id },
            ordering = infos.map { it.id }
        )
        val viewModel = mockk<DataViewAdapterViewModel>()
        every { viewModel.dataViews } returns MutableStateFlow(dataViews)
        infos.forEach { info ->
            val view = DataView(
                id = info.id,
                type = ViewType.CHART,
                records = listOf(RecordSelection(PermissionsViewModel.CLASSES.first())),
            )
            every { viewModel.dataView(info.id) } returns MutableStateFlow(view)
        }
        return viewModel
    }

    private fun mockLazyNavigationModel(
        isLoading: Boolean,
        isShowingIntro: Boolean
    ): LazyNavigationModel {
        val viewModel = mockk<LazyNavigationModel>()
        every { viewModel.isLoading } returns MutableStateFlow(isLoading)
        every { viewModel.isShowingIntro } returns MutableStateFlow(isShowingIntro)
        return viewModel
    }

    private fun mockHealthDataModel(): HealthDataModel {
        val healthDataModel = mockk<HealthDataModel>()
        every { healthDataModel.collectMetricsWithData(any()) } returns flowOf(PermissionsViewModel.CLASSES.take(4))
        every { healthDataModel.collectData(any(), any()) } returns flowOf(emptyList<Record>())
        every { healthDataModel.collectRecordCount(any()) } returns flowOf(HealthDataModel.RecordCount(0))
        every { healthDataModel.collectAggregatedSeries(any()) } returns flowOf(emptyList())
        every { healthDataModel.collectChartLoadIssues(any()) } returns flowOf(HealthDataModel.ChartLoadIssues())
        every { healthDataModel.collectMetricProbeFailures() } returns flowOf(emptyList())
        every { healthDataModel.aggregateMetricSeriesList(any(), any()) } returns emptyList()
        every { healthDataModel.aggregateMetricSeries(any(), any()) } returns null
        every { healthDataModel.recordSelectionLabel(any()) } returns "Metric"
        every { healthDataModel.recordSelectionOptions(any(), any()) } returns emptyList()
        return healthDataModel
    }

    private fun mockPermissionsViewModelForScreens(
        grantedPermissions: Set<String> = emptySet()
    ): PermissionsViewModel {
        val permissionsViewModel = mockk<PermissionsViewModel>(relaxed = true)
        every { permissionsViewModel.availabilityStatus } returns HealthConnectClient.SDK_AVAILABLE
        every { permissionsViewModel.grantedPermissions } returns MutableStateFlow(grantedPermissions)
        every { permissionsViewModel.requestPermissionActivityContract } returns
            PermissionController.createRequestPermissionResultContract()
        every { permissionsViewModel.onResult(any()) } returns Unit
        return permissionsViewModel
    }

    private fun mockAppThemeViewModelForScreens(): AppThemeViewModel {
        val appThemeViewModel = mockk<AppThemeViewModel>(relaxed = true)
        every { appThemeViewModel.themeMode } returns MutableStateFlow(AppThemeMode.SYSTEM)
        return appThemeViewModel
    }

    private fun fakeWeightRecord(kilograms: Double, isoInstant: String): WeightRecord {
        val record = mockk<WeightRecord>()
        every { record.weight } returns Mass.kilograms(kilograms)
        every { record.time } returns java.time.Instant.parse(isoInstant)
        every { record.metadata } returns Metadata.manualEntry()
        return record
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PhoneScreenRoborazziTest : BaseScreenRoborazziTest() {
    override val sizeBucket = "phone"
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h480dp-hdpi")
class SmallPhoneScreenRoborazziTest : BaseScreenRoborazziTest() {
    override val sizeBucket = "smallphone"
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w600dp-h960dp-xhdpi")
class Tablet7ScreenRoborazziTest : BaseScreenRoborazziTest() {
    override val sizeBucket = "tablet7"
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h1280dp-xhdpi")
class TabletScreenRoborazziTest : BaseScreenRoborazziTest() {
    override val sizeBucket = "tablet"
}
