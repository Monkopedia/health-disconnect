package com.monkopedia.healthdisconnect

import androidx.health.connect.client.records.Record
import com.monkopedia.healthdisconnect.model.AggregationMode
import com.monkopedia.healthdisconnect.model.BucketSize
import com.monkopedia.healthdisconnect.model.DataView
import com.monkopedia.healthdisconnect.model.MetricChartSettings
import com.monkopedia.healthdisconnect.model.RecordSelection
import com.monkopedia.healthdisconnect.model.TimeWindow
import com.monkopedia.healthdisconnect.model.UnitPreference
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KClass
import java.util.TreeMap
import android.util.Log

interface HealthDataAggregationEngine {
    fun windowStart(timeWindow: TimeWindow, now: Instant): Instant?
    fun toBucketInstant(timestamp: Instant, bucketSize: BucketSize, zoneId: ZoneId): Instant
    fun aggregateValues(values: List<Double>, mode: AggregationMode): Double
    fun smooth3(points: List<HealthDataModel.MetricPoint>): List<HealthDataModel.MetricPoint>
    fun metricDefaultsFromView(view: DataView): MetricChartSettings
    fun aggregateMetricSeriesList(view: DataView, records: List<Record>): List<HealthDataModel.MetricSeries>
    fun aggregateMetricSeries(view: DataView, records: List<Record>): HealthDataModel.MetricSeries?
    /**
     * Streams [view]'s series from readings in [start]..[now] (all of them when [start] is null), so
     * a caller can chart the view's own window or any other range of it.
     */
    fun collectAggregatedSeries(
        view: DataView,
        start: Instant?,
        now: Instant,
        zoneId: ZoneId,
        maxSeries: Int,
        pageReader: suspend (
            cls: KClass<out Record>,
            start: Instant,
            end: Instant,
            onPage: (List<Record>) -> Unit
        ) -> Unit,
        dailyTotalsReader: DailyTotalsReader? = null
    ): Flow<List<HealthDataModel.MetricSeries>>
}

/**
 * Health Connect's own daily totals for a cumulative metric (steps), one measurement per local day
 * stamped at the day's start, for charts bucketed by day, week or month. Returns null when it
 * cannot serve this record type or bucket size, and the engine reads raw records instead.
 */
typealias DailyTotalsReader = suspend (
    cls: KClass<out Record>,
    start: Instant,
    end: Instant,
    bucketSize: BucketSize
) -> List<MetricMeasurement>?

/**
 * Which of a view's series appear, the one rule both aggregation paths apply so the chart, readout,
 * share image, widget and CSV agree: in selection order, drop the selections without data, then
 * keep the first [maxSeries]. [series] has one entry per selection, null when it has no data.
 *
 * While streaming, a selection with no data yet that is still being read ([pending]) may get data,
 * and would then take a slot ahead of every later series. So it holds its slot without showing:
 * a series appears only once nothing can displace it, and never disappears again. Once nothing is
 * pending the result is exactly the batch one.
 */
internal fun <T : Any> shownSeries(
    series: List<T?>,
    maxSeries: Int,
    pending: (index: Int) -> Boolean = { false }
): List<T> = buildList {
    var slotsHeld = 0
    for ((index, entry) in series.withIndex()) {
        if (slotsHeld == maxSeries) break
        if (entry != null) add(entry)
        if (entry != null || pending(index)) slotsHeld++
    }
}

