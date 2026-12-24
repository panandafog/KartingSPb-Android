package com.panandafog.karting

import org.junit.Test

class SampleRaceTest {
    @Test fun demoDoesNotLinkToRealAccountsOrClubs() {
        val drivers = sampleRace()
        check(drivers.all { it.publicId == null && it.person == null && !it.personal && it.kart == null })
        check(drivers.all { it.details.report == null })
        check(podiumOrder(drivers, Driver::position).size == 3)
        check(drivers.map { it.laps.sumOf(Lap::milliseconds) }.zipWithNext().all { it.first < it.second })
    }

    @Test fun demoSupportsPaceAndAllChartModes() {
        val drivers = sampleRace()
        check(chartLines(drivers, true).size == drivers.size)
        check(chartLines(drivers, false).size == drivers.size)
        check(sectorIndices(drivers) == listOf(0, 1, 2))
        for (driver in drivers) {
            check(driver.pace?.count == driver.laps.size)
            check(driver.laps.last().position == driver.position)
            check(driver.laps.all { it.sectors.filterNotNull().sum() == it.milliseconds })
            check(driver.best == lapTime(driver.laps.minOf { it.milliseconds }))
        }
    }
}
