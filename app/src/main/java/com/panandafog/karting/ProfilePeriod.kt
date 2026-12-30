package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val periods = mapOf("all" to R.string.all, "day" to R.string.by_day, "week" to R.string.by_week,
    "month" to R.string.by_month, "year" to R.string.by_year)

internal class ProfilePeriod(period: MutableState<String>, start: MutableState<Long?>) {
    var period by period
        private set
    var start by start
        private set
    var attempt by mutableIntStateOf(0)
        private set

    fun select(period: String, start: Long? = null) {
        this.period = period
        this.start = start
        attempt++
    }
}

@Composable
internal fun rememberProfilePeriod(vararg keys: Any?, initialPeriod: String = "all", initialStart: Long? = null): ProfilePeriod {
    val period = rememberSaveable(*keys) { mutableStateOf(initialPeriod.takeIf(periods::containsKey) ?: "all") }
    val start = rememberSaveable(*keys) { mutableStateOf(initialStart) }
    return remember(period, start) { ProfilePeriod(period, start) }
}

internal class ProfileProgress<T>(
    val filter: ProfilePeriod, val period: String, val data: Progress?, val items: List<T>,
    val hasDates: Boolean, val loading: Boolean, val failed: Boolean
) {
    val all get() = period == "all"
}

// Calculate the chart and the exact source rows together in KartingCore. Keep the last complete
// result on screen until the next calculation finishes, even if the user quickly skips periods.
@Composable
internal fun <T> rememberProfileProgress(
    club: Club, items: List<T>, filter: ProfilePeriod, run: (T) -> ProgressRun
): ProfileProgress<T> = key(club, filter, items) {
    val runs = remember { items.map(run) }
    val dated = remember { runs.any { it.date != null } }
    val requested = if (dated) filter.period else "all"
    val start = filter.start
    var result by remember { mutableStateOf<Pair<String, Progress>?>(null) }
    var failed by remember(filter.attempt) { mutableStateOf(false) }
    var loading by remember(filter.attempt) { mutableStateOf(items.isNotEmpty()) }
    if (items.isNotEmpty()) LaunchedEffect(filter.attempt) {
        try {
            val data = withContext(Dispatchers.Default) { club.progress(runs, requested, start) }
            result = requested to data
        } catch (_: IOException) { failed = true }
        loading = false
    }
    val data = result?.second
    val selected = remember(data, requested, failed) {
        data?.selected(items) ?: if (requested == "all" || failed) items else emptyList()
    }
    ProfileProgress(filter, result?.first ?: if (failed) "all" else requested, data, selected, dated, loading, failed)
}

@Composable
internal fun ProgressPeriodPicker(progress: ProfileProgress<*>, title: Int = R.string.profile_period) {
    val filter = progress.filter
    val data = progress.data
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (progress.hasDates) Box {
                var expanded by remember { mutableStateOf(false) }
                TextButton({ expanded = true }) {
                    DisclosureLabel(stringResource(periods.getValue(progress.period)), expanded)
                }
                DropdownMenu(expanded, { expanded = false }) {
                    for ((value, label) in periods) {
                        DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                            filter.select(value)
                            expanded = false
                        })
                    }
                }
            }
        }
        if (data?.start != null && data.end != null) {
            PeriodNavigation(data, progress.period, filter)
        }
        if (progress.failed) {
            TextButton({ filter.select(filter.period, filter.start) }) { Text(stringResource(R.string.retry_progress)) }
        } else if (progress.loading && title == R.string.profile_period && progress.items.isEmpty()) LoadingRows(2)
    }
}

internal fun ProgressInterval.label(period: String, locale: Locale): String {
    val pattern = when (period) {
        "year" -> "yyyy"
        "month" -> "LLLL yyyy"
        "day" -> "dd MMM yyyy"
        else -> "dd.MM.yy"
    }
    val format = DateTimeFormatter.ofPattern(pattern, locale).withZone(ProgressRun.moscow)
    val first = format.format(Instant.ofEpochSecond(start))
    return if (period == "week") first + " – " + format.format(Instant.ofEpochSecond(end - 1)) else first
}

@Composable
private fun PeriodNavigation(data: Progress, period: String, filter: ProfilePeriod) {
    val locale = LocalConfiguration.current.locales[0]
    val current = data.intervals.firstOrNull { it.start == data.start } ?: return
    var choosing by remember(period) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ filter.select(period, data.previous) }, enabled = data.previous != null) {
            Chevron(direction = ChevronDirection.BACK, description = stringResource(R.string.previous_period),
                tint = LocalContentColor.current)
        }
        TextButton({ choosing = true }, Modifier.weight(1f), enabled = data.intervals.size > 1,
            contentPadding = PaddingValues(horizontal = 2.dp)) {
            if (data.intervals.size > 1) DisclosureLabel(current.label(period, locale), choosing)
            else Text(current.label(period, locale), color = MaterialTheme.colorScheme.onSurface)
        }
        IconButton({ filter.select(period, data.next) }, enabled = data.next != null) {
            Chevron(direction = ChevronDirection.FORWARD, description = stringResource(R.string.next_period),
                tint = LocalContentColor.current)
        }
    }
    if (choosing) MenuSheet(R.string.profile_period, { choosing = false }) {
        val dates = data.intervals.asReversed()
        val state = rememberLazyListState(initialFirstVisibleItemIndex = dates.indexOf(current))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), state) {
            items(dates, key = { it.start }) { interval ->
                DropdownMenuItem(text = { Text(interval.label(period, locale)) },
                    leadingIcon = { RadioButton(interval == current, onClick = null) },
                    onClick = { filter.select(period, interval.start); choosing = false })
            }
        }
    }
}
