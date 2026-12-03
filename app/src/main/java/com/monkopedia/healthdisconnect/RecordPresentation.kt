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
import androidx.health.connect.client.records.CervicalMucusRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.IntermenstrualBleedingRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OvulationTestRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SexualActivityRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import com.monkopedia.healthdisconnect.model.UnitPreference
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.roundToInt

fun formatAxisValue(value: Double): String {
    if (!value.isFinite()) return value.toString()
    if (value == 0.0) return "0"
    val rounded = roundToSignificantFigures(value, significantFigures = 3)
    val normalized = if (rounded == -0.0) 0.0 else rounded
    return BigDecimal.valueOf(normalized).stripTrailingZeros().toPlainString()
}

fun formatValueWithUnit(value: Double, unit: String?): String {
    val normalizedUnit = unit?.trim().takeUnless { it.isNullOrBlank() } ?: return formatAxisValue(value)
    if (isMinuteUnit(normalizedUnit)) {
        return formatMinutesWithUnit(value)
    }
    val abbreviatedUnit = abbreviateUnit(normalizedUnit)
    if (abbreviatedUnit == "%") {
        return "${formatAxisValue(value)}%"
    }
    return "${formatAxisValue(value)} $abbreviatedUnit"
}

/**
 * [value] with [unit] for reading off an exact number (the chart readout, the entries list and
 * Entry Details), unlike [formatValueWithUnit]'s 3 significant figures for axis labels. Locale
 * digit grouping, never scientific notation; whole numbers stay exact (`52,340 ct`). A fractional
 * value keeps at least 3 significant figures and at least the unit's natural precision, up to
 * [MAX_FRACTION_DIGITS] decimals with trailing zeros trimmed: `0.04 km`, `1.234 km`, `2.85 kg`,
 * `72.4 kg`, `0.25 L`.
 */
fun formatExactValueWithUnit(value: Double, unit: String?): String {
    val normalizedUnit = unit?.trim().takeUnless { it.isNullOrBlank() }
    if (normalizedUnit != null && isMinuteUnit(normalizedUnit)) return formatMinutesWithUnit(value)
    val abbreviatedUnit = normalizedUnit?.let(::abbreviateUnit)
    val fractionDigits = if (!value.isFinite() || value == floor(value)) {
        0
    } else {
        val integerDigits = floor(log10(abs(value))).toInt() + 1
        (3 - integerDigits).coerceIn(naturalFractionDigits(abbreviatedUnit), MAX_FRACTION_DIGITS)
    }
    // Round before formatting so -0.0 and tiny negatives that round to zero print as "0" in every
    // locale, whatever minus sign the locale uses.
    val normalizedValue = if (value.isFinite() &&
        BigDecimal.valueOf(value).setScale(fractionDigits, RoundingMode.HALF_UP).signum() == 0
    ) {
        0.0
    } else {
        value
    }
    val format = java.text.NumberFormat.getNumberInstance().apply {
        maximumFractionDigits = fractionDigits
        roundingMode = RoundingMode.HALF_UP
    }
    val number = format.format(normalizedValue)
    return when (abbreviatedUnit) {
        null -> number
        "%" -> "$number%"
        else -> "$number $abbreviatedUnit"
    }
}

private const val MAX_FRACTION_DIGITS = 3

/** Decimals a reading in [unit] naturally carries: none for counted units, metres for km and mi. */
private fun naturalFractionDigits(unit: String?): Int = when (unit) {
    "ct", "bpm", "rpm", "kcal", "cal", "kJ", "J", "mmHg", "mg/dL", "mg", "mcg", "mL", "m" -> 0
    "km", "mi" -> 3
    else -> 1
}

/**
 * Entry Details (and the copied clipboard text) for [record].
 *
 * When [unitPreference] / [metricKey] match a view selection, the primary measurement field is
 * formatted with the same extractor path as the entries list, so glucose reads mmol/L in both
 * places under a metric view rather than mmol/L in the list and mg/dL in details.
 */
