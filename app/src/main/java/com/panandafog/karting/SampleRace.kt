package com.panandafog.karting

import androidx.compose.foundation.layout.*
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

// Fictional classification. No kart or driver identifiers, so no links into a real club.
internal fun sampleRace(): List<Driver> {
    fun driver(name: String, positions: String, gap: String?, pace: DriverPace, vararg times: Int): Driver {
        val laps = times.mapIndexed { i, ms ->
            val first = 9100 + (ms % 401)
            val second = 11720 + (ms % 233)
            Lap(i + 1, lapTime(ms), positions[i].toString(), null, true, ms,
                sectors = listOf(first, second, ms - first - second))
        }
        return Driver(positions.last().toString(), name, null, lapTime(times.min()), times.size,
            gap, lapTime(times.average().roundToInt()), laps, pace = pace)
    }

    return listOf(
        driver("Nova", "4321111", null, DriverPace(0, 0, 32672, 7, 5, 32437),
            34153, 33150, 32672, 32460, 32450, 32901, 32402),
        driver("Comet", "1133222", "0.431", DriverPace(1, 300, 32972, 7, 2, 32476),
            33260, 33001, 33958, 32824, 32972, 32405, 32199),
        driver("Sparrow", "2212433", "1.906", DriverPace(2, 482, 33154, 7, 2, 32884),
            33397, 33256, 33142, 33154, 33634, 32630, 32881),
        driver("Orion", "3344344", "3.554", DriverPace(3, 541, 33213, 7, 4, 33004),
            33813, 33490, 32995, 32916, 33101, 34214, 33213)
    )
}

@Composable
internal fun SampleRace(close: () -> Unit) {
    val drivers = remember { sampleRace() }
    var selected by remember { mutableStateOf<Driver?>(null) }
    DetailPage(stringResource(R.string.sample_race), close) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Caption(stringResource(R.string.sample_race_hint)) }
            driverRows(drivers, source = Provider.SAMPLE) { selected = it }
        }
        selected?.let { row ->
            DetailPage(row.name, { selected = null }) { LapTable(row) }
        }
    }
}
