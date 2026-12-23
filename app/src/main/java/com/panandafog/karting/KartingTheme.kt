package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun graphite(accent: Color) = darkColorScheme(
    background = Color(0xFF101113), onBackground = Color(0xFFF9F7F4),
    surface = Color(0xFF202125), onSurface = Color(0xFFF9F7F4),
    surfaceVariant = Color(0xFF393A40), onSurfaceVariant = Color(0xFFC0BDB9),
    surfaceContainerLowest = Color(0xFF0C0D10), surfaceContainerLow = Color(0xFF191A1E),
    surfaceContainer = Color(0xFF202125), surfaceContainerHigh = Color(0xFF2A2B30),
    surfaceContainerHighest = Color(0xFF35363B), surfaceDim = Color(0xFF141518),
    surfaceBright = Color(0xFF414247), outlineVariant = Color(0xFF4A4948), outline = Color(0xFF98958F),
    primary = accent, onPrimary = Color(0xFF271300),
    primaryContainer = Color(0xFF553015), onPrimaryContainer = Color(0xFFFFDABE),
    secondary = Color(0xFFFFBD88), onSecondary = Color(0xFF432000),
    secondaryContainer = Color(0xFF493223), onSecondaryContainer = Color(0xFFFFDABE),
    tertiary = Color(0xFFA3E8D0), onTertiary = Color(0xFF00382D),
    tertiaryContainer = Color(0xFF164D41), onTertiaryContainer = Color(0xFFBCF6E3),
    inversePrimary = Color(0xFF914600)
)

private val type = Typography().let {
    it.copy(
        headlineSmall = it.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.55).sp),
        titleLarge = it.titleLarge.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        labelLarge = it.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelMedium = it.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    )
}

private val corners = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(30.dp)
)

@Composable
internal fun KartingTheme(content: @Composable () -> Unit) {
    val accent = colorResource(R.color.karting_accent)
    val colors = remember(accent) { graphite(accent) }
    MaterialExpressiveTheme(colorScheme = colors, shapes = corners, typography = type, content = content)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ChoicePair(first: Int, second: Int, secondSelected: Boolean, modifier: Modifier = Modifier,
                        select: (Boolean) -> Unit) {
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (right in listOf(false, true)) {
            ToggleButton(
                checked = secondSelected == right,
                onCheckedChange = { select(right) },
                shapes = if (right) ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else ButtonGroupDefaults.connectedLeadingButtonShapes(),
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    checkedContainerColor = MaterialTheme.colorScheme.primary,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            ) { Text(stringResource(if (right) second else first)) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun KartingLoader(modifier: Modifier = Modifier) {
    LoadingIndicator(modifier)
}

internal fun medalColor(place: Int): Color? = when (place) {
    1 -> Color(0xFFFFCD62)
    2 -> Color(0xFFCCD5E0)
    3 -> Color(0xFFF3AA80)
    else -> null
}

@Composable
internal fun RankBadge(place: Int) {
    val medal = medalColor(place)
    Box(Modifier.padding(end = 10.dp).widthIn(min = 32.dp), contentAlignment = Alignment.Center) {
        if (medal == null) {
            Text(place.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Surface(shape = CircleShape, color = medal, contentColor = Color.Black) {
                Box(Modifier.sizeIn(minWidth = 32.dp, minHeight = 32.dp), contentAlignment = Alignment.Center) {
                    Text(place.toString(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
internal fun ProfileHeader(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
