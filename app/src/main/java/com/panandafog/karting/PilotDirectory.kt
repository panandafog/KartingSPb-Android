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

@Composable
internal fun PilotAvatar(row: PilotRow, large: Boolean = false) {
    PilotPortrait(row, Modifier.padding(end = 12.dp).size(if (large) 76.dp else 36.dp), large)
}

@Composable
internal fun pilotPhoto(person: String?): android.graphics.Bitmap? {
    val book = LocalPilots.current
    val bitmap by key(book, person, book.portraitRevision) {
        val cached = remember { person?.let(book::cachedPortrait) }
        produceState(cached) {
            if (cached == null && person != null) value = book.portrait(person)
        }
    }
    return bitmap
}

@Composable
private fun PilotPortrait(row: PilotRow, modifier: Modifier, large: Boolean = false) {
    val shape = modifier.clip(CircleShape)
    val image = pilotPhoto(row.person)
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
internal fun PilotSummary(row: PilotRow) {
    val book = LocalPilots.current
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically) {
        PilotAvatar(row, large = true)
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.headlineSmall)
            row.alias?.takeIf { it != row.name }?.let { Caption(it) }
            if (row.me) Text(stringResource(R.string.you), color = MaterialTheme.colorScheme.primary)
            Caption(listOfNotNull(row.id?.let { "#$it" }, row.person?.let { "Activity Box · $it" }).joinToString(" · "))
        }
    }
    row.best?.let { Caption("Activity Box · " + stringResource(R.string.best) + " " + lapTime(it)) }
    row.wins?.let { Caption(stringResource(R.string.wins_in_mine, it)) }
    TextButton(onClick = { scope.launch { book.toggleFavorite(row) } }) {
        Text(stringResource(if (row.favorite) R.string.remove_favorite else R.string.add_favorite))
    }
    if (!book.signedIn && row.id != null) {
        TextButton(onClick = { scope.launch { book.toggleMe(row) } }) {
            Text(stringResource(if (row.me) R.string.not_me else R.string.this_is_me))
        }
    }
}

@Composable
internal fun PilotDirectory(openPilot: (Long) -> Unit, page: PilotList = PilotList.DIRECTORY, back: () -> Unit) {
    val book = LocalPilots.current
    var query by rememberSaveable { mutableStateOf("") }
    val favorites = page == PilotList.FAVORITES
    val request = LocalPageRefresh.current
    LaunchedEffect(book, favorites, request) {
        if (request?.running == true) request.track { book.load(refresh = true) }
        else if (!favorites) book.load()
    }
    var selected by remember { mutableStateOf<PilotRow?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var matches by remember { mutableStateOf<List<PilotRow>?>(null) }
    LaunchedEffect(query, book.rows, favorites) {
        if (query.isNotBlank()) delay(120)
        matches = book.search(if (favorites) book.rows.filter { it.favorite } else book.rows, query)
    }
    BackHandler(onBack = back)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
        Text(stringResource(page.title), style = MaterialTheme.typography.titleLarge)
    }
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
        if (matches?.isEmpty() == true && (favorites || !book.loading)) item {
            Caption(stringResource(if (favorites && query.isBlank()) R.string.empty_favorites else R.string.empty))
        }
        items(matches.orEmpty(), key = { it.key }) { row ->
            Entry(row.name, row.best?.let(::lapTime), { PilotAvatar(row) }, {
                Caption(listOfNotNull(if (row.me) stringResource(R.string.you) else null,
                    row.id?.let { "#$it" }, row.person?.let { "Activity Box · $it" }).joinToString(" · "))
            }) { row.id?.let(openPilot) ?: run { selected = row } }
        }
        if (!favorites && book.loading) item { LoadingRows(if (book.rows.isEmpty()) 5 else 1) }
        else if (!favorites && book.next != null) item {
            TextButton(onClick = { scope.launch { book.load(older = true) } }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.older_pilots))
            }
        }
    }
    selected?.let { original ->
        val row = book.rows.firstOrNull { it.same(original) } ?: original
        AlertDialog(onDismissRequest = { selected = null },
            text = { Column { PilotSummary(row) } },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(stringResource(android.R.string.ok)) } })
    }
}
