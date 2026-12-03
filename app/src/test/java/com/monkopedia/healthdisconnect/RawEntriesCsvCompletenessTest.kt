package com.monkopedia.healthdisconnect

import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Velocity
import com.monkopedia.healthdisconnect.model.UnitPreference
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Issue #129: the raw CSV must carry every value the app can chart. */
@RunWith(RobolectricTestRunner::class)
class RawEntriesCsvCompletenessTest {

    private val start = Instant.parse("2026-02-23T10:00:00Z")
    private val end = start.plusSeconds(60)

    @Test
    fun caffeineOnlyNutritionExportsItsValue() {
        val record = NutritionRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = end,
            endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            caffeine = Mass.milligrams(154.0)
        )

        val row = parse(buildRawEntriesCsv(listOf(record))).single()

        assertEquals(Mass.milligrams(154.0).toString(), row["Caffeine"])
    }

    @Test
    fun everyChartableNutritionMetricHasAPopulatedColumn() {
        val record = fullyPopulatedNutrition()
        val extractor = DefaultHealthRecordMeasurementExtractor()
        val row = parse(buildRawEntriesCsv(listOf(record))).single()

        val metrics = extractor.availableMetrics(NutritionRecord::class)
        assertEquals(2 + NUTRITION_NUTRIENTS.size, metrics.size)
        metrics.forEach { metric ->
            // If this fails, a newly chartable nutrient is not set in fullyPopulatedNutrition().
            val field = requireNotNull(
                extractor.extractMeasurement(record, UnitPreference.METRIC, metric.key)?.sourceField
            ) { "${metric.label} has no value on the test record" }
            assertTrue("${metric.label} ($field) missing from the raw CSV", !row[field].isNullOrEmpty())
        }
    }

    @Test
    fun sampleSeriesRecordsExportEverySampleAndTheirAverage() {
        val t1 = start.plusSeconds(10)
        val speed = SpeedRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(
                SpeedRecord.Sample(start, Velocity.metersPerSecond(3.0)),
                SpeedRecord.Sample(t1, Velocity.metersPerSecond(5.0))
            )
        )
        val power = PowerRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(PowerRecord.Sample(start, Power.watts(200.0)), PowerRecord.Sample(t1, Power.watts(250.0)))
        )
        val steps = StepsCadenceRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(StepsCadenceRecord.Sample(start, 160.0), StepsCadenceRecord.Sample(t1, 170.0))
        )
        val pedaling = CyclingPedalingCadenceRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(
                CyclingPedalingCadenceRecord.Sample(start, 80.0),
                CyclingPedalingCadenceRecord.Sample(t1, 90.0)
            )
        )

        val rows = parse(buildRawEntriesCsv(listOf<Record>(speed, power, steps, pedaling)))

        assertEquals(Velocity.metersPerSecond(4.0).toString(), rows[0]["AvgSpeed"])
        assertEquals(
            "$start=${Velocity.metersPerSecond(3.0)};$t1=${Velocity.metersPerSecond(5.0)}",
            rows[0]["Samples"]
        )
        assertEquals(Power.watts(225.0).toString(), rows[1]["AvgPower"])
        assertEquals("$start=${Power.watts(200.0)};$t1=${Power.watts(250.0)}", rows[1]["Samples"])
        assertEquals("165.0", rows[2]["AvgRate"])
        assertEquals("$start=160.0;$t1=170.0", rows[2]["Samples"])
        assertEquals("85.0", rows[3]["AvgRevolutionsPerMinute"])
        assertEquals("$start=80.0;$t1=90.0", rows[3]["Samples"])
        rows.forEach { assertEquals("2", it["SamplesCount"]) }
    }

    @Test
    fun newColumnsAreAppendedAfterThePre129Columns() {
        val header = buildRawEntriesCsv(listOf(fullyPopulatedNutrition())).lineSequence().first()

        // The columns an older export of this record carried, in their old order, come first.
        val pre129 = "record_type,record_fqn,timestamp,DietaryFiber,Energy,Name,Protein,Sugar," +
            "TotalCarbohydrate,TotalFat,"
        assertTrue(header, header.startsWith(pre129))
        assertTrue(header.substringAfter(pre129).split(",").let { it == it.sorted() })
    }

    private fun parse(csv: String): List<Map<String, String>> {
        val lines = csv.lines()
        val header = lines.first().split(",")
        // Test values contain no commas or quotes, so a plain split is exact here.
        return lines.drop(1).map { header.zip(it.split(",")).toMap() }
    }

    private fun fullyPopulatedNutrition() = NutritionRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = end,
        endZoneOffset = ZoneOffset.UTC,
        metadata = Metadata.manualEntry(),
        name = "Lunch",
        energy = Energy.kilocalories(500.0),
        energyFromFat = Energy.kilocalories(120.0),
        protein = Mass.grams(1.0),
        totalCarbohydrate = Mass.grams(1.0),
        totalFat = Mass.grams(1.0),
        sugar = Mass.grams(1.0),
        dietaryFiber = Mass.grams(1.0),
        saturatedFat = Mass.grams(1.0),
        monounsaturatedFat = Mass.grams(1.0),
        polyunsaturatedFat = Mass.grams(1.0),
        transFat = Mass.grams(1.0),
        unsaturatedFat = Mass.grams(1.0),
        caffeine = Mass.milligrams(1.0),
        cholesterol = Mass.milligrams(1.0),
        sodium = Mass.milligrams(1.0),
        potassium = Mass.milligrams(1.0),
        calcium = Mass.milligrams(1.0),
        chloride = Mass.milligrams(1.0),
        iron = Mass.milligrams(1.0),
        magnesium = Mass.milligrams(1.0),
        phosphorus = Mass.milligrams(1.0),
        zinc = Mass.milligrams(1.0),
        copper = Mass.milligrams(1.0),
        manganese = Mass.milligrams(1.0),
        vitaminC = Mass.milligrams(1.0),
        vitaminE = Mass.milligrams(1.0),
        thiamin = Mass.milligrams(1.0),
        riboflavin = Mass.milligrams(1.0),
        niacin = Mass.milligrams(1.0),
        pantothenicAcid = Mass.milligrams(1.0),
        vitaminB6 = Mass.milligrams(1.0),
        selenium = Mass.micrograms(1.0),
        chromium = Mass.micrograms(1.0),
        molybdenum = Mass.micrograms(1.0),
        iodine = Mass.micrograms(1.0),
        vitaminA = Mass.micrograms(1.0),
        vitaminD = Mass.micrograms(1.0),
        vitaminK = Mass.micrograms(1.0),
        vitaminB12 = Mass.micrograms(1.0),
        folate = Mass.micrograms(1.0),
        folicAcid = Mass.micrograms(1.0),
        biotin = Mass.micrograms(1.0)
    )
}
