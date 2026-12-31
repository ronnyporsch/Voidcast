package de.ronnyporsch.voidcast.ui.components

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TooltipIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
    iconSize: Dp = 24.dp,
    /** E.g. to know whether it's being pressed. */
    interactionSource: MutableInteractionSource? = null,
    /** Shown after [icon], both a bit smaller, in a wider button. */
    secondIcon: ImageVector? = null,
    /** E.g. on touch screens, where there's no right-click. */
    onLongClick: (() -> Unit)? = null,
) {
    val tooltipState = rememberTooltipState()
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = rememberInWindowTooltipPositionProvider(),
        tooltip = {
            PlainTooltip {
                Text(contentDescription)
            }
        },
        state = tooltipState
    ) {
        val iconTint = if (enabled) tint else tint.copy(alpha = 0.38f)
        val buttonModifier = if (secondIcon != null) modifier.width(56.dp) else modifier
        val content: @Composable () -> Unit = {
            if (secondIcon == null) {
                Icon(icon, contentDescription, Modifier.size(iconSize), iconTint)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription, Modifier.size(iconSize * 0.8f), iconTint)
                    Icon(secondIcon, null, Modifier.size(iconSize * 0.8f), iconTint)
                }
            }
        }
        if (onLongClick == null) {
            IconButton(onClick = onClick, modifier = buttonModifier, enabled = enabled, interactionSource = interactionSource) {
                content()
            }
        } else {
            // Like an IconButton, which has no long click
            Box(
                modifier = buttonModifier
                    .minimumInteractiveComponentSize()
                    .size(40.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = ripple(),
                        enabled = enabled,
                        role = Role.Button,
                        onLongClick = {
                            // A long press on a touch screen shows the tooltip too, which would cover what it opens
                            scope.launch { tooltipState.dismiss() }
                            onLongClick()
                        },
                        onClick = onClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                content()
            }
        }
    }
}

/**
 * Places a tooltip centered above its anchor (below if there's no room above), moved sideways as far as needed to
 * stay inside the window: Material's plain tooltip position provider lets it run off the edge.
 */
@Composable
fun rememberInWindowTooltipPositionProvider(spacing: Dp = 4.dp): PopupPositionProvider {
    val spacingPx = with(LocalDensity.current) { spacing.roundToPx() }
    return remember(spacingPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset = tooltipPosition(anchorBounds, windowSize, popupContentSize, spacingPx)
        }
    }
}

internal fun tooltipPosition(anchor: IntRect, window: IntSize, tooltip: IntSize, spacing: Int): IntOffset {
    val centered = anchor.left + (anchor.width - tooltip.width) / 2
    // Prefers the left edge if the tooltip is wider than the window
    val x = centered.coerceAtMost(window.width - tooltip.width).coerceAtLeast(0)
    val above = anchor.top - tooltip.height - spacing
    val y = if (above >= 0) above else anchor.bottom + spacing
    return IntOffset(x, y)
}
