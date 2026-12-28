package app.overbay.orbit.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.util.LocalDevicePosture
import app.overbay.orbit.util.LocalOrbitHaptics
import app.overbay.orbit.util.currentTaxTrackingLabels

private data class DestinationItem(
    val key: OrbitNavKey,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

/**
 * Bottom sheet displaying Orbit Money's secondary navigation destinations.
 */
@Composable
fun MoreDestinationsSheet(
    currentKey: OrbitNavKey,
    onNavigate: (OrbitNavKey) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    mhaEnabled: Boolean = false,
    hiddenRouteNames: List<String> = emptyList(),
    moreRouteOrder: List<String> = emptyList()
) {
    val haptics = LocalOrbitHaptics.current
    val posture = LocalDevicePosture.current
    val taxLabels = currentTaxTrackingLabels()
    val useTwoColumnGrid = posture.isUnfoldedOrWide

    val allSecondary = buildList {
        add(DestinationItem(OrbitNavKey.CardPerks(), "Credit Card Tracker", "Statement credits, multipliers, bonuses & 5/24", OrbitIcons.CardPerks))
        add(DestinationItem(OrbitNavKey.Upcoming, "Upcoming", "Bills, subscriptions & recurring paychecks", OrbitIcons.Upcoming))
        add(DestinationItem(OrbitNavKey.Goals, "Goals", "Target savings & sinking funds", OrbitIcons.Goals))
        add(DestinationItem(OrbitNavKey.Categories, "Categories", "Organize spending, income & transfer categories", OrbitIcons.Categories))
        add(DestinationItem(OrbitNavKey.Rules, "Rules", "Automated merchant categorization rules", OrbitIcons.Rules))
        add(DestinationItem(OrbitNavKey.SpendingTrends, "Spending Trends", "Monthly income vs. spending breakdown", OrbitIcons.SpendingTrends))
        add(DestinationItem(OrbitNavKey.NetWorth, "Net Worth", "Assets, debts, and net worth over time", OrbitIcons.NetWorth))
        if (mhaEnabled) {
            add(DestinationItem(OrbitNavKey.MhaTracker, taxLabels.navTitle, taxLabels.navSubtitle, OrbitIcons.MhaTracker))
        }
        add(DestinationItem(OrbitNavKey.HousingCalculator, "Housing Calculator", "Mortgage, rent vs. buy & affordability", OrbitIcons.HousingCalculator))
        add(DestinationItem(OrbitNavKey.RetirementCalculator, "Retirement Calculator", "Coast FIRE, nest egg & drawdowns", OrbitIcons.RetirementCalculator))
        add(DestinationItem(OrbitNavKey.Household, "Household", "Member profiles & account sharing", OrbitIcons.Household))
    }

    val lockedKeys = setOf(OrbitNavKey.Rules, OrbitNavKey.Categories)
    val visibleSecondary = allSecondary.filter { it.key in lockedKeys || it.key is OrbitNavKey.Settings || !hiddenRouteNames.contains(it.key.routeName) }
    val orderedSecondary = if (moreRouteOrder.isNotEmpty()) {
        val orderMap = moreRouteOrder.withIndex().associate { it.value to it.index }
        visibleSecondary.sortedBy { orderMap[it.key.routeName] ?: 999 }
    } else {
        visibleSecondary
    }

    val systemGroup = listOf(
        DestinationItem(OrbitNavKey.Settings(), "Settings", "Preferences, sync connections & backups", OrbitIcons.Settings)
    )

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        sheetMaxWidth = if (useTwoColumnGrid) 640.dp else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = "More",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            if (orderedSecondary.isNotEmpty()) {
                DestinationSection("More Tools", orderedSecondary, currentKey, onNavigate, onDismiss, haptics::tick, useTwoColumnGrid)
                Spacer(modifier = Modifier.height(16.dp))
            }

            DestinationSection("App Settings", systemGroup, currentKey, onNavigate, onDismiss, haptics::tick, useTwoColumnGrid = false)
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DestinationSection(
    sectionTitle: String,
    items: List<DestinationItem>,
    currentKey: OrbitNavKey,
    onNavigate: (OrbitNavKey) -> Unit,
    onDismiss: () -> Unit,
    onTick: () -> Unit,
    useTwoColumnGrid: Boolean
) {
    val sheetDismiss = LocalOrbitSheetDismiss.current
    Text(
        text = sectionTitle,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp)
    )

    val triggerItem: (DestinationItem) -> Unit = { item ->
        onTick()
        val finish = {
            onNavigate(item.key)
            onDismiss()
        }
        sheetDismiss?.invoke(finish) ?: finish()
    }

    if (useTwoColumnGrid) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { item ->
                        val isActive = currentKey == item.key || (currentKey is OrbitNavKey.CardPerks && item.key is OrbitNavKey.CardPerks)
                        DestinationGridTile(
                            item = item,
                            isActive = isActive,
                            onClick = { triggerItem(item) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        return
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder)
    ) {
        Column {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = OrbitTheme.colors.cardBorder
                    )
                }
                val isActive = currentKey == item.key || (currentKey is OrbitNavKey.CardPerks && item.key is OrbitNavKey.CardPerks)
                ListItem(
                    headlineContent = {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    supportingContent = {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    leadingContent = {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { triggerItem(item) }
                )
            }
        }
    }
}

@Composable
private fun DestinationGridTile(
    item: DestinationItem,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else OrbitTheme.colors.cardBorder
        ),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
