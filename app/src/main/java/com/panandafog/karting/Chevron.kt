package com.panandafog.karting

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal enum class ChevronDirection { VERTICAL, FORWARD, BACK }

@Composable
internal fun Chevron(
    modifier: Modifier = Modifier,
    direction: ChevronDirection = ChevronDirection.VERTICAL,
    expanded: Boolean = false,
    description: String? = null,
    tint: Color = MaterialTheme.colorScheme.outline
) {
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
    val angle = when (direction) {
        ChevronDirection.VERTICAL -> if (expanded) 180f else 0f
        ChevronDirection.FORWARD -> forward
        ChevronDirection.BACK -> -forward
    }
    Icon(painterResource(R.drawable.expand), description, modifier.size(22.dp).rotate(angle), tint = tint)
}

@Composable
internal fun RowScope.DisclosureLabel(title: String, expanded: Boolean) {
    Text(title, Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.onSurface)
    Chevron(Modifier.padding(start = 6.dp), expanded = expanded)
}