fun recordDetailsText(
    record: Record,
    unitPreference: UnitPreference = UnitPreference.AUTO,
    measurementExtractor: HealthRecordMeasurementExtractor = DefaultHealthRecordMeasurementExtractor(),
    metricKey: String? = null
): String {
    val lines = mutableListOf<String>()
    lines += "Type: ${record::class.simpleName ?: "Record"}"
    val fields = recordDetailFields(record, unitPreference, measurementExtractor, metricKey)
    if (fields.isNotEmpty()) {
        lines += ""
        fields.forEach { (name, value) ->
            lines += "$name: ${formatDetailValue(value)}"
        }
    }
    return lines.joinToString("\n")
}

fun recordTimestamp(record: Record): Instant? {
    return when (record) {
        is WeightRecord -> record.time
        is BloodGlucoseRecord -> record.time
        is BloodPressureRecord -> record.time
        is BodyFatRecord -> record.time
        is BodyTemperatureRecord -> record.time
        is BasalBodyTemperatureRecord -> record.time
        is BasalMetabolicRateRecord -> record.time
        is BodyWaterMassRecord -> record.time
        is BoneMassRecord -> record.time
        is HeightRecord -> record.time
        is LeanBodyMassRecord -> record.time
        is OxygenSaturationRecord -> record.time
        is RespiratoryRateRecord -> record.time
        is RestingHeartRateRecord -> record.time
        is Vo2MaxRecord -> record.time
        is HeartRateVariabilityRmssdRecord -> record.time
        is CervicalMucusRecord -> record.time
        is MenstruationFlowRecord -> record.time
        is OvulationTestRecord -> record.time
        is IntermenstrualBleedingRecord -> record.time
        is SexualActivityRecord -> record.time
        is StepsRecord -> record.startTime
        is DistanceRecord -> record.startTime
        is TotalCaloriesBurnedRecord -> record.startTime
        is ActiveCaloriesBurnedRecord -> record.startTime
        is SleepSessionRecord -> record.startTime
        is NutritionRecord -> record.startTime
        is ExerciseSessionRecord -> record.startTime
        is FloorsClimbedRecord -> record.startTime
        is HydrationRecord -> record.startTime
        is ElevationGainedRecord -> record.startTime
        is HeartRateRecord -> record.startTime
        is SpeedRecord -> record.startTime
        is PowerRecord -> record.startTime
        is StepsCadenceRecord -> record.startTime
        is CyclingPedalingCadenceRecord -> record.startTime
        is WheelchairPushesRecord -> record.startTime
        is MenstruationPeriodRecord -> record.startTime
        else -> null
    }
}

fun recordTimestampLabel(record: Record): String? = recordTimestamp(record)?.let(::formatInstant)

private fun formatInstant(instant: Instant): String =
    instant.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a"))

