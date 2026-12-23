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
            LaunchedEffect(book) { book.load() }
            PilotDirectory(openPilot, R.string.profile) { searching = false }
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
                Text(pilot.name, style = MaterialTheme.typography.headlineSmall)
                ProgressCard(book.club, remember(pilot) { pilot.heats.map(::ProgressRun) }, pilot.races)
            }
        }
        OutlinedButton({ openPilot(id) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_mine)) }
    }
    TextButton(find, Modifier.fillMaxWidth()) { Text(stringResource(R.string.find_self)) }
}
