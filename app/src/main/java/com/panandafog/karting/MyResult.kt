package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

internal data class MyResult(val position: Int?, val best: String?, val pace: DriverPace?)

internal fun PersonalRace.myResult(drivers: List<Driver>): MyResult? {
    val place = position?.takeIf { it > 0 }
    val time = best?.takeIf { displayedLap(it) != null }
    if (place == null && time == null) return null
    // Only Core's unique finish + best-lap match can supply pace. History can stand on its own.
    val pace = drivers.singleOrNull { it.personal }?.pace
    return MyResult(place, time, pace)
}

internal fun PersonalRace.resultHeader(protocol: Load<Driver>, openArchive: (() -> Unit)?): (@Composable () -> Unit)? {
    val result = myResult((protocol as? Load.Ready)?.items.orEmpty())
    if (result == null && openArchive == null) return null
    return {
        if (result != null) MyResultCard(result)
        if (openArchive != null) TextButton(openArchive) { Text(stringResource(R.string.my_result_archive)) }
    }
}

@Composable
internal fun MyResultCard(result: MyResult) {
    Surface(shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.my_result), style = MaterialTheme.typography.titleMedium)
            result.position?.let { PilotFact(stringResource(R.string.my_result_position), it.toString()) }
            result.best?.let { PilotFact(stringResource(R.string.best), it) }
            result.pace?.let { pace ->
                HorizontalDivider()
                PilotFact(stringResource(R.string.my_result_median), lapTime(pace.median))
                pace.bestThree?.let { PilotFact(stringResource(R.string.my_result_three), lapTime(it)) }
                PilotFact(stringResource(R.string.my_result_near_best), "${pace.nearBest} / ${pace.count}")
            }
        }
    }
}
