package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter

// KartingCore uses the source labels as identifiers. Leave unrecognized provider text intact.
private val labels = mapOf(
    "Старт" to R.string.report_start,
    "Финиш" to R.string.report_finish,
    "Итоги заезда" to R.string.report_summary,
    "Серия" to R.string.report_series,
    "Конфигурация" to R.string.report_layout,
    "Формат" to R.string.report_format,
    "Направление" to R.string.report_direction,
    "Прямое" to R.string.report_forward,
    "Обратное" to R.string.report_reverse,
    "Погода" to R.string.report_weather,
    "Температура" to R.string.report_temp,
    "Ясно" to R.string.report_clear,
    "Малооблачно" to R.string.report_few,
    "Переменная облачность" to R.string.report_scattered,
    "Облачно" to R.string.report_broken,
    "Пасмурно" to R.string.report_overcast,
    "Небольшой дождь" to R.string.report_rain,
    "Небольшой снег" to R.string.report_snow,
    "Дымка" to R.string.report_mist,
    "Туман" to R.string.report_fog,
    "Карты в боксах на старте" to R.string.report_grid,
    "Победитель" to R.string.report_winner,
    "Больше всего отыгранных позиций" to R.string.report_mover,
    "Лучшие остановки в боксах" to R.string.report_best_pits,
    "Лучший прогрев" to R.string.report_best_warmup,
    "Самый стабильный" to R.string.report_consistent,
    "Первое место" to R.string.report_first,
    "Зачёт" to R.string.report_order,
    "По позиции" to R.string.report_by_pos,
    "По лучшему кругу" to R.string.report_by_best,
    "Время заезда" to R.string.report_duration,
    "Лучший в заезде" to R.string.report_race_best,
    "Лучший в стинте" to R.string.report_stint_best,
    "Личный лучший" to R.string.report_personal_best,
    "Заезд в боксы" to R.string.report_pit,
    "Джокер" to R.string.report_joker,
    "Начало стинта" to R.string.report_stint_start,
    "Конец стинта" to R.string.report_stint_end,
    "Прогрев" to R.string.report_warmup,
    "Жёлтый флаг" to R.string.report_yellow,
    "Красный флаг" to R.string.report_red,
    "Удалён" to R.string.report_deleted,
    "Не засчитан" to R.string.report_uncounted,
    "Въезд в боксы" to R.string.report_pit_in,
    "Выезд из боксов" to R.string.report_pit_out,
    "После финиша" to R.string.report_after_finish,
    "Команда" to R.string.report_team,
    "Разброс времени" to R.string.report_stdev,
    "Время в боксах" to R.string.report_pit_time,
    "Потери на прогреве" to R.string.report_warmup_loss,
    "Время сессии" to R.string.report_session_time,
    "Средний круг сессии" to R.string.report_session_avg,
    "Общее время" to R.string.report_total_time,
    "Теоретический круг" to R.string.report_ideal,
    "Модель карта" to R.string.report_kart_type,
    "Очки" to R.string.report_points,
    "Самый медленный круг" to R.string.report_slowest,
    "До лучшего круга заезда" to R.string.report_to_fastest,
    "Интервал" to R.string.report_interval,
    "Квалификация" to R.string.report_qualifying,
    "Тайм-аттак" to R.string.report_attack,
    "Карт" to R.string.report_kart,
    "Стартовый карт" to R.string.report_initial_kart,
    "Лучший круг" to R.string.best,
    "До лидера" to R.string.to_leader,
    "До предыдущего" to R.string.to_ahead,
    "Круги" to R.string.primo_laps,
    "Остановки в боксах" to R.string.primo_live_pits,
    "Последний круг" to R.string.last_lap,
    "Средний круг" to R.string.average,
    "Гонка" to R.string.race
)

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ProgressRun.moscow)

@Composable
private fun protocolLabel(raw: String): String {
    labels[raw]?.let { return stringResource(it) }
    return when {
        raw.startsWith("Лучший сектор ") -> stringResource(R.string.report_best_sector, raw.substringAfterLast(' '))
        raw.startsWith("Карт №") -> stringResource(R.string.kart, raw.substringAfter('№'))
        raw.startsWith("Очки: ") -> stringResource(R.string.report_points) + " " + raw.substringAfter(": ")
        raw.startsWith("Стартовый карт №") -> stringResource(R.string.report_initial_kart) + " " + raw.substringAfter('№')
        else -> raw.replace(", круг ", ", " + stringResource(R.string.lap).lowercase() + " ")
            .replace(" поз.", " " + stringResource(R.string.report_positions_short))
    }
}

@Composable
private fun FactRow(fact: ResultFact) {
    val value = when (fact.label) {
        "Направление", "Зачёт", "Погода" -> protocolLabel(fact.value)
        "До лидера", "Интервал" -> resultGapLabel(fact.value, true) ?: return
        "Формат" -> fact.value.replace("Гонка", stringResource(R.string.race))
            .replace("Тайм-аттак", stringResource(R.string.report_attack))
            .replace("Квалификация", stringResource(R.string.report_qualifying))
            .replace(" кр.", " " + stringResource(R.string.report_lap_short))
        else -> fact.value
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Caption(protocolLabel(fact.label)) }
        Column(Modifier.weight(1.2f), horizontalAlignment = androidx.compose.ui.Alignment.End) {
            Text(value, textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
            fact.comparison?.let { Caption(protocolLabel(it)) }
        }
    }
}

