package com.monkopedia.healthdisconnect

import android.app.Application
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Volume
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
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Issue #146: a view past the 3-series cap shows its first 3 selections WITH DATA, in selection
 * order, on both aggregation paths and in the aggregated CSV. Capping before dropping empty
 * selections let an empty one take a slot from a series with data.
 */
@RunWith(RobolectricTestRunner::class)
class ChartSeriesCapTest {
    private val model = HealthDataModel(
        ApplicationProvider.getApplicationContext<Application>(),
        autoRefreshMetrics = false
    )

    private val weight = selection(WeightRecord::class)
    private val steps = selection(StepsRecord::class)
    private val distance = selection(DistanceRecord::class)
    private val height = selection(HeightRecord::class)
    private val hydration = selection(HydrationRecord::class)

    @Test
    fun fourSelectionsFirstEmpty() = assertShown(
        selections = listOf(weight, steps, distance, height),
        withData = listOf(steps, distance, height),
        expected = listOf(steps, distance, height)
    )

    @Test
    fun fiveSelectionsTwoEmpty() = assertShown(
        selections = listOf(weight, steps, distance, height, hydration),
        withData = listOf(weight, distance, hydration),
        expected = listOf(weight, distance, hydration)
    )

    /**
     * Steps is read (over two pages) before weight, though weight is selected between the step
     * metrics. Weight may still get data then, so it holds its slot: the third step metric must not
     * appear and then be pushed out when weight arrives.
     */
    @Test
    fun progressiveStreamEndsAtTheBatchResultWithoutFlicker() = runBlocking {
        val stepsSum = selection(StepsRecord::class, AggregationMode.SUM)
        val stepsMax = selection(StepsRecord::class, AggregationMode.MAX)
        val stepsMin = selection(StepsRecord::class, AggregationMode.MIN)
        val view = view(listOf(hydration, stepsSum, weight, stepsMax, stepsMin))
        val stepPages = listOf(listOf(recordFor(steps, at = 0)), listOf(recordFor(steps, at = 1)))
        val weightPage = listOf(recordFor(weight))

        val emissions = model.collectAggregatedSeries(view) { cls, _, _, onPage ->
            when (cls) {
                StepsRecord::class -> stepPages.forEach(onPage)
                WeightRecord::class -> onPage(weightPage)
                else -> onPage(emptyList())
            }
        }.toList().map { series -> series.map { it.selection } }
        val batched = model.aggregateMetricSeriesList(view, stepPages.flatten() + weightPage)

        val expected = listOf(stepsSum, weight, stepsMax)
        assertEquals(expected, batched.map { it.selection })
        assertEquals(expected, emissions.last())
        emissions.zipWithNext().forEach { (earlier, later) ->
            assertTrue("$earlier then $later: a shown series disappeared", later.containsAll(earlier))
        }
    }

    private fun assertShown(
        selections: List<RecordSelection>,
        withData: List<RecordSelection>,
        expected: List<RecordSelection>
    ) = runBlocking {
        val view = view(selections)
        val records = withData.map { recordFor(it) }
        val streamed = model.collectAggregatedSeries(view) { cls, _, _, onPage ->
            onPage(records.filter { cls.isInstance(it) })
        }.toList().last()
        val batched = model.aggregateMetricSeriesList(view, records)

        assertEquals(expected, streamed.map { it.selection })
        assertEquals(expected, batched.map { it.selection })
        for (series in listOf(streamed, batched)) {
            assertEquals(expected.map { it.fqn }, csvRecordTypes(buildAggregatedEntriesCsv(view, series)))
        }
    }

    /** Each exported series' `record_fqn`, in order. */
    private fun csvRecordTypes(csv: String): List<String> {
        val lines = csv.lines().filter { it.isNotBlank() }
        val column = lines.first().split(",").indexOf("record_fqn")
        return lines.drop(1).map { it.split(",")[column] }.distinct()
    }

    private fun view(selections: List<RecordSelection>) = DataView(
        id = 9,
        type = ViewType.CHART,
        records = selections,
        chartSettings = ChartSettings(timeWindow = TimeWindow.ALL)
    )

    private fun selection(cls: KClass<out Record>, aggregation: AggregationMode = AggregationMode.AVERAGE) =
        RecordSelection(
            fqn = cls.qualifiedName!!,
            metricSettings = MetricChartSettings(aggregation = aggregation, timeWindow = TimeWindow.ALL)
        )

    private fun recordFor(selection: RecordSelection, at: Long = 0): Record {
        val start = Instant.parse("2026-02-01T12:00:00Z").plusSeconds(at * 3600)
        val end = start.plusSeconds(60)
        val metadata = Metadata.manualEntry()
        return when (selection.fqn) {
            weight.fqn -> WeightRecord(time = start, zoneOffset = ZoneOffset.UTC, weight = Mass.kilograms(72.0), metadata = metadata)
            height.fqn -> HeightRecord(time = start, zoneOffset = ZoneOffset.UTC, height = Length.meters(1.8), metadata = metadata)
            steps.fqn -> StepsRecord(
                startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                count = 4321 + at, metadata = metadata
            )
            distance.fqn -> DistanceRecord(
                startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                distance = Length.meters(500.0), metadata = metadata
            )
            hydration.fqn -> HydrationRecord(
                startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                volume = Volume.liters(0.5), metadata = metadata
            )
            else -> error("no record for $selection")
        }
    }
}
