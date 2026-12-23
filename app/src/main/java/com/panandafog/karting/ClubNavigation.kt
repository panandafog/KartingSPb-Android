package com.panandafog.karting

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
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
private fun clubName(club: Club) = if (club == Club.PRIMO) stringResource(club.title)
    else stringResource(R.string.club, stringResource(club.title))

@Composable
internal fun ClubHeading(club: Club, label: Int, menu: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(MaterialTheme.shapes.medium)
        .clickable(onClickLabel = stringResource(R.string.club_actions), onClick = menu)
        .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(clubName(club), style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(painterResource(R.drawable.expand), null, Modifier.padding(start = 6.dp).size(20.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        if (LocalDensity.current.fontScale <= 1.2f) FlagPattern()
    }
}

@Composable
private fun FlagPattern() {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(68.dp, 40.dp)) {
        val cell = 10.dp.toPx()
        rotate(-10f) {
            for (row in 0..2) for (column in 0..5) {
                if ((row + column) % 2 == 0) {
                    drawRect(ink.copy(alpha = 0.12f + column * 0.14f),
                        Offset((column + 0.7f - row * 0.25f) * cell, (row + 0.5f) * cell), Size(cell, cell))
                }
            }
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
        DockTabs(tab, select)
    }
}

@Composable
private fun DockTabs(tab: MainTab, select: (MainTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val radius = 24.dp
    val inset = 4.dp
    val itemShape = RoundedCornerShape(radius - inset)
    val position = animateFloatAsState(
        targetValue = tab.ordinal.toFloat(), animationSpec = tween(320), label = "Club tab"
    )
    Surface(
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
        shape = RoundedCornerShape(radius), shadowElevation = 8.dp,
        color = colors.surfaceContainerHigh, contentColor = colors.onSurfaceVariant
    ) {
        Row(
            Modifier.padding(inset).selectableGroup()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    val width = size.width / MainTab.entries.size
                    val left = position.value * width
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - width - left else left
                    val origin = Offset(x, 0f)
                    val bounds = Size(width, size.height)
                    val corner = CornerRadius((radius - inset).toPx())
                    // Tint only the glyphs inside the moving shape, then paint its fill behind them.
                    drawRoundRect(colors.onPrimary, origin, bounds, corner, blendMode = BlendMode.SrcAtop)
                    drawRoundRect(colors.primary, origin, bounds, corner, blendMode = BlendMode.DstOver)
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainTab.entries.forEach { item ->
                DockItem(item, tab == item, itemShape, Modifier.weight(1f)) { select(item) }
            }
        }
    }
}

@Composable
private fun DockItem(item: MainTab, selected: Boolean, shape: RoundedCornerShape, modifier: Modifier, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = tween(if (pressed) 75 else 150),
        label = "Tab press"
    )
    val outline = when {
        focused -> Modifier.border(2.dp, LocalContentColor.current, shape)
        hovered -> Modifier.border(1.dp, LocalContentColor.current.copy(alpha = 0.5f), shape)
        else -> Modifier
    }
    Column(
        modifier.then(outline)
            .selectable(
                selected = selected, role = Role.Tab, onClick = onClick,
                interactionSource = interactions, indication = null
            )
            // Only the artwork scales. The tap target and sliding indicator stay full-size.
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .heightIn(min = 56.dp).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        Icon(painterResource(item.icon), null, Modifier.size(24.dp))
        Text(stringResource(item.label), style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClubActions(club: Club, canSwitch: Boolean, dismiss: () -> Unit,
                         select: (Club) -> Unit, refresh: (() -> Unit)?, settings: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.club_picker), style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 6.dp, bottom = 12.dp))
            Column(Modifier.selectableGroup().clip(MaterialTheme.shapes.large),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Club.entries.forEach { option ->
                    val active = option == club
                    Surface(color = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraSmall) {
                        Row(Modifier.fillMaxWidth().selectable(active, enabled = canSwitch, role = Role.RadioButton) {
                            dismiss()
                            if (!active) select(option)
                        }.padding(horizontal = 16.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(clubName(option), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            RadioButton(active, onClick = null, enabled = canSwitch)
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (refresh != null) FilledTonalButton({ dismiss(); refresh() }, Modifier.weight(1f),
                    contentPadding = PaddingValues(10.dp)) {
                    Icon(painterResource(R.drawable.refresh), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.refresh))
                }
                Button({ dismiss(); settings() }, Modifier.weight(1f), contentPadding = PaddingValues(10.dp)) {
                    Icon(painterResource(R.drawable.settings), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.radio_menu))
                }
            }
        }
    }
}
