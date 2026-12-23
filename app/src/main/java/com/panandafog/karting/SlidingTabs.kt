package com.panandafog.karting

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

@Composable
internal fun <T> SlidingTabs(
    items: List<T>, selected: T, select: (T) -> Unit, modifier: Modifier = Modifier,
    compact: Boolean = false, content: @Composable ColumnScope.(T) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val radius = if (compact) 18.dp else 24.dp
    val inset = 4.dp
    val itemShape = RoundedCornerShape(radius - inset)
    val position = animateFloatAsState(
        targetValue = items.indexOf(selected).toFloat(), animationSpec = tween(if (compact) 240 else 320),
        label = "Selected tab"
    )
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(radius), shadowElevation = if (compact) 0.dp else 8.dp,
        color = colors.surfaceContainerHigh, contentColor = colors.onSurfaceVariant
    ) {
        Row(
            Modifier.padding(inset).selectableGroup()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    val width = size.width / items.size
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
            items.forEach { item ->
                SlidingTab(selected == item, itemShape, Modifier.weight(1f), compact, { select(item) }) {
                    content(item)
                }
            }
        }
    }
}

@Composable
private fun SlidingTab(
    selected: Boolean, shape: RoundedCornerShape, modifier: Modifier, compact: Boolean,
    onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit
) {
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
            .heightIn(min = if (compact) 40.dp else 56.dp).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        content()
    }
}
