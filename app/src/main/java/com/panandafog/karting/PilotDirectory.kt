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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PilotAvatar(row: PilotRow, large: Boolean = false) {
    val book = LocalPilots.current
    val person = row.person
    val bitmap by key(book, person, book.portraitRevision) {
        val cached = remember { person?.let(book::cachedPortrait) }
        produceState(cached) {
            if (cached == null && person != null) value = book.portrait(person)
        }
    }
    val shape = Modifier.padding(end = 12.dp).size(if (large) 76.dp else 36.dp).clip(CircleShape)
    val image = bitmap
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
    val book = LocalPilots.current
    val linked = if (id != null && person == null) book.rows.firstOrNull { it.id == id } else null
    PilotAvatar(linked ?: PilotRow(id, person, name))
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
internal fun PilotDirectory(openPilot: (Long) -> Unit, backLabel: Int = R.string.rankings, back: () -> Unit) {
    val book = LocalPilots.current
    var query by rememberSaveable { mutableStateOf("") }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<PilotRow?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var matches by remember { mutableStateOf(emptyList<PilotRow>()) }
    LaunchedEffect(query, book.rows, favorites) {
        if (query.isNotBlank()) delay(120)
        matches = book.search(book.rows.filter { !favorites || it.favorite }, query)
    }
    LaunchedEffect(query, favorites) { list.scrollToItem(0) }
    BackHandler(onBack = back)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
        TextButton(onClick = back) { Text("‹ " + stringResource(backLabel)) }
        Spacer(Modifier.weight(1f))
        FilterChip(favorites, { favorites = !favorites }, { Text(stringResource(R.string.favorites)) })
    }
    OutlinedTextField(query, { query = it }, singleLine = true,
        label = { Text(stringResource(R.string.find_pilot)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    LazyColumn(state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (book.unavailable.isNotEmpty()) item {
            TextButton(onClick = { scope.launch { book.load(refresh = true) } }) {
                Text(stringResource(R.string.partial_directory, book.unavailable.map { stringResource(it) }.joinToString(", ")))
            }
        }
        if (!book.loading && matches.isEmpty()) item { Caption(stringResource(R.string.empty)) }
        items(matches, key = { it.key }) { row ->
            Entry(row.name, row.best?.let(::lapTime), { PilotAvatar(row) }, {
                Caption(listOfNotNull(if (row.me) stringResource(R.string.you) else null,
                    row.id?.let { "#$it" }, row.person?.let { "Activity Box · $it" }).joinToString(" · "))
            }) { row.id?.let(openPilot) ?: run { selected = row } }
        }
        if (book.loading) item { LoadingRows(if (book.rows.isEmpty()) 5 else 1) }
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