class DefaultHealthDataAggregationEngine(
    private val measurementExtractor: HealthRecordMeasurementExtractor
) : HealthDataAggregationEngine {

    override fun windowStart(timeWindow: TimeWindow, now: Instant): Instant? {
        return when (timeWindow) {
            TimeWindow.HOURS_1 -> now.minus(1, ChronoUnit.HOURS)
            TimeWindow.HOURS_3 -> now.minus(3, ChronoUnit.HOURS)
            TimeWindow.HOURS_6 -> now.minus(6, ChronoUnit.HOURS)
            TimeWindow.HOURS_24 -> now.minus(24, ChronoUnit.HOURS)
            TimeWindow.DAYS_7 -> now.minus(7, ChronoUnit.DAYS)
            TimeWindow.DAYS_30 -> now.minus(30, ChronoUnit.DAYS)
            TimeWindow.DAYS_90 -> now.minus(90, ChronoUnit.DAYS)
            TimeWindow.YEAR_1 -> now.minus(365, ChronoUnit.DAYS)
            TimeWindow.ALL -> null
        }
    }

    override fun metricDefaultsFromView(view: DataView): MetricChartSettings {
        return MetricChartSettings(
            aggregation = view.chartSettings.aggregation,
            timeWindow = view.chartSettings.timeWindow,
            bucketSize = view.chartSettings.bucketSize,
            yAxisMode = view.chartSettings.yAxisMode,
            smoothing = view.chartSettings.smoothing,
            unitPreference = view.chartSettings.unitPreference,
            showMaxLabel = true,
            showMinLabel = false,
            rangeDisplay = view.chartSettings.rangeDisplay
        )
    }

    override fun aggregateMetricSeriesList(view: DataView, records: List<Record>): List<HealthDataModel.MetricSeries> {
        if (records.isEmpty()) return emptyList()
        val settings = view.chartSettings
        val zoneId = ZoneId.systemDefault()
        val viewWindowStart = windowStart(settings.timeWindow, Instant.now())

        val selectedMetrics = view.records.mapNotNull { selection ->
            val cls = PermissionsViewModel.classForFqn(selection.fqn)
                ?: return@mapNotNull null
            val baseLabel = PermissionsViewModel.recordLabel(cls)
            val label = measurementExtractor.metricLabel(cls, selection.metricKey) ?: baseLabel
            AggregationMetricSelection(
                selection = selection,
                recordClass = cls,
                label = label,
                metricKey = selection.metricKey,
                metricSettings = selection.metricSettings ?: metricDefaultsFromView(view)
            )
        }

        if (selectedMetrics.isEmpty()) return emptyList()

        val series = selectedMetrics
            .map { selection ->
                val measurements = records
                    .asSequence()
                    .filter { selection.recordClass.isInstance(it) }
                    .mapNotNull {
                        extractMeasurement(
                            record = it,
                            unitPreference = selection.metricSettings.unitPreference,
                            metricKey = selection.metricKey
                        )
                    }
                    .filter { measurement ->
                        viewWindowStart == null || !measurement.timestamp.isBefore(viewWindowStart)
                    }
                    .toList()
                if (measurements.isEmpty()) return@map null

                val mode = selection.metricSettings.aggregation
                val grouped = measurements
                    .groupBy {
                        toBucketInstant(it.timestamp, selection.metricSettings.bucketSize, zoneId)
                    }
                    .toSortedMap()
                val aggregated = grouped.map { (instant, values) ->
                    HealthDataModel.MetricPoint(
                        instant = instant,
                        value = aggregateValues(values = values.map { it.value }, mode = mode)
                    )
                }
                val band = bandFor(mode) {
                    grouped.mapValues { (_, values) ->
                        BucketAccumulator().apply { values.forEach { add(it.value, it.timestamp) } }
                    }
                }
                buildMetricSeries(
                    label = selection.label,
                    unit = measurements.firstNotNullOfOrNull { it.unitLabel },
                    aggregated = aggregated,
                    band = band,
                    peakValue = measurements.maxOf { it.value },
                    minValue = measurements.minOf { it.value },
                    averageValue = measurements.map { it.value }.average(),
                    settings = selection.metricSettings,
                    selection = selection.selection
                )
            }
        return shownSeries(series, HealthDataModel.MAX_CHART_SERIES)
    }

    override fun aggregateMetricSeries(view: DataView, records: List<Record>): HealthDataModel.MetricSeries? {
        return aggregateMetricSeriesList(view, records).firstOrNull()
    }

    override fun collectAggregatedSeries(
        view: DataView,
        start: Instant?,
        now: Instant,
        zoneId: ZoneId,
        maxSeries: Int,
        pageReader: suspend (
            cls: KClass<out Record>,
            start: Instant,
            end: Instant,
            onPage: (List<Record>) -> Unit
        ) -> Unit,
        dailyTotalsReader: DailyTotalsReader?
    ): Flow<List<HealthDataModel.MetricSeries>> = channelFlow {
        val selectedByType = view.records.mapNotNull { selection ->
            val cls = PermissionsViewModel.classForFqn(selection.fqn)
                ?: return@mapNotNull null
            val baseLabel = PermissionsViewModel.recordLabel(cls)
            val label = measurementExtractor.metricLabel(cls, selection.metricKey) ?: baseLabel
            StreamingMetricState(
                selection = selection,
                recordClass = cls,
                label = label,
                metricSettings = selection.metricSettings ?: metricDefaultsFromView(view),
                metricKey = selection.metricKey
            )
        }

        if (selectedByType.isEmpty()) {
            trySend(emptyList())
            return@channelFlow
        }

        val queryStart = start ?: Instant.EPOCH
        fun fold(metricState: StreamingMetricState, measurement: MetricMeasurement) {
            if (metricState.unit == null && !measurement.unitLabel.isNullOrBlank()) {
                metricState.unit = measurement.unitLabel
            }
            metricState.peakValue = max(metricState.peakValue ?: measurement.value, measurement.value)
            metricState.minValue = min(metricState.minValue ?: measurement.value, measurement.value)
            metricState.readingSum += measurement.value
            metricState.readingCount += 1
            val bucketInstant = toBucketInstant(
                measurement.timestamp,
                metricState.metricSettings.bucketSize,
                zoneId
            )
            metricState.buckets.getOrPut(bucketInstant) { BucketAccumulator() }
                .add(measurement.value, measurement.timestamp)
        }

        /**
         * Serves a series from Health Connect's daily totals when [dailyTotalsReader] can,
         * returning false when the series still needs raw records. Each day's total is one value
         * in its chart bucket, so SUM charts the bucket's total and AVERAGE/MIN/MAX the average,
         * smallest and largest day in it. Days are stamped at local midnight, which may precede
         * [start], so they are not window-filtered: the first day is a whole day.
         *
         * Max/min are the highest and lowest plotted bucket — single records do not exist here —
         * and min skips the bucket still in progress, whose total is partial. A failed read counts
         * as served (an empty series): retrying it as a full raw scan would spend far more of the
         * same read quota.
         */
        suspend fun foldDailyTotals(metricState: StreamingMetricState): Boolean {
            if (dailyTotalsReader == null) return false
            try {
                val bucketSize = metricState.metricSettings.bucketSize
                val totals = dailyTotalsReader(metricState.recordClass, queryStart, now, bucketSize)
                    ?: return false
                metricState.fromDailyTotals = true
                totals.forEach { fold(metricState, it) }
                val mode = metricState.metricSettings.aggregation
                val plotted = metricState.buckets.mapValues { (_, bucket) -> bucket.aggregated(mode) }
                val inProgress = toBucketInstant(now, bucketSize, zoneId)
                metricState.peakValue = plotted.values.maxOrNull()
                metricState.minValue = plotted.filterKeys { it != inProgress }.values.minOrNull()
                    ?: plotted.values.minOrNull()
            } catch (exception: Exception) {
                if (exception is CancellationException) {
                    throw exception
                }
                // Log the kind of failure, never the throwable. See errorLabel in StorageJson.kt.
                Log.w(
                    LOG_TAG,
                    "Failed to read totals for ${metricState.recordClass.simpleName} (${exception.errorLabel()})"
                )
            }
            metricState.read = true
            trySend(buildStreamingSeries(selectedByType, maxSeries))
            return true
        }

        /** Already behind [maxSeries] series with data, so nothing [metricState] reads could show. */
        fun crowdedOut(metricState: StreamingMetricState) =
            selectedByType.takeWhile { it !== metricState }.count { it.buckets.isNotEmpty() } >= maxSeries

        selectedByType.groupBy { it.recordClass }.forEach { (recordClass, statesForClass) ->
            val (skipped, wanted) = statesForClass.partition(::crowdedOut)
            skipped.forEach { it.read = true }
            val rawStates = wanted.filterNot { foldDailyTotals(it) }
            if (rawStates.isEmpty()) return@forEach
            try {
                pageReader(recordClass, queryStart, now) { pageRecords ->
                    pageRecords.forEach { record ->
                        rawStates.forEach { metricState ->
                            val measurement = extractMeasurement(
                                record = record,
                                unitPreference = metricState.metricSettings.unitPreference,
                                metricKey = metricState.metricKey
                            ) ?: return@forEach
                            if (start != null && measurement.timestamp.isBefore(start)) {
                                return@forEach
                            }
                            fold(metricState, measurement)
                        }
                    }
                    trySend(buildStreamingSeries(selectedByType, maxSeries))
                }
            } catch (exception: Exception) {
                if (exception is CancellationException) {
                    throw exception
                }
                // Log the kind of failure, never the throwable. See errorLabel in StorageJson.kt.
                Log.w(
                    LOG_TAG,
                    "Failed to read aggregation data for ${recordClass.simpleName} (${exception.errorLabel()})"
                )
            }
            rawStates.forEach { it.read = true }
        }
        send(buildStreamingSeries(selectedByType, maxSeries))
    }

    companion object {
        private const val LOG_TAG = "HealthDataAggregation"
    }

    /**
     * The start [Instant] of the bucket that [timestamp] falls into, truncating to the bucket's
     * granularity in [zoneId]. Day/week/month truncation happens on the calendar (so a bucket is a
     * real local day/week/month, not a fixed 24h/168h slice) which keeps it correct across DST: the
     * result is re-resolved to an instant from the local date-time, so a bucket boundary is the
     * local midnight even when that day is 23 or 25 hours long. Hour/minute truncate the local
     * time-of-day the same way.
     */
    override fun toBucketInstant(timestamp: Instant, bucketSize: BucketSize, zoneId: ZoneId): Instant {
        val local = timestamp.atZone(zoneId)
        val truncated = when (bucketSize) {
            BucketSize.MINUTE -> local.truncatedTo(ChronoUnit.MINUTES)
            BucketSize.HOUR -> local.truncatedTo(ChronoUnit.HOURS)
            BucketSize.DAY -> local.toLocalDate().atStartOfDay(zoneId)
            BucketSize.WEEK -> local.toLocalDate().with(DayOfWeek.MONDAY).atStartOfDay(zoneId)
            BucketSize.MONTH -> local.toLocalDate().withDayOfMonth(1).atStartOfDay(zoneId)
        }
        return truncated.toInstant()
    }

    override fun aggregateValues(values: List<Double>, mode: AggregationMode): Double {
        if (values.isEmpty()) return 0.0
        return when (mode) {
            // MIN_MAX_AVG plots the average as its line; the min/max form the band around it.
            AggregationMode.AVERAGE, AggregationMode.MIN_MAX_AVG -> values.average()
            AggregationMode.SUM -> values.sum()
            AggregationMode.MIN -> values.minOrNull() ?: 0.0
            AggregationMode.MAX -> values.maxOrNull() ?: 0.0
        }
    }

    override fun smooth3(points: List<HealthDataModel.MetricPoint>): List<HealthDataModel.MetricPoint> {
        if (points.size < 3) return points
        return points.mapIndexed { index, point ->
            val from = (index - 1).coerceAtLeast(0)
            val to = (index + 1).coerceAtMost(points.lastIndex)
            val average = points.subList(from, to + 1).map { it.value }.average()
            point.copy(value = average)
        }
    }

    private fun extractMeasurement(
        record: Record,
        unitPreference: UnitPreference,
        metricKey: String?
    ): MetricMeasurement? {
        return measurementExtractor.extractMeasurement(record, unitPreference, metricKey)
    }

    private fun buildStreamingSeries(
        states: List<StreamingMetricState>,
        maxSeries: Int
    ): List<HealthDataModel.MetricSeries> {
        val series = states.map { state ->
            if (state.buckets.isEmpty()) return@map null
            val mode = state.metricSettings.aggregation
            val instants = state.buckets.keys.toList()
            val aggregated = instants.map { instant ->
                HealthDataModel.MetricPoint(instant = instant, value = state.buckets.getValue(instant).aggregated(mode))
            }
            val band = bandFor(mode) { state.buckets }
            buildMetricSeries(
                label = state.label,
                unit = state.unit,
                aggregated = aggregated,
                band = band,
                peakValue = state.peakValue ?: 0.0,
                minValue = state.minValue ?: 0.0,
                averageValue = state.readingSum / state.readingCount,
                settings = state.metricSettings,
                fromDailyTotals = state.fromDailyTotals,
                selection = state.selection
            )
        }
        return shownSeries(series, maxSeries) { index -> !states[index].read }
    }

    /** A min/max/avg series' per-bucket envelope, and when each bucket's max and min were read. */
    private class Band(
        val min: List<HealthDataModel.MetricPoint>,
        val max: List<HealthDataModel.MetricPoint>,
        val times: List<HealthDataModel.BandExtremeTimes>
    )

    /**
     * For [AggregationMode.MIN_MAX_AVG] materializes the per-bucket envelope from [buckets] (in
     * bucket order); null for every other mode. Kept in one place so the streaming and the batch
     * aggregation paths produce identical band shapes.
     */
    private inline fun bandFor(mode: AggregationMode, buckets: () -> Map<Instant, BucketAccumulator>): Band? {
        if (mode != AggregationMode.MIN_MAX_AVG) return null
        val entries = buckets().entries
        return Band(
            min = entries.map { (instant, bucket) -> HealthDataModel.MetricPoint(instant, bucket.min) },
            max = entries.map { (instant, bucket) -> HealthDataModel.MetricPoint(instant, bucket.max) },
            times = entries.map { (_, bucket) -> HealthDataModel.BandExtremeTimes(bucket.maxAt, bucket.minAt) }
        )
    }

    /**
     * Assembles a [HealthDataModel.MetricSeries], applying the configured smoothing uniformly to
     * the avg line and (when present) both band edges so the envelope stays aligned with the line.
     */
    private fun buildMetricSeries(
        label: String,
        unit: String?,
        aggregated: List<HealthDataModel.MetricPoint>,
        band: Band?,
        peakValue: Double,
        minValue: Double,
        averageValue: Double,
        settings: MetricChartSettings,
        selection: RecordSelection,
        fromDailyTotals: Boolean = false
    ): HealthDataModel.MetricSeries {
        fun applySmoothing(points: List<HealthDataModel.MetricPoint>): List<HealthDataModel.MetricPoint> =
            when (settings.smoothing) {
                com.monkopedia.healthdisconnect.model.SmoothingMode.OFF -> points
                com.monkopedia.healthdisconnect.model.SmoothingMode.MOVING_AVERAGE_3 -> smooth3(points)
            }
        return HealthDataModel.MetricSeries(
            label = label,
            unit = unit,
            points = applySmoothing(aggregated),
            peakValueInWindow = peakValue,
            minValueInWindow = minValue,
            averageInWindow = averageValue,
            showMaxLabel = settings.showMaxLabel,
            showMinLabel = settings.showMinLabel,
            yAxisMode = settings.yAxisMode,
            bandMin = band?.min?.let(::applySmoothing),
            bandMax = band?.max?.let(::applySmoothing),
            // A smoothed edge averages neighbouring buckets, so no reading has its value; a day
            // bucket of daily totals holds one value, the day itself.
            bandTimes = band?.times?.takeIf {
                settings.smoothing == com.monkopedia.healthdisconnect.model.SmoothingMode.OFF &&
                    !(fromDailyTotals && settings.bucketSize == BucketSize.DAY)
            },
            bandTimesAreDays = fromDailyTotals,
            bucketSize = settings.bucketSize,
            aggregation = settings.aggregation,
            selection = selection
        )
    }

    private class BucketAccumulator {
        var sum = 0.0
        var count = 0
        var min = Double.POSITIVE_INFINITY
        var max = Double.NEGATIVE_INFINITY

        /** When [min] and [max] were read; the earliest such reading on a tie. */
        var minAt: Instant = Instant.MAX
        var maxAt: Instant = Instant.MAX

        fun add(value: Double, at: Instant) {
            sum += value
            count += 1
            if (value < min || (value == min && at < minAt)) {
                min = value
                minAt = at
            }
            if (value > max || (value == max && at < maxAt)) {
                max = value
                maxAt = at
            }
        }

        fun aggregated(mode: AggregationMode): Double {
            if (count == 0) return 0.0
            return when (mode) {
                // MIN_MAX_AVG plots the average as its line; the min/max form the band around it.
                AggregationMode.AVERAGE, AggregationMode.MIN_MAX_AVG -> sum / count
                AggregationMode.SUM -> sum
                AggregationMode.MIN -> min
                AggregationMode.MAX -> max
            }
        }
    }

    private data class StreamingMetricState(
        val selection: RecordSelection,
        val recordClass: KClass<out Record>,
        val label: String,
        val metricSettings: MetricChartSettings,
        val metricKey: String?,
        var unit: String? = null,
        var peakValue: Double? = null,
        var minValue: Double? = null,
        val buckets: TreeMap<Instant, BucketAccumulator> = TreeMap(),
        /** Every reading folded, for the window's reading-weighted average. */
        var readingSum: Double = 0.0,
        var readingCount: Int = 0,
        /** Served from Health Connect's daily totals: each value is a whole day, not a reading. */
        var fromDailyTotals: Boolean = false,
        /** Finished reading (or skipped): no more data can arrive, so an empty series stays empty. */
        var read: Boolean = false
    )

    private data class AggregationMetricSelection(
        val selection: RecordSelection,
        val recordClass: KClass<out Record>,
        val label: String,
        val metricKey: String?,
        val metricSettings: MetricChartSettings
    )
}
