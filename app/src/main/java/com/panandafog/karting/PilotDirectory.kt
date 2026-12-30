package com.panandafog.karting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// A ranking entry without a profile ID is a result, not a selectable pilot.
internal data class UnidentifiedRanking(val name: String, val kart: String?, val ms: Int?, val date: Long?) {
    companion object {
        fun decode(result: JSONObject) = result.getJSONArray("unidentified").objects().map {
            UnidentifiedRanking(it.getString("name"), it.value("kart"), it.positive("ms"),
                it.optLong("date").takeIf { seconds -> seconds > 0 })
        }

        fun matching(records: List<UnidentifiedRanking>, query: String): List<UnidentifiedRanking> {
            val name = query.trim()
            return if (name.isEmpty()) records else records.filter { it.name.matchesProtocolText(name) }
        }
    }
}

@Composable
internal fun PilotAvatar(row: PilotRow, large: Boolean = false) {
    PilotPortrait(row, Modifier.padding(end = 12.dp).size(if (large) 76.dp else 36.dp), large)
}

@Composable
internal fun pilotPhoto(person: String?, full: Boolean = true): android.graphics.Bitmap? {
    val book = LocalPilots.current
    val bitmap by key(book, person, full, book.portraitRevision) {
        val cached = remember { person?.let(book::cachedPortrait) }
        produceState(cached) {
            if ((cached == null || full) && person != null) value = book.portrait(person, full) ?: cached
        }
    }
    return bitmap
}

