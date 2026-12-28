package app.overbay.orbit.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.theme.OrbitTheme

/**
 * Total bottom clearance occupied by the centered [FloatingBottomDock] when visible
 * (includes pill height, vertical margins, and system navigation bar insets).
 * Consumed by FABs, batch action bars, detail panes, and scrollable feeds so nothing sits
 * obscured beneath the floating dock.
 */
val LocalFloatingBottomDockInset = compositionLocalOf { 0.dp }

/**
 * Sleek centered floating M3E pill dock used on unfolded foldables and tablet viewports
 * (non-desktop-web) so primary tabs stay comfortably grouped without stretching full-width.
 */
@Composable
internal fun FloatingBottomDock(
    primaryTabs: List<NavTabItem>,
    currentKey: OrbitNavKey,
    isSecondaryRoute: Boolean,
    onTabSelected: (OrbitNavKey) -> Unit,
    onOpenMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .defaultMinSize(minHeight = BOTTOM_BAR_MIN_HEIGHT)
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                primaryTabs.forEach { tab ->
                    BottomNavTabItem(
                        title = tab.title,
                        icon = tab.icon,
                        selected = isTabSelected(tab.key, currentKey),
                        topPadding = 6.dp,
                        bottomPadding = 6.dp,
                        labelWidthScale = 1f,
                        onClick = { onTabSelected(tab.key) },
                        modifier = Modifier.weight(1f)
                    )
                }
                BottomNavTabItem(
                    title = "More",
                    icon = OrbitIcons.MoreHoriz,
                    selected = isSecondaryRoute,
                    topPadding = 6.dp,
                    bottomPadding = 6.dp,
                    labelWidthScale = 1f,
                    onClick = onOpenMore,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
