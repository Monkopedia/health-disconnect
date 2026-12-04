package com.monkopedia.healthdisconnect

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.monkopedia.healthdisconnect.HealthDataModel.ChartLoadIssues
import com.monkopedia.healthdisconnect.HealthDataModel.ReadFailure
import com.monkopedia.healthdisconnect.model.ChartSettings
import com.monkopedia.healthdisconnect.model.DataView
import com.monkopedia.healthdisconnect.model.DataViewInfo
import com.monkopedia.healthdisconnect.model.DataViewInfoList
import com.monkopedia.healthdisconnect.model.RecordSelection
import com.monkopedia.healthdisconnect.model.ViewType
import com.monkopedia.healthdisconnect.ui.DataViewView
import com.monkopedia.healthdisconnect.ui.theme.HealthDisconnectTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Issue #114: the "Export is incomplete" dialog was only tested on its own, so an export that never
 * showed it, or showed it every time, passed. These run the graph screen's export end to end.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ExportIncompleteNoticeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun anAggregatedExportWithAFailedReadSaysItIsIncomplete() {
        export(EntriesExportMode.AGGREGATED, ChartLoadIssues(readFailure = ReadFailure.OTHER))

        composeRule.onNodeWithText(INCOMPLETE_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(READ_FAILED, substring = true).assertIsDisplayed()
    }

    @Test
    fun aCompleteAggregatedExportSaysNothing() {
        export(EntriesExportMode.AGGREGATED, ChartLoadIssues())

        composeRule.onNodeWithText(INCOMPLETE_TITLE).assertDoesNotExist()
    }

    @Test
    fun aRawExportCutShortByTheCapSaysItIsIncomplete() {
        export(EntriesExportMode.RAW, ChartLoadIssues(truncatedSince = Instant.parse("2026-07-12T12:00:00Z")))

        composeRule.onNodeWithText(INCOMPLETE_TITLE).assertIsDisplayed()
    }

    @Test
    fun aCompleteRawExportSaysNothing() {
        export(EntriesExportMode.RAW, ChartLoadIssues())

        composeRule.onNodeWithText(INCOMPLETE_TITLE).assertDoesNotExist()
    }

    private fun export(mode: EntriesExportMode, issues: ChartLoadIssues) {
        val dataView = DataView(
            id = 1,
            type = ViewType.CHART,
            records = listOf(RecordSelection(fqn = PermissionsViewModel.CLASSES.first().qualifiedName!!)),
            chartSettings = ChartSettings()
        )
        val viewModel = mockk<DataViewAdapterViewModel>(relaxed = true)
        every { viewModel.dataViews } returns MutableStateFlow(
            DataViewInfoList(dataViews = mapOf(1 to DataViewInfo(id = 1, name = "Sample View")), ordering = listOf(1))
        )
        every { viewModel.dataView(1) } returns MutableStateFlow(dataView)

        val healthDataModel = mockk<HealthDataModel>(relaxed = true)
        every { healthDataModel.collectRecordCount(any()) } returns flowOf(HealthDataModel.RecordCount(1))
        every { healthDataModel.collectAggregatedSeries(any()) } returns flowOf(listOf(stepsSeries))
        every { healthDataModel.collectChartLoadIssues(1) } returns flowOf(ChartLoadIssues())
        coEvery { healthDataModel.loadAggregatedSeriesForExport(any()) } returns
            HealthDataModel.LoadedSeries(listOf(stepsSeries), issues)
        coEvery { healthDataModel.loadRawDataForExport(any()) } returns HealthDataModel.LoadedEntries(emptyList(), issues)

        val permissionsViewModel = mockk<PermissionsViewModel>(relaxed = true)
        every { permissionsViewModel.grantedPermissions } returns
            MutableStateFlow(setOf(PermissionsViewModel.HISTORY_PERMISSION))

        composeRule.setContent {
            HealthDisconnectTheme(dynamicColor = false) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DataViewView(
                        viewModel = viewModel,
                        page = 0,
                        healthDataModel = healthDataModel,
                        permissionsViewModel = permissionsViewModel
                    )
                }
            }
        }

        composeRule.onNodeWithTag("data_view_graph_share_button").performClick()
        composeRule.onNodeWithTag("data_view_share_sheet_entries").performClick()
        val modeTag = when (mode) {
            EntriesExportMode.AGGREGATED -> "graph_entries_export_aggregated"
            EntriesExportMode.RAW -> "graph_entries_export_raw"
        }
        composeRule.onNodeWithTag(modeTag).performClick()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()
    }

    private val stepsSeries = HealthDataModel.MetricSeries(
        label = "Steps",
        unit = "count",
        points = listOf(HealthDataModel.MetricPoint(Instant.parse("2026-10-06T12:00:00Z"), 4321.0))
    )

    private companion object {
        const val INCOMPLETE_TITLE = "Export is incomplete"
        const val READ_FAILED = "Some data could not be read from Health Connect"
    }
}
