package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun ClubProfile(club: Club, account: BoxAccount, primo: PrimoAccount, openPilot: (Long) -> Unit) {
    val book = LocalPilots.current
    var searching by rememberSaveable { mutableStateOf(false) }
    when {
        club == Club.PRIMO -> PrimoScreen(primo)
        searching && !book.signedIn -> {
            PilotDirectory(openPilot) { searching = false }
        }
        club.usesBox -> BoxScreen(account, club) {
            HorizontalDivider()
            ArchiveProfile(openPilot) { searching = true }
        }
        else -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(pagePadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ArchiveProfile(openPilot) { searching = true }
        }
    }
}

@Composable
private fun ArchiveProfile(openPilot: (Long) -> Unit, find: () -> Unit) {
    val book = LocalPilots.current
    val id = book.myArchiveId
    diagnostics()?.Source(Provider.ARCHIVE)
    Text(stringResource(R.string.archive_profile), style = MaterialTheme.typography.titleLarge)
    if (id == null) {
        Caption(stringResource(R.string.choose_driver))
    } else {
        var attempt by remember { mutableIntStateOf(0) }
        val state = cachedList(PublicSnapshots.profiles, book.club to id, attempt) {
            listOf(PublicTiming.profile(book.club, id))
        }
        when (val result = state) {
            Load.Loading -> LoadingRows(chart = true)
            Load.Error -> TextButton({ attempt++ }) { Text(stringResource(R.string.retry_progress)) }
            is Load.Ready -> {
                if (result.stale) CachedNotice { attempt++ }
                val pilot = result.items.single()
                ProfileHeader(name = pilot.name, photo = null, payload = null)
                val period = rememberProfilePeriod(book.club, id)
                val progress = rememberProfileProgress(book.club, pilot.heats, period, ::ProgressRun)
                ProgressCard(progress, pilot.races)
                if (progress.all) ArchiveStats(pilot, pilot.heats)
                var showPeriod by remember(id) { mutableStateOf(false) }
                if (showPeriod) PilotWindow(PilotRow(id, null, pilot.name), progress.period, progress.data?.start) {
                    showPeriod = false
                }
                var selected by remember(id) { mutableStateOf<PilotHeat?>(null) }
                val races = progress.items.takeUnless { it.isEmpty() && progress.loading }
                MyRacesSection(races, PilotHeat::best, {
                    if (progress.all) openPilot(id) else showPeriod = true
                }, filtered = !progress.all) { row, colors ->
                    ArchiveRaceRow(row, colors) { selected = row }
                }
                selected?.let { heat ->
                    PilotRace(book.club, heat) { selected = null }
                }
            }
        }
        if (state !is Load.Ready) MyRacesLink { openPilot(id) }
    }
    TextButton(find, Modifier.fillMaxWidth()) { Text(stringResource(R.string.find_self)) }
}
