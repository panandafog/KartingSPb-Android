package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class PilotList(val title: Int, val icon: Int) {
    DIRECTORY(R.string.directory, R.drawable.pilot_search),
    FAVORITES(R.string.favorites, R.drawable.favorite_star)
}

@Composable
internal fun PilotShortcuts(open: (PilotList) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        PilotList.entries.forEach { page ->
            if (page == PilotList.FAVORITES) VerticalDivider(Modifier.height(20.dp))
            TextButton(
                onClick = { open(page) }, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Icon(painterResource(page.icon), null, Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(stringResource(page.title), color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun RankingControls(
    karts: Boolean, select: (Boolean) -> Unit, trailing: @Composable RowScope.() -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        SlidingTabs(listOf(false, true), karts, select, Modifier.weight(1.5f), compact = true) { isKart ->
            Text(stringResource(if (isKart) R.string.karts else R.string.pilots),
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
internal fun RowScope.RankingPeriod(days: Int, select: (Int) -> Unit) {
    RankingMenu(listOf(1, 7, 14), days, { period(it) }, select)
}

@Composable
internal fun <T> RowScope.RankingMenu(
    choices: List<T>, selected: T, label: @Composable (T) -> String, select: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        Surface(onClick = { expanded = true }, color = MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.medium) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label(selected), modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                Icon(painterResource(R.drawable.expand), null, Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
        }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = {
                    Text(label(choice), color = if (choice == selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface)
                }, onClick = { expanded = false; select(choice) })
            }
        }
    }
}

@Composable
internal fun RankingDivider() {
    Spacer(Modifier.height(6.dp))
    HeaderDivider()
}