@Composable
private fun PilotPortrait(row: PilotRow, modifier: Modifier, large: Boolean = false) {
    val shape = modifier.clip(CircleShape)
    val image = pilotPhoto(row.person, full = large)
    if (image != null) {
        Image(image.asImageBitmap(), null, shape, contentScale = ContentScale.Crop)
    } else {
        Surface(modifier = shape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Box(contentAlignment = Alignment.Center) {
                Text(row.name.take(1).uppercase(), style = if (large) MaterialTheme.typography.headlineMedium
                    else MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
internal fun PublicAvatar(id: Long?, name: String, person: String? = null) {
    PublicAvatar(id, name, person, Modifier.padding(end = 12.dp).size(36.dp))
}

@Composable
internal fun PublicAvatar(id: Long?, name: String, person: String?, modifier: Modifier) {
    val book = LocalPilots.current
    val linked = if (id != null && person == null) book.rows.firstOrNull { it.id == id } else null
    PilotPortrait(linked ?: PilotRow(id, person, name), modifier)
}

@Composable
internal fun PilotDirectory(openPilot: (Long) -> Unit, page: PilotList = PilotList.DIRECTORY, back: () -> Unit) {
    BackHandler(onBack = back)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
        Text(stringResource(page.title), style = MaterialTheme.typography.titleLarge)
    }
    PilotDirectoryList(openPilot, page, "")
}

@Composable
internal fun PilotDirectoryList(openPilot: (Long) -> Unit, page: PilotList, initialQuery: String) {
    var selected by remember(LocalPilots.current, page, initialQuery) { mutableStateOf<PilotRow?>(null) }
    PilotDirectoryList(page, initialQuery) { row ->
        row.id?.let(openPilot) ?: run { selected = row }
    }
    selected?.let { PilotWindow(it) { selected = null } }
}

@Composable
internal fun PilotDirectoryList(page: PilotList, initialQuery: String, choosingFavorite: Boolean = false, choose: (PilotRow) -> Unit) {
    val book = LocalPilots.current
    var query by rememberSaveable(book, page, initialQuery) { mutableStateOf(initialQuery) }
    val favorites = page == PilotList.FAVORITES
    val request = LocalPageRefresh.current
    val clubSearch = !favorites && book.signedIn && LocalPreferBox.current
    LaunchedEffect(book, favorites, request, clubSearch) {
        if (request?.running == true) request.track {
            book.load(refresh = true)
            if (clubSearch) book.loadDirectory(refresh = true)
        } else if (!favorites) {
            book.load()
            if (clubSearch) book.loadDirectory()
        }
    }
    LaunchedEffect(book, favorites) {
        if (!favorites) book.rosters.restore(book::includeArchive)
    }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var matches by remember(book, page, query) { mutableStateOf<List<PilotRow>?>(null) }
    LaunchedEffect(book, query, book.rows, favorites, book.rosters.names) {
        if (query.isNotBlank()) delay(120)
        matches = book.search(if (favorites) book.rows.filter { it.favorite } else book.rows, query)
    }
    val unidentified = if (favorites) emptyList() else remember(book.unidentified, query) {
        UnidentifiedRanking.matching(book.unidentified, query)
    }
    val colors = remember(unidentified) { PaceColors(unidentified.mapNotNull { it.ms }) }
    var retry by remember(book) { mutableIntStateOf(0) }
    val protocols = if (book.signedIn && !favorites && query.isNotBlank() &&
        !(query.trimStart().startsWith('#') && archivePilotId(query) != null)) {
        rememberProtocolIndex(book, retry, recentOnly = true)
    } else null
    val missing = protocols?.missingRosters ?: 0
    val extra = remember(protocols, matches, query) {
        matches?.let { protocols?.pilots(query, it) }.orEmpty()
    }
    var search by remember(book) { mutableStateOf(false) }
    var preview by remember(book) { mutableStateOf<Long?>(null) }
    OutlinedTextField(query, { query = it; list.requestScrollToItem(0) }, singleLine = true,
        label = { Text(stringResource(R.string.find_pilot)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
    RankingDivider()
    LazyColumn(state = list, contentPadding = pagePadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!favorites && book.unavailable.isNotEmpty()) item {
            TextButton(onClick = { scope.launch { book.load(refresh = true) } }) {
                Text(stringResource(R.string.partial_directory, book.unavailable.map { stringResource(it) }.joinToString(", ")))
            }
        }
        if (!favorites && matches != null) pilotSearchActions(book, query, matches.orEmpty(), { direct ->
            if (choosingFavorite) preview = direct.id else choose(direct)
        }) { search = true }
        if (!favorites) directoryTools(book, scope, query.isNotBlank() || book.rosters.loading, clubSearch)
        if (missing > 0) item {
            Caption(stringResource(R.string.protocol_partial, missing))
            TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
        }
        if (matches?.isEmpty() == true && unidentified.isEmpty() && extra.isEmpty() && protocols?.loading != true && missing == 0 &&
            (favorites || (!book.loading && !book.directoryRankings.loading && !book.rosters.loading && archivePilotId(query) == null))) item {
            Caption(stringResource(if (favorites && query.isBlank()) R.string.empty_favorites else R.string.empty))
        }
        items(matches.orEmpty(), key = { it.key }) { row ->
            Entry(row.name, row.best?.let(::lapTime), { PilotAvatar(row) }, {
                Caption(listOfNotNull(if (row.me) stringResource(R.string.you) else null,
                    row.id?.let { "#$it" }, row.person?.let { stringResource(R.string.pilot_club_number, it) }).joinToString(" · "))
            }) { choose(row) }
        }
        if (extra.isNotEmpty()) {
            item { Text(stringResource(R.string.protocol_participants), style = MaterialTheme.typography.titleMedium) }
            items(extra, key = { "personal:" + it.key }) { row ->
                Entry(row.name, null, { PilotAvatar(row) }, {
                    Caption(stringResource(R.string.pilot_club_number, row.person.orEmpty()))
                }) { choose(row) }
            }
        }
        if (protocols?.loading == true && !book.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (unidentified.isNotEmpty()) {
            item {
                Text(stringResource(R.string.pilot_unidentified_results), Modifier.padding(top = 12.dp, start = 4.dp),
                    style = MaterialTheme.typography.titleMedium)
            }
            items(unidentified) { result ->
                Entry(result.name, result.ms?.let(::lapTime), { PublicAvatar(null, result.name) }, {
                    Caption(listOfNotNull(result.kart?.let { stringResource(R.string.kart, it) },
                        result.date?.rankDate()).joinToString(" · "))
                }, tint = colors[result.ms])
            }
        }
        if (!favorites && book.loading) item { LoadingRows(if (book.rows.isEmpty() && unidentified.isEmpty()) 5 else 1) }
        else if (!favorites && query.isBlank() && book.next != null) item {
            TextButton(onClick = { scope.launch { book.load(older = true) } }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.older_pilots))
            }
        }
    }
    if (search) ProtocolSearchPage(query, null) { search = false }
    preview?.let { id -> PilotWindow(id) { preview = null } }
}
