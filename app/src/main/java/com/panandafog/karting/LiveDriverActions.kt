package com.panandafog.karting

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch

// Never turn a name match into a saved identity. Conflicting links require a manual choice.
internal fun LiveDriverResult.favoritePilot(directory: List<PilotRow>): PilotRow? {
    if (target.club == Club.PRIMO) return null
    val driver = target.driver
    val id = driver.publicId?.takeIf { it > 0 }
    val member = person?.takeIf { it.isNotBlank() }
    if (id == null && member == null) return null
    val pilot = PilotRow(id, member, driver.name)
    val linked = directory.filter { it.same(pilot) }
    if (linked.isEmpty()) return pilot
    val match = linked.singleOrNull() ?: return null
    if (id != null && match.id != null && id != match.id) return null
    if (member != null && match.person != null && member != match.person) return null
    return match
}

@Composable
internal fun LiveDriverActions(selection: LiveDriverResult, feed: ClubFeed, portraits: Map<LivePortrait, String>,
                               now: Long, directory: List<PilotRow>, setFavorite: suspend (PilotRow, Boolean) -> Unit,
                               dismiss: () -> Unit) {
    val monitor = LocalMonitor.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    fun save(row: PilotRow, favorite: Boolean) {
        scope.launch {
            setFavorite(row, favorite)
            dismiss()
        }
    }

    val (profile, present) = rememberLiveDriver(selection, feed.board, portraits)
    val driver = profile.target.driver
    if (searching) {
        DetailPage(stringResource(R.string.add_favorite), dismiss) {
            PilotDirectoryList(PilotList.DIRECTORY, driver.name.takeUnless { it == "–" }.orEmpty(), choosingFavorite = true) {
                save(it, true)
            }
        }
        return
    }

    val pilot = remember(directory, driver.publicId, driver.name, profile.person) { profile.favoritePilot(directory) }
    val available = present && profile.target.initial.fresh(now)
    MenuSheet(R.string.live_driver_actions, dismiss) {
        val kart = driver.kart?.let { stringResource(R.string.kart, it) }
        Text(listOfNotNull(driver.name, kart).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
        if (!available) {
            val reason = when {
                feed.board?.disconnected == true -> R.string.reconnect
                !present -> R.string.driver_missing
                else -> R.string.stale
            }
            Caption(stringResource(reason))
        }
        SettingsGroup {
            DropdownMenuItem(text = { Text(stringResource(R.string.driver_display)) },
                enabled = available,
                leadingIcon = { Icon(painterResource(R.drawable.speedometer), null) }, onClick = {
                    val target = profile.update(feed.board, portraits)?.target
                    if (target != null && monitor.openDisplay(target)) dismiss()
                })
            if (selection.target.club != Club.PRIMO) {
                val favorite = pilot?.favorite == true
                DropdownMenuItem(
                    text = { Text(stringResource(if (favorite) R.string.remove_favorite else R.string.add_favorite)) },
                    leadingIcon = {
                        Icon(painterResource(if (favorite) R.drawable.favorite_star_filled else R.drawable.favorite_star), null)
                    }, onClick = {
                        if (pilot == null) searching = true else save(pilot, !favorite)
                    })
            }
        }
    }
}
