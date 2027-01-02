package com.panandafog.karting

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Only the end of scrollable content clears the dock. Its viewport extends behind the bar.
internal val LocalDockInset = compositionLocalOf { 0.dp }

@Composable
internal fun pagePadding() = PaddingValues(
    start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalDockInset.current
)

@Composable
internal fun HeaderDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
}

internal enum class MainTab(val label: Int, val icon: Int) {
    CLUB(R.string.club_tab, R.drawable.ic_race),
    LIVE(R.string.live, R.drawable.live_signal),
    RANKINGS(R.string.rankings, R.drawable.podium),
    PROFILE(R.string.profile, R.drawable.profile)
}

@Composable
internal fun clubName(club: Club) = if (club == Club.PRIMO) stringResource(club.title)
    else stringResource(R.string.club, stringResource(club.title))

@Composable
internal fun ClubHeading(club: Club, label: Int, menu: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.clip(MaterialTheme.shapes.medium)
        .clickable(onClickLabel = stringResource(R.string.club_picker), onClick = menu)
        .padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(clubName(club), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Chevron(Modifier.padding(start = 10.dp).size(26.dp))
        }
    }
}

@Composable
internal fun ClubDock(tab: MainTab, select: (MainTab) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    // Soften the last visible row without reserving any extra layout space.
    Box(modifier.fillMaxWidth().drawWithCache {
        val overlap = 16.dp.toPx()
        val fade = Brush.verticalGradient(
            0f to colors.background.copy(alpha = 0f),
            0.34f to colors.background.copy(alpha = 0.65f),
            1f to colors.background,
            startY = -overlap, endY = size.height
        )
        onDrawBehind {
            drawRect(fade, Offset(0f, -overlap), Size(size.width, size.height + overlap))
        }
    }.padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) {
        SlidingTabs(MainTab.entries, tab, select, Modifier.widthIn(max = 480.dp).fillMaxWidth()) { item ->
            Icon(painterResource(item.icon), null, Modifier.size(24.dp))
            Text(stringResource(item.label), style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MenuSheet(title: Int, close: () -> Unit, modifier: Modifier = Modifier,
                       scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = close, sheetState = sheet,
        modifier = modifier.windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top)).padding(top = 12.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 12.dp))
        Column(Modifier.fillMaxWidth().verticalScroll(scroll)
            .padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@Composable
internal fun ConfirmationSheet(title: Int, message: String, action: Int, dismiss: () -> Unit,
                               enabled: Boolean = true, destructive: Boolean = false, confirm: () -> Unit) {
    MenuSheet(title, dismiss) {
        Text(message, Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodyLarge)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val colors = MaterialTheme.colorScheme
            Button(onClick = confirm, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                colors = if (destructive) ButtonDefaults.buttonColors(
                    containerColor = colors.error, contentColor = colors.onError
                ) else ButtonDefaults.buttonColors()) {
                Text(stringResource(action))
            }
            TextButton(onClick = dismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    }
}

@Composable
internal fun SheetOption(label: String, selected: Boolean, enabled: Boolean = true, select: () -> Unit) {
    Surface(color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraSmall) {
        Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = select)
            .padding(horizontal = 16.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            RadioButton(selected, onClick = null, enabled = enabled)
        }
    }
}

@Composable
internal fun ClubPicker(club: Club, canSwitch: Boolean, dismiss: () -> Unit, select: (Club) -> Unit) {
    MenuSheet(R.string.club_picker, dismiss) {
        Column(Modifier.selectableGroup().clip(MaterialTheme.shapes.large),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Club.entries.forEach { option ->
                val active = option == club
                SheetOption(clubName(option), active, canSwitch) {
                    dismiss()
                    if (!active) select(option)
                }
            }
        }
    }
}
