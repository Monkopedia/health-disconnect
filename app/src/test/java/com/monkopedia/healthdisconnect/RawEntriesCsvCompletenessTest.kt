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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Issue #129: the raw CSV must carry every value the app can chart. */
@RunWith(RobolectricTestRunner::class)
class RawEntriesCsvCompletenessTest {

    private val start = Instant.parse("2026-02-23T10:00:00Z")
    private val end = start.plusSeconds(60)
    private val t1 = start.plusSeconds(10)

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
    fun defaultExportHasAveragesButNoSamplesColumn() {
        val csv = buildRawEntriesCsv(sampleSeriesRecords())
        val rows = parse(csv)

        assertFalse(csv.lines().first().split(",").contains("Samples"))
        assertEquals(Velocity.metersPerSecond(4.0).toString(), rows[0]["AvgSpeed"])
        assertEquals(Power.watts(225.0).toString(), rows[1]["AvgPower"])
        assertEquals("165.0", rows[2]["AvgRate"])
        assertEquals("85.0", rows[3]["AvgRevolutionsPerMinute"])
        rows.forEach { assertEquals("2", it["SamplesCount"]) }
    }

    @Test
    fun includeSamplesAddsEverySample() {
        val rows = parse(buildRawEntriesCsv(sampleSeriesRecords(), includeSamples = true))

        assertEquals(
            "$start=${Velocity.metersPerSecond(3.0)};$t1=${Velocity.metersPerSecond(5.0)}",
            rows[0]["Samples"]
        )
        assertEquals("$start=${Power.watts(200.0)};$t1=${Power.watts(250.0)}", rows[1]["Samples"])
        assertEquals("$start=160.0;$t1=170.0", rows[2]["Samples"])
        assertEquals("$start=80.0;$t1=90.0", rows[3]["Samples"])
    }

    @Test
    fun samplesInMixedUnitsExportInTheAverageColumnsUnit() {
        val kmh = Velocity.kilometersPerHour(36.0)
        val kcalPerDay = Power.kilocaloriesPerDay(4000.0)
        val speed = SpeedRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(SpeedRecord.Sample(start, kmh), SpeedRecord.Sample(t1, Velocity.metersPerSecond(4.0)))
        )
        val power = PowerRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(PowerRecord.Sample(start, kcalPerDay), PowerRecord.Sample(t1, Power.watts(200.0)))
        )

        val rows = parse(buildRawEntriesCsv(listOf<Record>(speed, power), includeSamples = true))

        assertEquals(
            "$start=${Velocity.metersPerSecond(kmh.inMetersPerSecond)};$t1=${Velocity.metersPerSecond(4.0)}",
            rows[0]["Samples"]
        )
        assertEquals("$start=${Power.watts(kcalPerDay.inWatts)};$t1=${Power.watts(200.0)}", rows[1]["Samples"])
    }

    @Test
    fun cellsWithCommasAndQuotesStayInTheirColumn() {
        val meal = NutritionRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            name = "Eggs, \"scrambled\"",
            caffeine = Mass.milligrams(5.0)
        )
        val records = listOf(meal) + sampleSeriesRecords()

        listOf(false, true).forEach { includeSamples ->
            val csv = buildRawEntriesCsv(records, includeSamples)
            val rows = parse(csv)
            assertEquals("Eggs, \"scrambled\"", rows[0]["Name"])
            assertEquals(Mass.milligrams(5.0).toString(), rows[0]["Caffeine"])
            assertEquals("85.0", rows[4]["AvgRevolutionsPerMinute"])
        }
    }

    @Test
    fun newColumnsAreAppendedAfterThePre129Columns() {
        val header = buildRawEntriesCsv(listOf(fullyPopulatedNutrition())).lineSequence().first()

        // The columns an older export of this record carried, in their old order, come first.
        val pre129 = "record_type,record_fqn,timestamp,DietaryFiber,Energy,Name,Protein,Sugar," +
            "TotalCarbohydrate,TotalFat,"
        assertTrue(header, header.startsWith(pre129))
        // Then the newer value columns, sorted, then why an export may be incomplete (#114).
        val issueColumns = ",data_since,read_failure"
        assertTrue(header, header.endsWith(issueColumns))
        assertTrue(header.substringAfter(pre129).removeSuffix(issueColumns).split(",").let { it == it.sorted() })
    }

    private fun sampleSeriesRecords(): List<Record> = listOf<Record>(
        SpeedRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(
                SpeedRecord.Sample(start, Velocity.metersPerSecond(3.0)),
                SpeedRecord.Sample(t1, Velocity.metersPerSecond(5.0))
            )
        ),
        PowerRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(PowerRecord.Sample(start, Power.watts(200.0)), PowerRecord.Sample(t1, Power.watts(250.0)))
        ),
        StepsCadenceRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(StepsCadenceRecord.Sample(start, 160.0), StepsCadenceRecord.Sample(t1, 170.0))
        ),
        CyclingPedalingCadenceRecord(
            startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            samples = listOf(
                CyclingPedalingCadenceRecord.Sample(start, 80.0),
                CyclingPedalingCadenceRecord.Sample(t1, 90.0)
            )
        )
    )

    /** RFC 4180 parse: quoted cells may hold commas, doubled quotes and newlines. */
    private fun parse(csv: String): List<Map<String, String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < csv.length) {
            val c = csv[i]
            when {
                quoted && c == '"' && csv.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row.add(cell.toString()); cell.clear() }
                !quoted && c == '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = mutableListOf() }
                else -> cell.append(c)
            }
            i++
        }
        row.add(cell.toString())
        rows.add(row)
        val header = rows.first()
        return rows.drop(1).map { cells ->
            assertEquals("row width", header.size, cells.size)
            header.zip(cells).toMap()
        }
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
