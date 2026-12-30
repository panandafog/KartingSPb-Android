package com.panandafog.karting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

@Composable
internal fun PilotWindow(
    member: PilotRow, initialPeriod: String = "all", initialStart: Long? = null, close: () -> Unit
) {
    Dialog(onDismissRequest = close, properties = fullScreenDialogProperties) {
        PilotPage(member, initialPeriod, initialStart, close)
    }
}

@Composable
internal fun PilotWindow(id: Long, close: () -> Unit) {
    PilotWindow(PilotRow(id, null, ""), close = close)
}

@Composable
private fun PilotPage(seed: PilotRow, initialPeriod: String, initialStart: Long?, close: () -> Unit) {
    val book = LocalPilots.current
    // Keep the entry identity stable when a manual link is created or removed on this screen.
    val row = (book.rows.firstOrNull {
        if (seed.id != null) it.id == seed.id else seed.person != null && it.person == seed.person
    } ?: seed).withArchiveName(null)
    val title = stringResource(R.string.pilot_profile)
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(close) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Caption(stringResource(book.club.title))
                    Text(title, style = MaterialTheme.typography.titleLarge)
                }
                if (row.name.isNotBlank()) PilotFavoriteButton(row)
            }
            HeaderDivider()
            key(book, seed.key) { PilotBody(row, initialPeriod, initialStart) }
        }
    }
}

@Composable
internal fun PilotFavoriteButton(row: PilotRow) {
    val book = LocalPilots.current
    val scope = rememberCoroutineScope()
    IconToggleButton(row.favorite, { favorite -> scope.launch { book.setFavorite(row, favorite) } }) {
        Icon(painterResource(if (row.favorite) R.drawable.favorite_star_filled else R.drawable.favorite_star),
            stringResource(if (row.favorite) R.string.remove_favorite else R.string.add_favorite))
    }
}

