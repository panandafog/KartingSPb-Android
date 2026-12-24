package com.panandafog.karting

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class ClubLocation(data: JSONObject) {
    val website = data.getString("website")
    val hours = data.getString("hours")
    val yandex = data.getString("yandex")
    val google = data.getString("google")
    val twoGIS = data.getString("twoGIS")
}

internal data class ClubDay(val label: String, val hours: String?, val today: Boolean)

internal val Club.address get() = when (this) {
    Club.PREMIUM -> R.string.address_premium
    Club.NARVSKAYA -> R.string.address_narvskaya
    Club.PULKOVO -> R.string.address_pulkovo
    Club.REVO -> R.string.address_revo
    Club.DRIVE -> R.string.address_drive
    Club.PRIMO -> R.string.address_primo
}

internal fun Context.openClubLink(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun ClubCard(club: Club, days: List<ClubDay>) {
    val location = club.requests.location
    val context = LocalContext.current
    var maps by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val today = days.firstOrNull { it.today }
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SelectionContainer {
                Text(stringResource(club.address), style = MaterialTheme.typography.titleMedium.copy(lineBreak = LineBreak.Heading))
            }
            Row(Modifier.fillMaxWidth().clickable(enabled = days.isNotEmpty()) { expanded = !expanded }
                .heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (today != null) R.string.today_hours else R.string.regular_hours),
                    Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (today == null) location.hours else today.hours ?: "—")
                if (days.isNotEmpty()) Chevron(Modifier.padding(start = 6.dp), expanded = expanded)
            }
            if (expanded) for (day in days) {
                Row(Modifier.fillMaxWidth()) {
                    val weight = if (day.today) FontWeight.Bold else FontWeight.Normal
                    Text(day.label, Modifier.weight(1f), fontWeight = weight)
                    Text(day.hours ?: "—", fontWeight = weight)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    Button({ maps = true }, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(8.dp)) {
                        Text(stringResource(R.string.directions))
                    }
                    DropdownMenu(maps, { maps = false }) {
                        listOf(R.string.yandex_maps to location.yandex, R.string.two_gis to location.twoGIS,
                            R.string.google_maps to location.google).forEach { (name, url) ->
                            DropdownMenuItem(text = { Text(stringResource(name)) }, onClick = {
                                maps = false
                                context.openClubLink(url)
                            })
                        }
                    }
                }
                OutlinedButton({ context.openClubLink(location.website) }, Modifier.weight(1f),
                    contentPadding = PaddingValues(8.dp)) { Text(stringResource(R.string.website)) }
            }
        }
    }
}

@Composable
internal fun ClubHome(model: RacesModel, account: BoxAccount, refresh: Int, scroll: LazyListState,
                      links: PrimoLinks?, mine: () -> Unit, archive: () -> Unit, open: (Race) -> Unit) {
    val club = model.club
    val target = account.signedIn(club)
    var retry by remember(target) { mutableIntStateOf(0) }
    val schedule = target?.let { cachedList(account.schedules, it, refresh to retry) { account.hours(it) } }
    val days = (schedule as? Load.Ready)?.items.orEmpty()
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = pagePadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ClubCard(club, days) }
        if ((schedule as? Load.Ready)?.stale == true) item { CachedNotice { retry++ } }
        item {
            FilledTonalButton(onClick = mine, shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(painterResource(R.drawable.ic_race), null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.mine))
            }
        }
        if (club.usesBox) item { SavedFinishesLink() }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.races), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(archive) { Text(stringResource(R.string.full_archive)) }
            }
        }
        if (BuildConfig.DEBUG) item { diagnostics()?.Source(club.raceSource) }
        when (val history = model.history) {
            Load.Loading -> item { LoadingRows() }
            Load.Error -> item {
                Caption(stringResource(R.string.failed))
                TextButton(model::reload) { Text(stringResource(R.string.retry)) }
            }
            is Load.Ready -> {
                if (history.stale) item { CachedNotice(model::reload) }
                if (history.items.isEmpty()) item { Caption(stringResource(R.string.empty)) }
                items(history.items.take(5), key = { it.id }) { row -> RaceEntry(row, links, true, open) }
            }
        }
    }
}

@Composable
internal fun RaceEntry(row: Race, links: PrimoLinks?, dated: Boolean, open: (Race) -> Unit) {
    val title = if (links?.races?.containsKey(row.id) == true)
        row.name + " · " + stringResource(R.string.you) else row.name
    Entry(title, row.time, {}, {
        if (dated) Caption(row.date)
        val count = row.count?.let { stringResource(R.string.drivers, it).replace(' ', '\u00A0') }
        Caption(listOfNotNull(row.configuration, count).joinToString(" · "))
    }) { open(row) }
}
