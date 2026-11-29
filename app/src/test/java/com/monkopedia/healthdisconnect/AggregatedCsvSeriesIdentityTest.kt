package com.monkopedia.healthdisconnect

import android.app.Application
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.test.core.app.ApplicationProvider
import com.monkopedia.healthdisconnect.model.AggregationMode
import com.monkopedia.healthdisconnect.model.ChartSettings
import com.monkopedia.healthdisconnect.model.DataView
import com.monkopedia.healthdisconnect.model.MetricChartSettings
import com.monkopedia.healthdisconnect.model.RecordSelection
import com.monkopedia.healthdisconnect.model.TimeWindow
import com.monkopedia.healthdisconnect.model.ViewType
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Issue #103: the aggregated CSV must describe each series with its own record type and settings.
 * The aggregation drops a metric with no data in the window, so pairing series with the view's
 * selections by position mislabels every series after an empty one.
 */
@RunWith(RobolectricTestRunner::class)
class AggregatedCsvSeriesIdentityTest {
    private val model = HealthDataModel(
        ApplicationProvider.getApplicationContext<Application>(),
        autoRefreshMetrics = false
    )

    // Distinct aggregations, so the settings columns show which selection a row was paired with.
    private val weight = selection(WeightRecord::class, AggregationMode.AVERAGE)
    private val steps = selection(StepsRecord::class, AggregationMode.SUM)
    private val distance = selection(DistanceRecord::class, AggregationMode.MAX)
    private val view = DataView(
        id = 7,
        type = ViewType.CHART,
        records = listOf(weight, steps, distance),
        chartSettings = ChartSettings(timeWindow = TimeWindow.ALL)
    )

    @Test
    fun everyMetricPresent() = assertLabelsMatch(withData = listOf(weight, steps, distance))

    @Test
    fun firstMetricEmpty() = assertLabelsMatch(withData = listOf(steps, distance))

    @Test
    fun middleMetricEmpty() = assertLabelsMatch(withData = listOf(weight, distance))

    @Test
    fun lastMetricEmpty() = assertLabelsMatch(withData = listOf(weight, steps))

    /** Both aggregation paths: the streaming one the export uses, and the batch one. */
    private fun assertLabelsMatch(withData: List<RecordSelection>) = runBlocking {
        val records = withData.map { recordFor(it) }
        val streamed = model.collectAggregatedSeries(view) { cls, _, _, onPage ->
            onPage(records.filter { cls.isInstance(it) })
        }.last()
        val batched = model.aggregateMetricSeriesList(view, records)

        for (series in listOf(streamed, batched)) {
            val expected = withData.mapIndexed { index, selection ->
                listOf(
                    index.toString(),
                    selection.fqn,
                    PermissionsViewModel.recordLabel(PermissionsViewModel.classForFqn(selection.fqn)!!),
                    selection.metricSettings!!.aggregation.name
                )
            }
            assertEquals(expected, seriesColumns(buildAggregatedEntriesCsv(view, series)))
        }
    }

    /** Each exported series' `series_index`, `record_fqn`, `series_label` and `aggregation`. */
    private fun seriesColumns(csv: String): List<List<String>> {
        val lines = csv.lines()
        val header = lines.first().split(",")
        val columns = listOf("series_index", "record_fqn", "series_label", "aggregation")
            .map { header.indexOf(it) }
        return lines.drop(1).map { line -> line.split(",").let { row -> columns.map { row[it] } } }.distinct()
    }

    private fun selection(cls: KClass<out Record>, aggregation: AggregationMode) = RecordSelection(
        fqn = cls.qualifiedName!!,
        metricSettings = MetricChartSettings(aggregation = aggregation, timeWindow = TimeWindow.ALL)
    )

    private fun recordFor(selection: RecordSelection): Record {
        val start = Instant.parse("2026-02-01T12:00:00Z")
        val end = start.plusSeconds(60)
        val metadata = Metadata.manualEntry()
        return when (selection) {
            weight -> WeightRecord(time = start, zoneOffset = ZoneOffset.UTC, weight = Mass.kilograms(72.0), metadata = metadata)
            steps -> StepsRecord(
                startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                count = 4321, metadata = metadata
            )
            distance -> DistanceRecord(
                startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                distance = Length.meters(500.0), metadata = metadata
            )
            else -> error("no record for $selection")
        }
    }
}