fun recordPrimaryValueLabel(record: Record): String? {
    return when (record) {
        is WeightRecord -> formatExactValueWithUnit(record.weight.inKilograms, "kg")
        is StepsRecord -> formatExactValueWithUnit(record.count.toDouble(), null)
        is DistanceRecord -> formatExactValueWithUnit(record.distance.inKilometers, "km")
        is BloodGlucoseRecord -> formatExactValueWithUnit(record.level.inMilligramsPerDeciliter, "mg/dL")
        is BloodPressureRecord -> "${formatExactValueWithUnit(record.systolic.inMillimetersOfMercury, null)}/${formatExactValueWithUnit(record.diastolic.inMillimetersOfMercury, "mmHg")}"
        is TotalCaloriesBurnedRecord -> formatExactValueWithUnit(record.energy.inKilocalories, "kcal")
        is ActiveCaloriesBurnedRecord -> formatExactValueWithUnit(record.energy.inKilocalories, "kcal")
        is SleepSessionRecord -> {
            if (record.endTime.isBefore(record.startTime)) null
            else formatExactValueWithUnit(ChronoUnit.SECONDS.between(record.startTime, record.endTime).toDouble() / 60.0, "minutes")
        }
        is NutritionRecord -> record.energy?.let { formatExactValueWithUnit(it.inKilocalories, "kcal") }
        is HeartRateRecord -> if (record.samples.isEmpty()) null else formatExactValueWithUnit(record.samples.map { it.beatsPerMinute.toDouble() }.average(), "bpm")
        is BodyFatRecord -> formatExactValueWithUnit(record.percentage.value, "%")
        is BodyTemperatureRecord -> formatExactValueWithUnit(record.temperature.inCelsius, "celsius")
        is BasalBodyTemperatureRecord -> formatExactValueWithUnit(record.temperature.inCelsius, "celsius")
        is BasalMetabolicRateRecord -> formatExactValueWithUnit(record.basalMetabolicRate.inWatts, "watts")
        is HeightRecord -> formatExactValueWithUnit(record.height.inMeters * 100.0, "cm")
        is OxygenSaturationRecord -> formatExactValueWithUnit(record.percentage.value, "%")
        is RespiratoryRateRecord -> formatExactValueWithUnit(record.rate, "breaths/min")
        is RestingHeartRateRecord -> "${record.beatsPerMinute} bpm"
        is Vo2MaxRecord -> formatExactValueWithUnit(record.vo2MillilitersPerMinuteKilogram, "mL/min/kg")
        is HeartRateVariabilityRmssdRecord -> formatExactValueWithUnit(record.heartRateVariabilityMillis, "ms")
        is FloorsClimbedRecord -> formatExactValueWithUnit(record.floors, "floors")
        is HydrationRecord -> formatExactValueWithUnit(record.volume.inLiters, "liters")
        is BodyWaterMassRecord -> formatExactValueWithUnit(record.mass.inKilograms, "kg")
        is BoneMassRecord -> formatExactValueWithUnit(record.mass.inKilograms, "kg")
        is LeanBodyMassRecord -> formatExactValueWithUnit(record.mass.inKilograms, "kg")
        is ElevationGainedRecord -> formatExactValueWithUnit(record.elevation.inMeters, "meters")
        is WheelchairPushesRecord -> formatExactValueWithUnit(record.count.toDouble(), null)
        is SpeedRecord -> if (record.samples.isEmpty()) null else formatExactValueWithUnit(record.samples.map { it.speed.inKilometersPerHour }.average(), "km/h")
        is PowerRecord -> if (record.samples.isEmpty()) null else formatExactValueWithUnit(record.samples.map { it.power.inWatts }.average(), "watts")
        is StepsCadenceRecord -> if (record.samples.isEmpty()) null else formatExactValueWithUnit(record.samples.map { it.rate }.average(), "steps/min")
        is CyclingPedalingCadenceRecord -> if (record.samples.isEmpty()) null else formatExactValueWithUnit(record.samples.map { it.revolutionsPerMinute }.average(), "rpm")
        is ExerciseSessionRecord -> {
            if (record.endTime.isBefore(record.startTime)) null
            else formatExactValueWithUnit(ChronoUnit.SECONDS.between(record.startTime, record.endTime).toDouble() / 60.0, "minutes")
        }
        is MenstruationPeriodRecord -> {
            if (record.endTime.isBefore(record.startTime)) null
            else formatExactValueWithUnit(ChronoUnit.SECONDS.between(record.startTime, record.endTime).toDouble() / 60.0, "minutes")
        }
        else -> null
    }
}

private fun recordDetailFields(
    record: Record,
    unitPreference: UnitPreference,
    measurementExtractor: HealthRecordMeasurementExtractor,
    metricKey: String?
): List<Pair<String, Any>> {
    val base = recordDetailFieldsFixedUnits(record)
    val measurement = measurementExtractor.extractMeasurement(record, unitPreference, metricKey)
        ?: return base
    val formatted = formatExactValueWithUnit(measurement.value, measurement.unitLabel)
    // Overlay the view's unit onto the field the list shows, leaving other fields alone.
    return base.map { (name, value) ->
        if (name == measurement.sourceField) name to formatted else name to value
    }
}

