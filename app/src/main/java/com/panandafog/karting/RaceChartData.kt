package com.panandafog.karting

internal data class ChartLine(val index: Int, val values: Map<Int, Int>, val readings: Map<Int, Lap>)

internal val Lap.chartPosition get() = position?.trim()?.removePrefix("P")?.toIntOrNull()?.takeIf { it > 0 }
internal val Lap.chartTime get() = milliseconds.takeIf { counted && !details.sectorOnly && number > 0 && it > 0 }

internal fun canChart(driver: Driver) = driver.laps.any { lap ->
    (lap.counted || lap.details.sectorOnly) &&
        (lap.number > 0 && (lap.chartPosition != null || lap.chartTime != null || lap.sectors.any { (it ?: 0) > 0 }) ||
            lap.details.start && lap.chartPosition != null)
}

// A partial Primo split has no completed lap time, but can still have a valid sector reading.
internal fun chartLines(drivers: List<Driver>, positions: Boolean, sector: Int? = null, includeMarked: Boolean = false) =
    drivers.mapIndexedNotNull { index, driver ->
        val values = sortedMapOf<Int, Int>()
        val readings = mutableMapOf<Int, Lap>()
        for (lap in driver.laps) {
            val partial = lap.details.sectorOnly
            if (!lap.counted && !partial) continue
            val number = if (lap.number > 0) lap.number else if (positions && lap.details.start) 0 else continue
            val value = when {
                positions -> lap.chartPosition
                sector != null -> lap.sectors.getOrNull(sector)
                else -> lap.chartTime
            } ?: continue
            if (value <= 0) continue
            if (!positions && !lap.pace && (!includeMarked && !partial || readings[number]?.pace == true)) continue
            values[number] = value
            readings[number] = lap
        }
        if (values.isEmpty()) null else ChartLine(index, values, readings)
    }

internal fun sectorIndices(drivers: List<Driver>): List<Int> = buildSet {
    for (driver in drivers) for (lap in driver.laps) {
        if (lap.number <= 0 || !(lap.counted || lap.details.sectorOnly)) continue
        lap.sectors.forEachIndexed { index, value -> if ((value ?: 0) > 0) add(index) }
    }
}.sorted()

internal data class ChartReading(val index: Int, val value: Int, val result: Lap? = null) {
    val lap get() = result?.number
}

// Keep the exact point chosen by chartLines: two crossings with the same number
// can refer to a timed lap and a marked lap with different positions and splits.
internal fun lapReadings(lines: List<ChartLine>, number: Int) = lines.mapNotNull { line ->
    val value = line.values[number] ?: return@mapNotNull null
    ChartReading(line.index, value, line.readings.getValue(number))
}.sortedBy { it.value }

// Standings can publish sector times without identifying which lap they came from.
internal fun publishedSectors(drivers: List<Driver>) = (1..5).mapNotNull { number ->
    val readings = drivers.mapIndexedNotNull { index, driver ->
        val time = displayedLap(driver.details.facts.firstOrNull { it.label == "S$number" }?.value)
        time?.takeIf { it > 0 }?.let { ChartReading(index, it) }
    }.sortedBy { it.value }
    if (readings.size > 1) number to readings else null
}

internal fun bestReadings(lines: List<ChartLine>) = lines.map { line ->
    val best = line.values.minBy { it.value }
    ChartReading(line.index, best.value, line.readings.getValue(best.key))
}.sortedBy { it.value }
