package com.monkopedia.healthdisconnect

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalBodyTemperatureRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Velocity
import com.monkopedia.healthdisconnect.model.DataView
import com.monkopedia.healthdisconnect.model.RecordSelection

enum class EntriesExportMode {
    AGGREGATED,
    RAW
}

/**
 * [issues] fill the trailing [EXPORT_ISSUE_COLUMNS] of every row, which are blank for a complete
 * export.
 */
fun buildAggregatedEntriesCsv(
    view: DataView,
    seriesList: List<HealthDataModel.MetricSeries>,
    issues: HealthDataModel.ChartLoadIssues = HealthDataModel.ChartLoadIssues()
): String {
    val issueCells = issues.toCsvCells()
    val rows = mutableListOf<List<String>>()
    rows += listOf(
        "view_id",
        "view_type",
        "series_index",
        "record_fqn",
        "series_label",
        "series_unit",
        "bucket_timestamp",
        "value",
        "min_value",
        "max_value",
        "peak_value_in_window",
        "time_window",
        "chart_type",
        "background_style",
        "aggregation",
        "bucket_size",
        "y_axis_mode",
        "smoothing",
        "unit_preference",
        "show_data_points"
    ) + EXPORT_ISSUE_COLUMNS

    seriesList.forEachIndexed { index, series ->
        // Each series names its own selection: a metric with no data has no series, so pairing
        // them with view.records by index would describe later series as an earlier metric.
        val selection = series.selection
        val settings = metricSettingsForExport(view, selection)
        if (series.points.isEmpty()) {
            rows += listOf(
                view.id.toString(),
                view.type.name,
                index.toString(),
                selection?.fqn.orEmpty(),
                series.label,
                series.unit.orEmpty(),
                "",
                "",
                "",
                "",
                series.peakValueInWindow.toString(),
                view.chartSettings.timeWindow.name,
                view.chartSettings.chartType.name,
                view.chartSettings.backgroundStyle.name,
                settings.aggregation,
                settings.bucketSize,
                settings.yAxisMode,
                settings.smoothing,
                settings.unitPreference,
                view.chartSettings.showDataPoints.toString()
            ) + issueCells
        } else {
            series.points.forEachIndexed { pointIndex, point ->
                // Populated only for min/max/avg (the band edges align 1:1 with points); blank
                // otherwise so we never silently drop the min/max a min/max/avg series carries.
                val minValue = series.bandMin?.getOrNull(pointIndex)?.value?.toString().orEmpty()
                val maxValue = series.bandMax?.getOrNull(pointIndex)?.value?.toString().orEmpty()
                rows += listOf(
                    view.id.toString(),
                    view.type.name,
                    index.toString(),
                    selection?.fqn.orEmpty(),
                    series.label,
                    series.unit.orEmpty(),
                    point.instant.toString(),
                    point.value.toString(),
                    minValue,
                    maxValue,
                    series.peakValueInWindow.toString(),
                    view.chartSettings.timeWindow.name,
                    view.chartSettings.chartType.name,
                    view.chartSettings.backgroundStyle.name,
                    settings.aggregation,
                    settings.bucketSize,
                    settings.yAxisMode,
                    settings.smoothing,
                    settings.unitPreference,
                    view.chartSettings.showDataPoints.toString()
                ) + issueCells
            }
        }
    }

    return rows.toCsvText()
}

/**
 * [includeSamples] adds the `Samples` column (every sample of a speed, power or cadence record).
 * It is opt-in because a long workout's cell overflows common spreadsheet apps' cell limits.
 * [issues] fill the trailing [EXPORT_ISSUE_COLUMNS] of every row, which are blank for a complete
 * export.
 */
fun buildRawEntriesCsv(
    records: List<Record>,
    includeSamples: Boolean = false,
    issues: HealthDataModel.ChartLoadIssues = HealthDataModel.ChartLoadIssues()
): String {
    val rowMaps = records.map { record ->
        val values = exportGetterValues(record, includeSamples)
        ExportRow(
            record = record,
            timestamp = recordTimestampIso(record),
            dataOrigin = record.metadata.dataOrigin.packageName,
            device = formatDevice(record.metadata.device),
            values = values
        )
    }
    // Columns that predate #129 keep their sorted order; newer ones follow them, also sorted, so a
    // parser written against an older export still finds its columns where it expects them.
    val dynamicHeaders = rowMaps
        .flatMap { it.values.keys }
        .distinct()
        .sortedWith(compareBy<String> { it !in PRE_129_RAW_COLUMNS }.thenBy { it })
    // Only surface a provenance column when it actually distinguishes rows; a single
    // static source (or none) adds noise without information.
    val includeDataOrigin = rowMaps.map { it.dataOrigin }.distinct().size > 1
    val includeDevice = rowMaps.map { it.device }.distinct().size > 1
    val provenanceHeaders = buildList {
        if (includeDataOrigin) add("data_origin")
        if (includeDevice) add("device")
    }
    val header = listOf("record_type", "record_fqn", "timestamp") +
        provenanceHeaders + dynamicHeaders + EXPORT_ISSUE_COLUMNS
    val issueCells = issues.toCsvCells()
    val rows = mutableListOf<List<String>>()
    rows.add(header)
    rowMaps.forEach { row ->
        rows.add(buildList {
            add(row.record::class.simpleName ?: "Record")
            add(row.record::class.qualifiedName.orEmpty())
            add(row.timestamp.orEmpty())
            if (includeDataOrigin) add(row.dataOrigin)
            if (includeDevice) add(row.device)
            dynamicHeaders.forEach { key ->
                add(row.values[key].orEmpty())
            }
            addAll(issueCells)
        })
    }
    return rows.toCsvText()
}

