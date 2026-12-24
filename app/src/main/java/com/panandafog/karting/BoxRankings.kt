package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter

private val rankDate = DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm").withZone(ProgressRun.moscow)
internal fun Long.rankDate(): String = rankDate.format(Instant.ofEpochSecond(this))

@Composable
internal fun RankingFallback(value: Load<BoxRank>?, retry: () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        when (value) {
            null -> Caption(stringResource(R.string.rank_box_login))
            Load.Error -> TextButton(retry) {
                Text(stringResource(R.string.partial_directory, stringResource(R.string.box_ranking)))
            }
            is Load.Ready -> if (value.items.isEmpty()) Caption(stringResource(R.string.rank_box_empty))
            Load.Loading -> Unit
        }
    }
}

@Composable
internal fun BoxPilotRankings(days: Int, records: Load<BoxRank>, retry: () -> Unit, openPilot: (Long) -> Unit) {
    RankingDivider()
    val book = LocalPilots.current
    var selected by remember(book, days) { mutableStateOf<PilotRow?>(null) }
    key(book, days) {
        Results(records, rememberLazyListState(), retry) { rows ->
            item { Caption(stringResource(R.string.box_ranking)) }
            itemsIndexed(rows) { index, record ->
                val person = record.person
                val name = record.name ?: stringResource(R.string.rank_unknown)
                val pilot = person?.let { id ->
                    book.rows.firstOrNull { it.person == id } ?: PilotRow(null, id, name, best = record.ms)
                }
                Entry(name, lapTime(record.ms), {
                    RankBadge(record.rank.takeIf { it > 0 } ?: (index + 1))
                    PublicAvatar(pilot?.id, name, person)
                }, {
                    Caption(listOfNotNull(
                        if (pilot?.me == true) stringResource(R.string.you) else null,
                        record.kart?.let { stringResource(R.string.kart, it) }, record.date?.rankDate(),
                        if (person == null) stringResource(R.string.rank_no_id) else null
                    ).joinToString(" · "))
                }, open = pilot?.let { row -> { row.id?.let(openPilot) ?: run { selected = row } } })
            }
        }
    }
    selected?.let { MemberDialog(it, openPilot) { selected = null } }
}
