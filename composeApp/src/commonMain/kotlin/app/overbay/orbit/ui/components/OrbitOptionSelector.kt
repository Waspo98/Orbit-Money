package app.overbay.orbit.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.util.LocalOrbitHaptics

/**
 * Uniform equal-width Material 3 Expressive tonal tile grid for fixed form pickers
 * (5+ options or variable-length labels where wrapping chips look ragged).
 *
 * Uses [columns] equal-weight columns with invisible fillers on partial final rows
 * so every option shares identical proportions.
 */
@Composable
fun <T> OrbitOptionGrid(
    items: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    enabled: Boolean = true,
    showCheck: Boolean = true,
    trailingTile: (@Composable (Modifier) -> Unit)? = null
) {
    OrbitOptionGrid(
        items = items,
        isSelected = { it == selected },
        onSelect = onSelect,
        label = label,
        modifier = modifier,
        columns = columns,
        enabled = enabled,
        showCheck = showCheck,
        trailingTile = trailingTile
    )
}

/**
 * Multi-select / predicate-based overload of [OrbitOptionGrid] so single-select and
 * multi-select grids share identical 2-column / 3-column M3E tile geometry.
 */
@Composable
fun <T> OrbitOptionGrid(
    items: List<T>,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    enabled: Boolean = true,
    showCheck: Boolean = true,
    trailingTile: (@Composable (Modifier) -> Unit)? = null
) {
    val safeColumns = columns.coerceAtLeast(1)
    val totalSlots = items.size + if (trailingTile != null) 1 else 0
    val rowCount = (totalSlots + safeColumns - 1) / safeColumns

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (rowIdx in 0 until rowCount) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (colIdx in 0 until safeColumns) {
                    val slotIdx = rowIdx * safeColumns + colIdx
                    when {
                        slotIdx < items.size -> {
                            val item = items[slotIdx]
                            OrbitOptionTile(
                                label = label(item),
                                selected = isSelected(item),
                                onClick = { onSelect(item) },
                                enabled = enabled,
                                showCheck = showCheck,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        slotIdx == items.size && trailingTile != null -> {
                            trailingTile(Modifier.weight(1f))
                        }
                        else -> {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Individual M3E tonal tile used inside [OrbitOptionGrid] and custom trailing slots.
 */
@Composable
fun OrbitOptionTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showCheck: Boolean = true,
    leadingIcon: ImageVector? = null
) {
    val haptics = LocalOrbitHaptics.current
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = OrbitSprings.ColorEffectsFast,
        label = "optionTileBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else OrbitTheme.colors.cardBorder,
        animationSpec = OrbitSprings.ColorEffectsFast,
        label = "optionTileBorder"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = OrbitSprings.ColorEffectsFast,
        label = "optionTileText"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 1.5.dp else 1.dp,
        animationSpec = OrbitSprings.DpSpatialFast,
        label = "optionTileBorderWidth"
    )
    val shape = RoundedCornerShape(12.dp)

    Surface(
        shape = shape,
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
        modifier = modifier
            .alpha(if (enabled) 1f else 0.55f)
            .orbitTactilePress(enabled = enabled)
            .clip(shape)
            .clickable(enabled = enabled) {
                haptics.tick()
                onClick()
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon != null && !selected) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            if (showCheck) {
                OrbitHorizontalReveal(visible = selected) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Soft Material 3 Expressive tonal choice pill replacing raw Material [FilterChip]
 * for dynamic, scrollable, or multi-select option strips.
 *
 * Smoothly morphs corner radius (`10.dp` rounded-rect -> `20.dp` capsule) and tonal fill
 * via spring physics on selection.
 */
@Composable
fun OrbitChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingEmoji: String? = null,
    showCheckOnSelected: Boolean = false,
    compact: Boolean = false,
    textStyle: TextStyle? = null
) {
    val haptics = LocalOrbitHaptics.current
    val cornerRadius by animateDpAsState(
        targetValue = if (selected) 20.dp else 10.dp,
        animationSpec = OrbitSprings.DpSpatialFast,
        label = "choicePillCorner"
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = OrbitSprings.ColorEffectsFast,
        label = "choicePillBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        } else {
            OrbitTheme.colors.cardBorder.copy(alpha = 0.8f)
        },
        animationSpec = OrbitSprings.ColorEffectsFast,
        label = "choicePillBorder"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = OrbitSprings.ColorEffectsFast,
        label = "choicePillText"
    )

    val shape = RoundedCornerShape(cornerRadius)
    val resolvedStyle = (textStyle ?: MaterialTheme.typography.labelMedium.copy(
        fontSize = if (compact) 11.5.sp else 12.5.sp
    )).copy(
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
    )

    Surface(
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .alpha(if (enabled) 1f else 0.55f)
            .orbitTactilePress(enabled = enabled)
            .clip(shape)
            .clickable(enabled = enabled) {
                haptics.tick()
                onClick()
            }
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = if (compact) 32.dp else 36.dp)
                .padding(
                    horizontal = if (compact) 11.dp else 13.dp,
                    vertical = if (compact) 5.dp else 7.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (showCheckOnSelected) {
                OrbitHorizontalReveal(visible = selected) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                    }
                }
            }
            if (!leadingEmoji.isNullOrBlank()) {
                Text(
                    text = leadingEmoji,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = if (compact) 12.sp else 13.5.sp
                )
            }
            Text(
                text = label,
                style = resolvedStyle,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