/**
 * Why an export may hold less than the view's time window: `data_since`, the start of the data
 * when a record cap cut it short ([HealthDataModel.ChartLoadIssues.truncatedSince]), and
 * `read_failure`, the [HealthDataModel.ReadFailure] of a read that failed (issue #114).
 */
private val EXPORT_ISSUE_COLUMNS = listOf("data_since", "read_failure")

private fun HealthDataModel.ChartLoadIssues.toCsvCells(): List<String> =
    listOf(truncatedSince?.toString().orEmpty(), readFailure?.name.orEmpty())

/**
 * The value columns the raw export could emit before #129. Frozen: never add to it. Any column not
 * listed here is appended after these in the header, so existing column positions never move.
 */
private val PRE_129_RAW_COLUMNS = setOf(
    "AvgBpm", "BasalMetabolicRate", "BeatsPerMinute", "BodyPosition", "Count", "Diastolic",
    "DietaryFiber", "Distance", "Elevation", "EndTime", "Energy", "ExerciseType", "Floors",
    "HeartRateVariabilityMillis", "Height", "Level", "Mass", "MealType", "MeasurementLocation",
    "Name", "Percentage", "Protein", "Rate", "RelationToMeal", "SamplesCount", "SpecimenSource",
    "StagesCount", "StartTime", "Sugar", "Systolic", "Temperature", "TotalCarbohydrate",
    "TotalFat", "Volume", "Vo2MillilitersPerMinuteKilogram", "Weight"
)

private data class ExportRow(
    val record: Record,
    val timestamp: String?,
    val dataOrigin: String,
    val device: String,
    val values: Map<String, String>
)

private fun formatDevice(device: Device?): String {
    if (device == null) return ""
    val typeName = deviceTypeName(device.type)
    return listOfNotNull(
        device.manufacturer?.takeIf { it.isNotBlank() },
        device.model?.takeIf { it.isNotBlank() },
        typeName
    ).joinToString(" ")
}

private fun deviceTypeName(type: Int): String? = when (type) {
    Device.TYPE_WATCH -> "watch"
    Device.TYPE_PHONE -> "phone"
    Device.TYPE_SCALE -> "scale"
    Device.TYPE_RING -> "ring"
    Device.TYPE_HEAD_MOUNTED -> "head_mounted"
    Device.TYPE_FITNESS_BAND -> "fitness_band"
    Device.TYPE_CHEST_STRAP -> "chest_strap"
    Device.TYPE_SMART_DISPLAY -> "smart_display"
    else -> null
}

private data class MetricExportSettings(
    val aggregation: String,
    val bucketSize: String,
    val yAxisMode: String,
    val smoothing: String,
    val unitPreference: String
)

private fun metricSettingsForExport(
    view: DataView,
    selection: RecordSelection?
): MetricExportSettings {
    val metricSettings = selection?.metricSettings
    return MetricExportSettings(
        aggregation = (metricSettings?.aggregation ?: view.chartSettings.aggregation).name,
        bucketSize = (metricSettings?.bucketSize ?: view.chartSettings.bucketSize).name,
        yAxisMode = (metricSettings?.yAxisMode ?: view.chartSettings.yAxisMode).name,
        smoothing = (metricSettings?.smoothing ?: view.chartSettings.smoothing).name,
        unitPreference = (metricSettings?.unitPreference ?: view.chartSettings.unitPreference).name
    )
}

