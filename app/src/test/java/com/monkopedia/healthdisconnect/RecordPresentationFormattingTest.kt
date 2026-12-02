package com.monkopedia.healthdisconnect

import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.BloodGlucose
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Volume
import com.monkopedia.healthdisconnect.model.DataView
import com.monkopedia.healthdisconnect.model.MetricChartSettings
import com.monkopedia.healthdisconnect.model.RecordSelection
import com.monkopedia.healthdisconnect.model.UnitPreference
import com.monkopedia.healthdisconnect.model.ViewType
import com.monkopedia.healthdisconnect.ui.formatRecordValuePreview
import com.monkopedia.healthdisconnect.ui.recordDetailsTextForView
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecordPresentationFormattingTest {

    private val originalTimeZone = TimeZone.getDefault()
    private val originalLocale = Locale.getDefault()

    // Details render instants in the device zone and numbers with the locale's grouping; pin both
    // so the expected text is fixed.
    @Before
    fun pinTimeZoneAndLocale() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreTimeZoneAndLocale() {
        TimeZone.setDefault(originalTimeZone)
        Locale.setDefault(originalLocale)
    }

    private val start = Instant.parse("2026-02-23T10:00:00Z")
    private val end = Instant.parse("2026-02-23T14:00:00Z")

    private fun steps(count: Long) = StepsRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = end,
        endZoneOffset = ZoneOffset.UTC,
        count = count,
        metadata = Metadata.manualEntry()
    )

    /** The entries list row text for [record] in a view of its own type. */
    private fun entriesRow(record: Record): String? = formatRecordValuePreview(
        view = DataView(0, record::class),
        record = record,
        measurementExtractor = DefaultHealthRecordMeasurementExtractor()
    )

    // #128: the entries list and Entry Details show the record's exact value, not the axis's
    // 3 significant figures (12,345 steps used to read "12300 ct").
    @Test
    fun entriesRow_showsExactCountWithGrouping() {
        assertEquals("12,345 ct", entriesRow(steps(12_345)))
        assertEquals("12,345", recordPrimaryValueLabel(steps(12_345)))
        val details = recordDetailsText(steps(12_345))
        // Details overlay the extractor's "count" unit so Count matches the list row.
        assertTrue(details, details.lines().contains("Count: 12,345 ct"))
    }

    @Test
    fun entriesRow_showsDecimalMetricsAtTheirNaturalPrecision() {
        val weight = WeightRecord(
            weight = Mass.kilograms(102.46),
            time = start,
            zoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry()
        )
        assertEquals("102.5 kg", entriesRow(weight))
        assertEquals("102.5 kg", recordPrimaryValueLabel(weight))
        val distance = DistanceRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = end,
            endZoneOffset = ZoneOffset.UTC,
            distance = Length.kilometers(42.195),
            metadata = Metadata.manualEntry()
        )
        // km keeps metre precision.
        assertEquals("42.195 km", entriesRow(distance))
    }

    private fun distance(meters: Double) = DistanceRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = end,
        endZoneOffset = ZoneOffset.UTC,
        distance = Length.meters(meters),
        metadata = Metadata.manualEntry()
    )

    // A fractional value never shows fewer than 3 significant figures, so small readings are not
    // rounded away ("0 km" for a 40 m segment).
    @Test
    fun entriesRow_keepsSubKilometreDistance() {
        assertEquals("0.04 km", entriesRow(distance(40.0)))
        assertEquals("Distance: 0.04 km", recordDetailsText(distance(40.0)).lines().last())
    }

    @Test
    fun entriesRow_keepsDistanceToTheMetre() {
        assertEquals("1.234 km", entriesRow(distance(1_234.0)))
    }

    @Test
    fun entriesRow_keepsThreeSignificantFiguresOfSmallMass() {
        val boneMass = BoneMassRecord(
            time = start,
            zoneOffset = ZoneOffset.UTC,
            mass = Mass.kilograms(2.85),
            metadata = Metadata.manualEntry()
        )
        assertEquals("2.85 kg", entriesRow(boneMass))
    }

    @Test
    fun entriesRow_keepsFractionOfAWholeNumberUnit() {
        val elevation = ElevationGainedRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = end,
            endZoneOffset = ZoneOffset.UTC,
            elevation = Length.meters(0.5),
            metadata = Metadata.manualEntry()
        )
        assertEquals("0.5 m", entriesRow(elevation))
    }

    @Test
    fun entriesRow_keepsOneAndTwoDecimalReadings() {
        val weight = WeightRecord(
            weight = Mass.kilograms(72.4),
            time = start,
            zoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry()
        )
        assertEquals("72.4 kg", entriesRow(weight))
        // A glass of water keeps its 250 mL rather than rounding to 0.3 L.
        val hydration = HydrationRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = end,
            endZoneOffset = ZoneOffset.UTC,
            volume = Volume.liters(0.25),
            metadata = Metadata.manualEntry()
        )
        assertEquals("0.25 L", entriesRow(hydration))
    }

    // A Health Connect read builds Energy in calories, whose toString() is "1.2345E7 calories";
    // Entry Details showed that as "1.2 E7 calories". It now reads in kcal, like the list.
    @Test
    fun entryDetails_showsEnergyInKcalWithoutScientificNotation() {
        val energy = TotalCaloriesBurnedRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = end,
            endZoneOffset = ZoneOffset.UTC,
            energy = Energy.calories(12_345_000.0),
            metadata = Metadata.manualEntry()
        )
        assertEquals("12,345 kcal", recordPrimaryValueLabel(energy))
        val details = recordDetailsText(energy)
        assertTrue(details, details.lines().contains("Energy: 12,345 kcal"))
        assertFalse(details, details.contains("E7"))
    }

    @Test
    fun entriesRow_showsLargeValuesInFullWithoutScientificNotation() {
        assertEquals("987,654 ct", entriesRow(steps(987_654)))
        val stepDetails = recordDetailsText(steps(987_654))
        assertTrue(stepDetails, stepDetails.lines().contains("Count: 987,654 ct"))
        val energy = TotalCaloriesBurnedRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = end,
            endZoneOffset = ZoneOffset.UTC,
            energy = Energy.kilocalories(987_654.0),
            metadata = Metadata.manualEntry()
        )
        assertEquals("987,654 kcal", recordPrimaryValueLabel(energy))
        val details = recordDetailsText(energy)
        assertTrue(details, details.lines().contains("Energy: 987,654 kcal"))
    }

    @Test
    fun formatAxisValue_usesThreeSignificantFigures() {
        assertEquals("12.3", formatAxisValue(12.3456))
        assertEquals("0.0123", formatAxisValue(0.0123456))
        assertEquals("1230", formatAxisValue(1234.56))
    }

    @Test
    fun formatValueWithUnit_abbreviatesCommonUnits() {
        assertEquals("154 lbs", formatValueWithUnit(154.323, "pounds"))
        assertEquals("70 kg", formatValueWithUnit(70.0, "kilograms"))
        assertEquals("5.5 mmol/L", formatValueWithUnit(5.5, "millimoles per liter"))
        assertEquals("23.5%", formatValueWithUnit(23.4567, "%"))
    }

    @Test
    fun formatValueWithUnit_formatsMinutesAsDuration() {
        assertEquals("59 mins", formatValueWithUnit(59.4, "minutes"))
        assertEquals("1 hr 30 mins", formatValueWithUnit(90.0, "minutes"))
        assertEquals("2 hrs 5 mins", formatValueWithUnit(125.0, "minutes"))
    }

    @Test
    fun recordDetailsText_formatsMeasurementLikeStrings() {
        val record = BodyFatRecord(
            percentage = Percentage(23.456789),
            time = Instant.parse("2026-02-23T10:00:00Z"),
            zoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry()
        )
        val details = recordDetailsText(record)
        assertTrue(details, details.contains("Percentage: 23.5%"))
    }

    @Test
    fun recordDetailsText_rendersCaffeineOnlyNutritionRecordInMilligrams() {
        val record = NutritionRecord(
            startTime = Instant.parse("2026-02-23T10:00:00Z"),
            startZoneOffset = ZoneOffset.UTC,
            endTime = Instant.parse("2026-02-23T10:05:00Z"),
            endZoneOffset = ZoneOffset.UTC,
            caffeine = Mass.grams(0.154),
            metadata = Metadata.manualEntry()
        )
        val details = recordDetailsText(record)
        assertTrue(details, details.contains("Caffeine: 154 mg"))
    }

    @Test
    fun recordDetailsText_rendersMicronutrientsInNaturalUnits() {
        val record = NutritionRecord(
            startTime = Instant.parse("2026-02-23T10:00:00Z"),
            startZoneOffset = ZoneOffset.UTC,
            endTime = Instant.parse("2026-02-23T10:05:00Z"),
            endZoneOffset = ZoneOffset.UTC,
            sodium = Mass.grams(1.5),
            vitaminD = Mass.micrograms(20.0),
            protein = Mass.grams(12.0),
            metadata = Metadata.manualEntry()
        )
        val details = recordDetailsText(record)
        assertTrue(details, details.contains("Sodium: 1,500 mg"))
        assertTrue(details, details.contains("VitaminD: 20 mcg"))
        assertTrue(details, details.contains("Protein: 12 g"))
    }

    @Test
    fun recordDetailsText_rendersInstantAsDateTimeNotRoundedYear() {
        val record = WeightRecord(
            weight = Mass.kilograms(72.5),
            time = Instant.parse("2026-02-23T10:15:00Z"),
            zoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry()
        )
        val details = recordDetailsText(record)
        assertTrue(details, details.lines().contains("Time: Feb 23, 2026 10:15 AM"))
        assertFalse(details, details.contains("2030"))
    }

    @Test
    fun recordDetailsText_rendersStartAndEndTimesAsDateTimes() {
        val record = StepsRecord(
            startTime = Instant.parse("2026-02-23T10:00:00Z"),
            startZoneOffset = ZoneOffset.UTC,
            endTime = Instant.parse("2026-02-23T14:45:00Z"),
            endZoneOffset = ZoneOffset.UTC,
            count = 500,
            metadata = Metadata.manualEntry()
        )
        val lines = recordDetailsText(record).lines()
        assertTrue(lines.toString(), lines.contains("StartTime: Feb 23, 2026 10:00 AM"))
        assertTrue(lines.toString(), lines.contains("EndTime: Feb 23, 2026 2:45 PM"))
    }

    @Test
    fun formatExactValueWithUnit_keepsFullPrecisionWithGrouping() {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.US)
        try {
            assertEquals("52,340", formatExactValueWithUnit(52_340.0, null))
            assertEquals("52,340 ct", formatExactValueWithUnit(52_340.0, "count"))
            assertEquals("72.5 kg", formatExactValueWithUnit(72.46, "kilograms"))
            assertEquals("72 kg", formatExactValueWithUnit(72.0, "kg"))
            assertEquals("4.25 km", formatExactValueWithUnit(4.25, "km"))
            // Counted units add no decimals of their own, but a fractional average keeps 3
            // significant figures.
            assertEquals("72 bpm", formatExactValueWithUnit(72.0, "bpm"))
            assertEquals("72.4 bpm", formatExactValueWithUnit(72.4, "bpm"))
            assertEquals("1,235 bpm", formatExactValueWithUnit(1_234.6, "bpm"))
            assertEquals("18.5%", formatExactValueWithUnit(18.46, "percent"))
            // The axis formatter is untouched: it still rounds to 3 significant figures.
            assertEquals("52300 ct", formatValueWithUnit(52_340.0, "count"))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    // #106: "ms" is the extractor's label for heart-rate variability (milliseconds). Every surface
    // that shows a unit - chart axis labels, widget, share image (formatValueWithUnit) and the
    // chart readout (formatExactValueWithUnit) - resolves it through the same abbreviation table.
    @Test
    fun heartRateVariability_rendersMillisecondsNotMetresPerSecond() {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.US)
        try {
            assertEquals("45 ms", formatValueWithUnit(45.0, "ms"))
            assertEquals("45 ms", formatValueWithUnit(45.0, "milliseconds"))
            assertEquals("45.3 ms", formatExactValueWithUnit(45.3, "ms"))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test
    fun heartRateVariability_recordRendersMillisecondsThroughEntryPaths() {
        val record = HeartRateVariabilityRmssdRecord(
            time = Instant.parse("2026-02-23T10:00:00Z"),
            zoneOffset = ZoneOffset.UTC,
            heartRateVariabilityMillis = 45.0,
            metadata = Metadata.manualEntry()
        )
        // The series unit every chart/widget/share surface formats is the extractor's unitLabel.
        val measurement = requireNotNull(
            DefaultHealthRecordMeasurementExtractor().extractMeasurement(record, UnitPreference.AUTO)
        )
        assertEquals("ms", measurement.unitLabel)
        assertEquals("45 ms", formatValueWithUnit(measurement.value, measurement.unitLabel))
        assertEquals("45 ms", recordPrimaryValueLabel(record))
    }

    @Test
    fun formatValueWithUnit_keepsSpeedAliasesAsMetresPerSecond() {
        // Health Connect's Velocity.toString() title for metres per second.
        assertEquals("3 m/s", formatValueWithUnit(3.0, "meters/sec"))
        assertEquals("3 m/s", formatValueWithUnit(3.0, "mps"))
    }

    // #150: Entry Details used fixed mg/dL while the list honored the view's mmol/L preference.
    @Test
    fun entryDetails_agreesWithEntriesList_forGlucoseUnderMetric() {
        val record = BloodGlucoseRecord(
            level = BloodGlucose.millimolesPerLiter(5.55),
            time = start,
            zoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry()
        )
        val view = DataView(
            id = 0,
            type = ViewType.CHART,
            records = listOf(
                RecordSelection(
                    fqn = BloodGlucoseRecord::class.qualifiedName
                        ?: error("BloodGlucoseRecord missing qualified name"),
                    metricSettings = MetricChartSettings(unitPreference = UnitPreference.METRIC)
                )
            )
        )
        val extractor = DefaultHealthRecordMeasurementExtractor()
        val listValue = formatRecordValuePreview(view, record, extractor)
        val details = recordDetailsTextForView(view, record, extractor)
        assertEquals("5.55 mmol/L", listValue)
        assertTrue(details, details.lines().contains("Level: 5.55 mmol/L"))
        assertFalse(details, details.contains("mg/dL"))
    }

    @Test
    fun formatExactValueWithUnit_normalizesNegativeZero() {
        assertEquals("0", formatExactValueWithUnit(-0.0, null))
        assertEquals("0 mg/dL", formatExactValueWithUnit(-0.0, "mg/dL"))
        assertEquals("0", formatExactValueWithUnit(-0.0001, null))
        assertEquals("0 kg", formatExactValueWithUnit(-0.0001, "kg"))
    }

    @Test
    fun formatExactValueWithUnit_normalizesNegativeZeroWithNonAsciiMinus() {
        Locale.setDefault(Locale.forLanguageTag("sv-SE"))
        assertEquals("0", formatExactValueWithUnit(-0.0001, null))
        assertEquals("0", formatExactValueWithUnit(-0.0, null))
        // A real negative still keeps the locale's minus sign (U+2212 in sv-SE).
        assertEquals("\u22122,5 kg", formatExactValueWithUnit(-2.5, "kg"))
    }
}
