package com.panandafog.karting

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource

// A race opened from a driver's kart must not replace the original race or its selected driver.
internal val LocalPrimoKartRace = compositionLocalOf<@Composable (Race, () -> Unit) -> Unit> {
    error("No Primo archive")
}
internal val LocalPrimoKartPath = compositionLocalOf { emptySet<Int>() }

// Cabinet data can contain a kart class such as "SR5 R". Only the numbered
// karts from the classification can be looked up in the public archive.
internal fun primoKartNumber(raw: String?, opened: Set<Int> = emptySet()): Int? {
    val digits = raw?.let(::kartNumber) ?: return null
    if (digits.any { it !in '0'..'9' }) return null
    return digits.toIntOrNull()?.takeIf { it > 0 && it !in opened }
}

@Composable
internal fun PrimoKartWindow(number: Int, close: () -> Unit, initialDays: Int = 14,
                             ranking: Load<PrimoKart>? = null, retryRanking: () -> Unit = {}) {
    var selected by remember(number) { mutableStateOf<Race?>(null) }
    val open: (Race) -> Unit = { selected = it }
    CompositionLocalProvider(LocalPrimoKartPath provides (LocalPrimoKartPath.current + number)) {
        DetailPage(stringResource(R.string.kart, number.toString()), close) {
            KartPeriods(initialDays, canShowSaved = false) { period ->
                val days = checkNotNull(period)
                if (days == initialDays && ranking != null) {
                    PrimoKartResults(number, ranking, retryRanking, open)
                } else {
                    var retry by remember { mutableIntStateOf(0) }
                    val records = cachedList(PublicSnapshots.primoKarts, days, retry) { Primo.karts(days) }
                    PrimoKartResults(number, records, { retry++ }, open)
                }
            }
            selected?.let { race -> LocalPrimoKartRace.current(race) { selected = null } }
        }
    }
}

@Composable
internal fun PrimoKartRace(model: RacesModel, account: PrimoAccount, target: Race, close: () -> Unit) {
    val race = (model.history as? Load.Ready)?.items?.firstOrNull { it.id == target.id } ?: target
    var retry by remember(race.id) { mutableIntStateOf(0) }
    var selected by remember(race.id) { mutableStateOf<Driver?>(null) }
    var showAccount by remember(race.id) { mutableStateOf(false) }
    val results = cachedList(model.heats, Club.PRIMO to race.id, retry) { Archive.results(Club.PRIMO, race.id) }
    DetailPage(race.name, close) {
        val links = primoArchiveLinks(model, account, { showAccount = true }, race, results)
        Results(results, rememberLazyListState(), { retry++ }) { drivers ->
            if (drivers.all { it.laps.isEmpty() } && drivers.firstOrNull()?.details?.report?.unavailable != true) {
                item { Caption(stringResource(R.string.no_replay)) }
            }
            driverRows(drivers, primo = links, source = Provider.KART_CENTER) { selected = it }
        }
        selected?.let { driver ->
            DetailPage(driver.resultLabel(), { selected = null }) { LapTable(driver, primo = links) }
        }
        if (showAccount) DetailPage(stringResource(R.string.profile), { showAccount = false }) { PrimoScreen(account) }
    }
}