private fun exportGetterValues(record: Record, includeSamples: Boolean): Map<String, String> {
    return when (record) {
        is WeightRecord -> mapOf("Weight" to record.weight.toString())
        is StepsRecord -> mapOf("Count" to record.count.toString())
        is DistanceRecord -> mapOf("Distance" to record.distance.toString())
        is BloodGlucoseRecord -> mapOf("Level" to record.level.toString(), "SpecimenSource" to record.specimenSource.toString(), "MealType" to record.mealType.toString(), "RelationToMeal" to record.relationToMeal.toString())
        is BloodPressureRecord -> mapOf("Systolic" to record.systolic.toString(), "Diastolic" to record.diastolic.toString(), "BodyPosition" to record.bodyPosition.toString(), "MeasurementLocation" to record.measurementLocation.toString())
        is TotalCaloriesBurnedRecord -> mapOf("Energy" to record.energy.toString())
        is ActiveCaloriesBurnedRecord -> mapOf("Energy" to record.energy.toString())
        is SleepSessionRecord -> mapOf("StartTime" to record.startTime.toString(), "EndTime" to record.endTime.toString(), "StagesCount" to record.stages.size.toString())
        is NutritionRecord -> buildMap {
            record.energy?.let { put("Energy", it.toString()) }
            record.energyFromFat?.let { put("EnergyFromFat", it.toString()) }
            NUTRITION_NUTRIENTS.forEach { nutrient ->
                nutrient.select(record)?.let { put(nutrient.sourceField, it.toString()) }
            }
            record.name?.let { put("Name", it) }
        }
        is HeartRateRecord -> mapOf("SamplesCount" to record.samples.size.toString(), "AvgBpm" to if (record.samples.isEmpty()) "" else record.samples.map { it.beatsPerMinute.toDouble() }.average().toString())
        is BodyFatRecord -> mapOf("Percentage" to record.percentage.toString())
        is BodyTemperatureRecord -> mapOf("Temperature" to record.temperature.toString(), "MeasurementLocation" to record.measurementLocation.toString())
        is BasalBodyTemperatureRecord -> mapOf("Temperature" to record.temperature.toString(), "MeasurementLocation" to record.measurementLocation.toString())
        is BasalMetabolicRateRecord -> mapOf("BasalMetabolicRate" to record.basalMetabolicRate.toString())
        is HeightRecord -> mapOf("Height" to record.height.toString())
        is BodyWaterMassRecord -> mapOf("Mass" to record.mass.toString())
        is BoneMassRecord -> mapOf("Mass" to record.mass.toString())
        is LeanBodyMassRecord -> mapOf("Mass" to record.mass.toString())
        is OxygenSaturationRecord -> mapOf("Percentage" to record.percentage.toString())
        is RespiratoryRateRecord -> mapOf("Rate" to record.rate.toString())
        is RestingHeartRateRecord -> mapOf("BeatsPerMinute" to record.beatsPerMinute.toString())
        is Vo2MaxRecord -> mapOf("Vo2MillilitersPerMinuteKilogram" to record.vo2MillilitersPerMinuteKilogram.toString())
        is HeartRateVariabilityRmssdRecord -> mapOf("HeartRateVariabilityMillis" to record.heartRateVariabilityMillis.toString())
        is FloorsClimbedRecord -> mapOf("Floors" to record.floors.toString())
        is HydrationRecord -> mapOf("Volume" to record.volume.toString())
        is ElevationGainedRecord -> mapOf("Elevation" to record.elevation.toString())
        is ExerciseSessionRecord -> mapOf("ExerciseType" to record.exerciseType.toString())
        is WheelchairPushesRecord -> mapOf("Count" to record.count.toString())
        is SpeedRecord -> sampleSeriesValues(
            record.samples.map { it.time to it.speed.inMetersPerSecond },
            "AvgSpeed",
            includeSamples
        ) { Velocity.metersPerSecond(it) }
        is PowerRecord -> sampleSeriesValues(
            record.samples.map { it.time to it.power.inWatts },
            "AvgPower",
            includeSamples
        ) { Power.watts(it) }
        is StepsCadenceRecord ->
            sampleSeriesValues(record.samples.map { it.time to it.rate }, "AvgRate", includeSamples)
        is CyclingPedalingCadenceRecord -> sampleSeriesValues(
            record.samples.map { it.time to it.revolutionsPerMinute },
            "AvgRevolutionsPerMinute",
            includeSamples
        )
        is MenstruationPeriodRecord -> mapOf("StartTime" to record.startTime.toString(), "EndTime" to record.endTime.toString())
        else -> emptyMap()
    }
}

/**
 * Columns for a sample-series record: the sample count, the average the chart plots and, when
 * [includeSamples], every sample as `time=value`, `;`-separated, in record order. [samples] are
 * already in one unit and [format] renders the average and every sample in it, so a record whose
 * samples were written in mixed units still exports one unit throughout.
 */
private fun sampleSeriesValues(
    samples: List<Pair<java.time.Instant, Double>>,
    averageColumn: String,
    includeSamples: Boolean,
    format: (Double) -> Any = { it }
): Map<String, String> = buildMap {
    put("SamplesCount", samples.size.toString())
    put(averageColumn, if (samples.isEmpty()) "" else format(samples.map { it.second }.average()).toString())
    if (includeSamples) {
        put("Samples", samples.joinToString(";") { (time, value) -> "$time=${format(value)}" })
    }
}

private fun recordTimestampIso(record: Record): String? {
    return recordTimestamp(record)?.toString()
}

private fun List<List<String>>.toCsvText(): String {
    return joinToString(separator = "\n") { row ->
        row.joinToString(separator = ",") { csvEscape(it) }
    }
}

private fun csvEscape(value: String): String {
    val requiresQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
    if (!requiresQuotes) return value
    return "\"${value.replace("\"", "\"\"")}\""
}