@Composable
private fun PilotBody(row: PilotRow, initialPeriod: String, initialStart: Long?) {
    val book = LocalPilots.current
    val club = book.club
    val id = row.id
    val person = row.person
    var retry by remember { mutableIntStateOf(0) }
    val archive = id?.let {
        cachedList(PublicSnapshots.profiles, club to it, retry) { listOf(PublicTiming.profile(club, it)) }
    }
    val profile = (archive as? Load.Ready)?.items?.singleOrNull()
    val expansion = remember(book, id, profile) { PilotExpansion(profile) }
    DisposableEffect(expansion) { onDispose { expansion.cancel() } }
    LaunchedEffect(book, id, profile, expansion.extra) {
        if (id != null && profile != null) book.observe(id, profile.copy(heats = expansion.heats))
    }
    LaunchedEffect(book, id, profile, retry) {
        if (id != null && profile != null) book.lookupPortrait(id, profile)
    }
    LaunchedEffect(book, retry) {
        if (book.signedIn) book.load(refresh = retry > 0)
    }
    val records = key(person) { pilotRecords(book, person, retry) }
    val saved = key(person) { savedPilotRaces(book, person, retry) }
    val history = remember(row, expansion.heats, book.personalRaces, book.participants, saved.items) {
        pilotHistory(row, expansion.heats, book.personalRaces, book.participants, saved.items)
    }
    val period = rememberProfilePeriod(initialPeriod = initialPeriod, initialStart = initialStart)
    val progress = rememberProfileProgress(club, history, period, PilotResult::progress)
    val races = progress.items
    val times = remember(races) { races.mapNotNull { displayedLap(it.best) } }
    val colors = remember(times) { PaceColors(times) }
    val resolved = row.withArchiveName(profile)
    val name = resolved.name.ifBlank { stringResource(R.string.pilot_profile) }
    val subtitle = listOfNotNull(row.alias, profile?.name).firstOrNull { it.isNotBlank() && !it.equals(name, true) }
    // PilotPage keys this body by entry identity. A late account match must not close an open protocol.
    var selected by remember { mutableStateOf<PilotResult?>(null) }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("photo") {
            ProfileHeader(name, pilotPhoto(person), null, subtitle)
            if (row.me) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.you), color = MaterialTheme.colorScheme.primary)
            }
        }
        if (archive is Load.Loading) item { LoadingRows(2, chart = true) }
        if (archive is Load.Error) item { RetryRow(R.string.failed) { retry++ } }
        if (archive is Load.Ready && archive.stale) item { CachedNotice { retry++ } }
        if (history.isNotEmpty()) item("chart") { ProgressCard(progress) }
        if (profile != null && progress.all) item("stats") { ArchiveStats(profile, expansion.heats) }
        if (person != null) item("box") {
            if (progress.all) PilotRecords(resolved, records, races)
            if (records.failed || saved.stale || book.unavailable.isNotEmpty()) {
                TextButton({ retry++ }) { Text(stringResource(R.string.pilot_retry)) }
            }
        }
        item("history") {
            val pending = archive is Load.Loading || book.loading || saved.loading || progress.loading
            Text(if (pending) stringResource(R.string.archive) else stringResource(R.string.race_count, races.size),
                style = MaterialTheme.typography.titleLarge)
            if (id != null && expansion.hasMore) {
                TextButton({ if (expansion.busy) expansion.cancel() else scope.launch { expansion.load(book, id) } }) {
                    Text(stringResource(when {
                        expansion.busy -> R.string.pilot_stop
                        expansion.failed -> R.string.retry
                        else -> R.string.pilot_more
                    }))
                }
                if (expansion.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (races.isEmpty() && archive !is Load.Loading && !progress.loading) {
                if (book.loading || saved.loading) LoadingRows(2)
                else Caption(stringResource(R.string.pilot_no_races))
            }
        }
        items(races, key = { it.key }) { race ->
            Entry(race.title.ifBlank { stringResource(R.string.race) }, race.best, {}, {
                Caption(listOfNotNull(race.date, race.position?.let { "P$it" }).joinToString(" · "))
                race.sharedLabel(row)?.let { Caption(stringResource(it)) }
                (race.archive?.kartId?.toString() ?: race.kart)?.let { KartLink(it) }
                diagnostics()?.Source(when {
                    race.archive != null && race.box != null -> Provider.ARCHIVE_AND_BOX
                    race.archive != null -> Provider.ARCHIVE
                    race.box != null -> Provider.ACTIVITY_BOX
                    else -> Provider.SAVED_LIVE
                })
            }, tint = colors[race.best]) { selected = race }
        }
        if (saved.more) item { TextButton(saved.next) { Text(stringResource(R.string.older)) } }
        item("links") {
            PilotLinksSection(resolved)
            if (id != null && profile != null) OlderPilotLookup(id, profile)
        }
    }
    selected?.let { race -> OpenPilotRace(book, race) { selected = null } }
}

@Composable
internal fun ArchiveStats(profile: PilotProfile, heats: List<PilotHeat>) {
    val best = heats.mapNotNull { displayedLap(it.best) }.minOrNull()
    if (profile.laps == null && profile.races == null && best == null) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.pilot_quarter), style = MaterialTheme.typography.titleMedium)
            diagnostics()?.Source(Provider.ARCHIVE)
            profile.laps?.let { Caption(stringResource(R.string.laps, it)) }
            profile.races?.let { Caption(stringResource(R.string.race_count, it)) }
            best?.let { PilotFact(stringResource(R.string.pilot_best), lapTime(it)) }
        }
    }
}

@Composable
internal fun PilotLinksSection(row: PilotRow) {
    val book = LocalPilots.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SelectionContainer {
                Column {
                    row.person?.let { PilotFact(stringResource(R.string.pilot_box_id), it) }
                    row.id?.let { PilotFact(stringResource(R.string.pilot_archive_id), it.toString()) }
                }
            }
            diagnostics()?.Pilot(row)
            PilotLinkControls(row)
            row.person?.let { SavedFinishesLink(it) }
            row.id?.let { id ->
                if (!book.signedIn && row.name.isNotBlank()) {
                    TextButton({ scope.launch { book.toggleMe(row) } }) {
                        Text(stringResource(if (row.me) R.string.not_me else R.string.this_is_me))
                    }
                }
                TextButton({ context.openClubLink(book.club.requests.profile(id)) }) {
                    Text(stringResource(R.string.pilot_on_site))
                }
            }
        }
    }
}
