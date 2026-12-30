package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun KartInsights(number: String, groups: List<KartInsight>) {
    var selected by rememberSaveable(number) { mutableIntStateOf(0) }
    val group = groups.getOrNull(selected) ?: groups.firstOrNull() ?: return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.kart_insights_title), style = MaterialTheme.typography.titleMedium)
        if (groups.size > 1) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.kart_insights_sample), style = MaterialTheme.typography.bodyMedium)
                RankingMenu(groups, group, { row ->
                    val source = stringResource(if (row.saved) R.string.kart_insights_saved else R.string.kart_insights_archive)
                    listOfNotNull(source, row.configuration).joinToString(" · ")
                }) { selected = groups.indexOf(it) }
            }
        } else group.configuration?.let { ComparisonRow(stringResource(R.string.report_layout), it) }
        key(group.saved, group.configuration) {
            ReferenceTimes(group)
            if (group.swaps.isNotEmpty()) SwapCard(number, group.swaps)
            if (group.rotations.isNotEmpty()) RotationCard(number, group.rotations)
        }
    }
}

@Composable
private fun InsightCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ReferenceTimes(group: KartInsight) {
    var explain by rememberSaveable { mutableStateOf(false) }
    InsightCard {
        group.threeDriverMS?.let {
            Text(lapTime(it), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.kart_insights_threshold), style = MaterialTheme.typography.bodyMedium)
        }
        Caption(stringResource(R.string.kart_insights_support, group.drivers, group.dailyBests.size))
        if (group.threeDriverMS != null) {
            TextButton({ explain = !explain }, contentPadding = PaddingValues(0.dp)) {
                DisclosureLabel(stringResource(R.string.kart_insights_formula), explain)
            }
            if (explain) {
                ComparisonRow(stringResource(R.string.kart_insights_fastest), lapTime(group.fastestMS))
                group.secondDriverMS?.let { ComparisonRow(stringResource(R.string.kart_insights_second), lapTime(it)) }
                ComparisonRow(stringResource(R.string.kart_insights_third), lapTime(group.threeDriverMS))
                Caption(stringResource(R.string.kart_insights_note))
            }
        }
        if (group.dailyBests.size > 1) {
            HorizontalDivider()
            KartDailyChart(group)
        }
        Caption(stringResource(R.string.kart_insights_caveat))
    }
}

@Composable
private fun SwapCard(number: String, swaps: List<KartSwap>) {
    var index by rememberSaveable(number) { mutableIntStateOf(0) }
    val row = swaps.getOrNull(index) ?: swaps.first()
    val limit = maxOf(abs(row.kartFirstMS), abs(row.opponentFirstMS))
    InsightCard {
        Text(stringResource(R.string.kart_swaps), style = MaterialTheme.typography.titleMedium)
        if (swaps.size > 1) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.kart_swap_select), style = MaterialTheme.typography.bodyMedium)
                RankingMenu(swaps, row, { "№${it.opponent} · " + startLabel(it.start) }) { index = swaps.indexOf(it) }
            }
        }
        Text("№$number ↔ №${row.opponent}", style = MaterialTheme.typography.titleSmall)
        Caption(startLabel(row.start, row.end))
        KartDeltaBar("№$number → №${row.opponent}", row.kartFirstMS, limit)
        KartDeltaBar("№${row.opponent} → №$number", row.opponentFirstMS, limit)
        ComparisonRow(stringResource(R.string.kart_swap_mean, number), kartGap(row.gapMS))
        val verdict = when {
            row.agree -> stringResource(R.string.kart_swap_agree, if (row.gapMS < 0) number else row.opponent)
            row.kartFirstMS == 0.0 || row.opponentFirstMS == 0.0 -> stringResource(R.string.kart_swap_tie)
            else -> stringResource(R.string.kart_swap_split)
        }
        Text(verdict, style = MaterialTheme.typography.bodyMedium)
        Caption(stringResource(R.string.kart_swap_note, number))
    }
}

@Composable
private fun RotationCard(number: String, series: List<KartRotation>) {
    var index by rememberSaveable(number) { mutableIntStateOf(0) }
    val row = series.getOrNull(index) ?: series.first()
    val entry = row.entries.firstOrNull { it.kart == number } ?: return
    val limit = row.entries.maxOf { abs(it.deltaMS) }
    InsightCard {
        Text(stringResource(R.string.kart_rotation), style = MaterialTheme.typography.titleMedium)
        if (series.size > 1) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.kart_rotation_series), style = MaterialTheme.typography.bodyMedium)
                RankingMenu(series, row, { startLabel(it.start) }) { index = series.indexOf(it) }
            }
        }
        Caption(startLabel(row.start, row.end))
        Text(stringResource(R.string.kart_rotation_drivers, row.entries.size), style = MaterialTheme.typography.bodyMedium)
        ComparisonRow(stringResource(R.string.kart_rotation_mean), lapTime(row.meanMS.roundToInt()))
        row.entries.forEach { KartDeltaBar("№${it.kart}", it.deltaMS, limit, it.kart == number) }
        val ranks = entry.ranks.let { if (it.first == it.last) it.first.toString() else "${it.first}–${it.last}" }
        ComparisonRow(stringResource(R.string.kart_rotation_rank, number), ranks)
        Caption(stringResource(R.string.kart_rotation_note))
    }
}

@Composable
private fun startLabel(start: Long, end: Long? = null): String {
    val locale = LocalConfiguration.current.locales[0]
    fun format(value: Long, pattern: String) = DateTimeFormatter.ofPattern(pattern, locale)
        .withZone(ProgressRun.moscow).format(Instant.ofEpochSecond(value))
    return format(start, "d MMM · HH:mm") + (end?.let { "–" + format(it, "HH:mm") } ?: "")
}

@Composable
internal fun kartGap(ms: Double): String {
    val rounded = if (ms < 0) -abs(ms).roundToInt() else ms.roundToInt()
    return stringResource(R.string.direct_time,
        String.format(LocalConfiguration.current.locales[0], if (rounded == 0) "%.3f" else "%+.3f", rounded / 1000.0))
}
