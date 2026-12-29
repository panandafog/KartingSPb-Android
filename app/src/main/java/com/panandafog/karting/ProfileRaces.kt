package com.panandafog.karting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@Composable
internal fun MyRacesLink(filtered: Boolean = false, showAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.open_mine), onClick = showAll)
        .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.mine), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(if (filtered) R.string.profile_period_races else R.string.full_archive), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
        Chevron(direction = ChevronDirection.FORWARD)
    }
}

@Composable
internal fun <T> MyRacesSection(
    races: List<T>?, best: (T) -> String?, showAll: () -> Unit, filtered: Boolean = false, row: @Composable (T, PaceColors) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MyRacesLink(filtered, showAll)
        if (races != null) {
            val recent = races.take(5)
            val colors = PaceColors(recent.mapNotNull { displayedLap(best(it)) })
            if (recent.isEmpty()) Caption(stringResource(R.string.empty))
            recent.forEach { row(it, colors) }
        }
    }
}

@Composable
internal fun BoxRaceHistory(account: BoxAccount, club: BoxClub, progress: ProfileProgress<PersonalRace>?) {
    var selected by remember(club) { mutableStateOf<PersonalRace?>(null) }
    var showAll by remember(club) { mutableStateOf(false) }
    val races = progress?.items?.takeUnless { it.isEmpty() && progress.loading }
    MyRacesSection(races, PersonalRace::best, { showAll = true }, filtered = progress?.all == false) { race, colors ->
        PersonalRaceRow(race, colors) { selected = race }
    }
    if (showAll || selected != null) {
        val close = { showAll = false; selected = null }
        Dialog(close, properties = fullScreenDialogProperties) {
            PersonalPanel(account, club, close, initialRace = selected, initialPeriod = progress?.period ?: "all",
                initialStart = progress?.data?.start)
        }
    }
}

@Composable
internal fun PersonalRaceRow(row: PersonalRace, colors: PaceColors, open: () -> Unit) {
    Entry(row.name ?: stringResource(R.string.race), row.best, {}, {
        Caption(listOfNotNull(row.date, row.position?.let { "P$it" }).joinToString(" · "))
    }, tint = colors[row.best], open = open)
}

@Composable
internal fun PrimoRaceRow(race: PrimoHeat, colors: PaceColors, open: () -> Unit) {
    Entry(race.name, race.best, {
        race.rank?.let { Text(it, Modifier.widthIn(min = 34.dp), color = MaterialTheme.colorScheme.primary) }
    }, {
        val kart = race.kart?.let { stringResource(R.string.kart, it) }
        Caption(listOfNotNull(race.date, race.track, kart).joinToString(" · "))
    }, tint = colors[race.best], open = open)
}

@Composable
internal fun ArchiveRaceRow(row: PilotHeat, colors: PaceColors, open: () -> Unit) {
    Entry(row.name.ifBlank { stringResource(R.string.race) }, row.best, {}, {
        Caption(listOfNotNull(row.date, row.kart?.let { stringResource(R.string.kart, it) }).joinToString(" · "))
    }, tint = colors[row.best], open = open)
}