private fun recordDetailFieldsFixedUnits(record: Record): List<Pair<String, Any>> {
    return when (record) {
        is WeightRecord -> listOf("Time" to record.time, "Weight" to formatExactValueWithUnit(record.weight.inKilograms, "kg"))
        is StepsRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Count" to record.count)
        is DistanceRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Distance" to formatExactValueWithUnit(record.distance.inKilometers, "km"))
        is BloodGlucoseRecord -> listOf("Time" to record.time, "Level" to formatExactValueWithUnit(record.level.inMilligramsPerDeciliter, "mg/dL"), "SpecimenSource" to record.specimenSource, "MealType" to record.mealType, "RelationToMeal" to record.relationToMeal)
        is BloodPressureRecord -> listOf("Time" to record.time, "Systolic" to formatExactValueWithUnit(record.systolic.inMillimetersOfMercury, "mmHg"), "Diastolic" to formatExactValueWithUnit(record.diastolic.inMillimetersOfMercury, "mmHg"), "BodyPosition" to record.bodyPosition, "MeasurementLocation" to record.measurementLocation)
        is TotalCaloriesBurnedRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Energy" to formatExactValueWithUnit(record.energy.inKilocalories, "kcal"))
        is ActiveCaloriesBurnedRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Energy" to formatExactValueWithUnit(record.energy.inKilocalories, "kcal"))
        is SleepSessionRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Stages" to record.stages.size)
        is NutritionRecord -> buildList {
            add("StartTime" to record.startTime as Any)
            add("EndTime" to record.endTime as Any)
            record.energy?.let { add("Energy" to formatExactValueWithUnit(it.inKilocalories, "kcal")) }
            record.energyFromFat?.let { add("EnergyFromFat" to formatExactValueWithUnit(it.inKilocalories, "kcal")) }
            NUTRITION_NUTRIENTS.forEach { nutrient ->
                nutrient.select(record)?.let { mass ->
                    add(nutrient.sourceField to formatExactValueWithUnit(nutrient.unit.valueOf(mass), nutrient.unit.label))
                }
            }
            record.name?.let { add("Name" to it) }
        }
        is HeartRateRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Samples" to "${record.samples.size} samples")
        is BodyFatRecord -> listOf("Time" to record.time, "Percentage" to formatExactValueWithUnit(record.percentage.value, "%"))
        is BodyTemperatureRecord -> listOf("Time" to record.time, "Temperature" to formatExactValueWithUnit(record.temperature.inCelsius, "celsius"), "MeasurementLocation" to record.measurementLocation)
        is BasalBodyTemperatureRecord -> listOf("Time" to record.time, "Temperature" to formatExactValueWithUnit(record.temperature.inCelsius, "celsius"), "MeasurementLocation" to record.measurementLocation)
        is BasalMetabolicRateRecord -> listOf("Time" to record.time, "BasalMetabolicRate" to formatExactValueWithUnit(record.basalMetabolicRate.inWatts, "watts"))
        is HeightRecord -> listOf("Time" to record.time, "Height" to formatExactValueWithUnit(record.height.inMeters * 100.0, "cm"))
        is BodyWaterMassRecord -> listOf("Time" to record.time, "Mass" to formatExactValueWithUnit(record.mass.inKilograms, "kg"))
        is BoneMassRecord -> listOf("Time" to record.time, "Mass" to formatExactValueWithUnit(record.mass.inKilograms, "kg"))
        is LeanBodyMassRecord -> listOf("Time" to record.time, "Mass" to formatExactValueWithUnit(record.mass.inKilograms, "kg"))
        is OxygenSaturationRecord -> listOf("Time" to record.time, "Percentage" to formatExactValueWithUnit(record.percentage.value, "%"))
        is RespiratoryRateRecord -> listOf("Time" to record.time, "Rate" to record.rate)
        is RestingHeartRateRecord -> listOf("Time" to record.time, "BeatsPerMinute" to record.beatsPerMinute)
        is Vo2MaxRecord -> listOf("Time" to record.time, "Vo2MillilitersPerMinuteKilogram" to record.vo2MillilitersPerMinuteKilogram)
        is HeartRateVariabilityRmssdRecord -> listOf("Time" to record.time, "HeartRateVariabilityMillis" to record.heartRateVariabilityMillis)
        is FloorsClimbedRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Floors" to record.floors)
        is HydrationRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Volume" to formatExactValueWithUnit(record.volume.inLiters, "liters"))
        is ElevationGainedRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Elevation" to formatExactValueWithUnit(record.elevation.inMeters, "meters"))
        is ExerciseSessionRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "ExerciseType" to record.exerciseType)
        is WheelchairPushesRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Count" to record.count)
        is SpeedRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Samples" to "${record.samples.size} samples")
        is PowerRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Samples" to "${record.samples.size} samples")
        is StepsCadenceRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Samples" to "${record.samples.size} samples")
        is CyclingPedalingCadenceRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime, "Samples" to "${record.samples.size} samples")
        is MenstruationPeriodRecord -> listOf("StartTime" to record.startTime, "EndTime" to record.endTime)
        is CervicalMucusRecord -> listOf("Time" to record.time, "Appearance" to record.appearance, "Sensation" to record.sensation)
        is MenstruationFlowRecord -> listOf("Time" to record.time, "Flow" to record.flow)
        is OvulationTestRecord -> listOf("Time" to record.time, "Result" to record.result)
        is IntermenstrualBleedingRecord -> listOf("Time" to record.time)
        is SexualActivityRecord -> listOf("Time" to record.time, "ProtectionUsed" to record.protectionUsed)
        else -> listOf("Type" to (record::class.qualifiedName ?: "Unknown") as Any)
    }
}