@Composable
private fun PitList(pits: List<PitVisit>, showDriver: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.primo_live_pits)
    Entry(title, pits.size.toString(), {}, {}) { open = true }
    if (open) DetailPage(title, { open = false }) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(pits) { pit ->
                val lap = stringResource(R.string.lap) + " " + pit.lap
                Entry(if (showDriver && pit.driver != null) pit.driver else lap, pit.time, {}, {
                    Caption(listOfNotNull(lap.takeIf { showDriver && pit.driver != null }, pit.change,
                        pit.lane).joinToString(" · "))
                })
            }
        }
    }
}

internal fun LazyListScope.raceSummary(drivers: List<Driver>) {
    val report = drivers.firstOrNull()?.details?.report
    val fastest = drivers.mapNotNull { d -> displayedLap(d.best)?.let { it to d } }.minByOrNull { it.first }?.second
    val facts = report?.highlights.orEmpty()
    val metadata = report?.metadata.orEmpty()
    if (report?.unavailable == true) item { Caption(stringResource(R.string.report_laps_missing)) }
    if (fastest != null || facts.isNotEmpty() || metadata.isNotEmpty() || report?.started != null) item {
        var expanded by rememberSaveable { mutableStateOf(false) }
        val hasDetails = metadata.isNotEmpty() || facts.any { it.label != "Лучший круг" } || report?.started != null
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                val fastestFact = facts.firstOrNull { it.label == "Лучший круг" }
                if (fastestFact != null) FactRow(fastestFact)
                else if (fastest != null) {
                    val number = fastest.details.bestNumber?.let { stringResource(R.string.lap) + " " + it }
                    FactRow(ResultFact("Лучший круг", fastest.name, listOfNotNull(fastest.best, number).joinToString(" · ")))
                }
                if (hasDetails) {
                    TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.report_summary))
                        Chevron(Modifier.padding(start = 6.dp), expanded = expanded)
                    }
                    if (expanded) {
                        report?.started?.let { Caption(it.rankDate()) }
                        facts.filterNot { it.label == "Лучший круг" }.forEach { FactRow(it) }
                        metadata.forEach { FactRow(it) }
                    }
                }
            }
        }
    }
    if (!report?.pits.isNullOrEmpty()) item { PitList(requireNotNull(report).pits, true) }
}

internal fun LazyListScope.driverFacts(driver: Driver) {
    val data = driver.details
    item {
        val tags = listOfNotNull(driver.position.takeUnless { it == "–" }?.let {
            stringResource(R.string.radio_position_label) + " " + it
        }, driver.count?.let { stringResource(R.string.laps, it) }, data.bestNumber?.let {
            stringResource(R.string.best) + " · " + stringResource(R.string.lap) + " " + it
        })
        if (tags.isNotEmpty() || data.hasData) Text(stringResource(R.string.report_driver), style = MaterialTheme.typography.titleMedium)
        if (tags.isNotEmpty()) Caption(tags.joinToString("   ·   "))
        data.crew?.let { FactRow(ResultFact(stringResource(R.string.report_team), it, null)) }
        driver.nickname?.takeIf { it != driver.name }?.let { FactRow(ResultFact(stringResource(R.string.box_alias), it, null)) }
        driver.bestKart?.takeIf { it != driver.kart }?.let { KartLink(it) }
        if (driver.gap != null && data.facts.none { it.label == "До лидера" }) {
            FactRow(ResultFact("До лидера", driver.gap, null))
        }
        data.facts.filterNot {
            it.comparison == null && (it.label == "Лучший круг" && it.value == driver.best ||
                it.label == "Средний круг" && it.value == driver.average ||
                it.label == "Круги" && it.value == driver.count?.toString() ||
                it.label == "Карт" && it.value == driver.kart)
        }.forEach { FactRow(it) }
    }
    if (data.pits.isNotEmpty()) item { PitList(data.pits, false) }
    items(data.stints) { stint ->
        var expanded by rememberSaveable { mutableStateOf(false) }
        Entry(stringResource(R.string.report_stint, stint.number),
            stint.facts.firstOrNull { it.label == "Лучший круг" }?.value?.let { stringResource(R.string.best) + " " + it }, {}, {
                if (expanded) stint.facts.forEach { FactRow(it) }
            }) { expanded = !expanded }
    }
}

@Composable
internal fun lapNotes(lap: Lap): String {
    val info = lap.live
    val details = lap.details
    val gap = details.gap?.let { resultGapLabel(it, true) } ?: info?.gap?.let { "+" + lapTime(it) }
        ?: info?.gapLaps?.let { pluralStringResource(R.plurals.gap_laps, it, it) }
    val interval = details.interval?.let { resultGapLabel(it, true) } ?: info?.interval?.let { "+" + lapTime(it) }
        ?: info?.intervalLaps?.let { pluralStringResource(R.plurals.gap_laps, it, it) }
    val notes = listOfNotNull(info?.kart?.let { stringResource(R.string.kart, it) },
        gap?.let { stringResource(R.string.to_leader) + " " + it },
        interval?.let { stringResource(R.string.to_ahead) + " " + it },
        details.stint?.let { stringResource(R.string.report_stint, it) },
        details.raceLap?.takeIf { it != lap.number }?.let { stringResource(R.string.report_race_lap, it) },
        details.recorded?.let { clock.format(Instant.ofEpochSecond(it)) },
        if (details.sectorOnly) stringResource(R.string.chart_partial) else null)
    return (notes + details.labels.filterNot { it == "Старт" }.map { protocolLabel(it) }).joinToString(" · ")
}