private fun formatDetailValue(value: Any): String {
    return when (value) {
        is Number -> formatExactValueWithUnit(value.toDouble(), null)
        is Instant -> formatInstant(value)
        // Values with units are formatted where the field is built, in the entries list's units,
        // never through a unit object's toString() (Energy's is "1.2345E7 calories").
        else -> value.toString()
    }
}

private fun roundToSignificantFigures(value: Double, significantFigures: Int): Double {
    if (value == 0.0) return 0.0
    val exponent = floor(log10(abs(value))).toInt()
    val scale = significantFigures - exponent - 1
    return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP).toDouble()
}

private fun isMinuteUnit(unit: String): Boolean {
    return when (canonicalUnit(unit)) {
        "minute",
        "minutes",
        "min",
        "mins" -> true
        else -> false
    }
}

private fun formatMinutesWithUnit(value: Double): String {
    val roundedMinutes = value.roundToInt()
    val sign = if (roundedMinutes < 0) "-" else ""
    val absMinutes = kotlin.math.abs(roundedMinutes)
    if (absMinutes < 60) {
        return "$sign${absMinutes} mins"
    }
    val hours = absMinutes / 60
    val minutes = absMinutes % 60
    val hourLabel = if (hours == 1) "hr" else "hrs"
    return "$sign$hours $hourLabel $minutes mins"
}

private fun abbreviateUnit(unit: String): String {
    return when (canonicalUnit(unit)) {
        "pounds" -> "lbs"
        "pound", "lb", "lbs" -> "lb"
        "ounces", "ounce", "oz" -> "oz"
        "kilograms", "kilogram", "kg" -> "kg"
        "grams", "gram", "g" -> "g"
        "milligrams", "milligram", "mg" -> "mg"
        "micrograms", "microgram", "mcg" -> "mcg"
        "miles", "mile", "mi" -> "mi"
        "kilometers", "kilometer", "km" -> "km"
        "meters", "meter", "m" -> "m"
        // "ms" is milliseconds (heart-rate variability), never metres per second.
        "milliseconds", "millisecond", "ms" -> "ms"
        "meterspersecond", "meterssec", "mps" -> "m/s"
        "kilometersperhour", "kmh" -> "km/h"
        "milesperhour", "milesh", "mph" -> "mph"
        "liters", "liter", "litres", "litre", "l" -> "L"
        "milliliters", "milliliter", "millilitres", "millilitre", "ml" -> "mL"
        "kilocalories", "kilocalorie", "kcal" -> "kcal"
        "calories", "calorie", "cal" -> "cal"
        "kilojoules", "kilojoule", "kj" -> "kJ"
        "joules", "joule", "j" -> "J"
        "millimetersofmercury", "millimetersmercury", "mmhg" -> "mmHg"
        "millimolesperliter", "mmoll" -> "mmol/L"
        "milligramsperdeciliter", "mgdl" -> "mg/dL"
        "beatsperminute", "bpm" -> "bpm"
        "revolutionsperminute", "rpm" -> "rpm"
        "count", "counts" -> "ct"
        "percent", "percentage", "pct", "%" -> "%"
        "minutes", "minute", "min", "mins" -> "mins"
        else -> unit
    }
}

private fun canonicalUnit(unit: String): String {
    return unit.trim().lowercase().replace(Regex("[^a-z0-9%]+"), "")
}
