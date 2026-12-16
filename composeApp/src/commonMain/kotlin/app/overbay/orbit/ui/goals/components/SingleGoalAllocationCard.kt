package app.overbay.orbit.ui.goals.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Goal
import app.overbay.orbit.data.model.GoalAllocation
import app.overbay.orbit.data.model.GoalAllocationType
import app.overbay.orbit.domain.GoalAllocationEngine
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.CurrencyTextField
import app.overbay.orbit.ui.components.OrbitDropdownField
import app.overbay.orbit.ui.components.orbitMorphContentTransform
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.max

/**
 * Editable allocation card for a single funding account on a savings goal.
 * Uses Waterfall math: Leave Unallocated -> Fixed goals -> % share of remaining balance.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SingleAllocationCard(
    allocation: GoalAllocation,
    eligibleAccounts: List<Account>,
    existingGoals: List<Goal>,
    editingGoalId: Long,
    onChange: (GoalAllocation) -> Unit,
    onDelete: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val currentAccount = eligibleAccounts.find { it.id == allocation.accountId }
    val currentBalance = currentAccount?.currentBalanceCents ?: 0L
    val excludeGoalId = if (editingGoalId > 0L) editingGoalId else allocation.goalId

    val otherGoalsOnAccount = remember(existingGoals, excludeGoalId, currentAccount) {
        if (currentAccount == null) emptyList()
        else existingGoals
            .filter { it.id != excludeGoalId && it.id > 0L }
            .mapNotNull { g ->
                val match = g.allocations.firstOrNull { it.accountId == currentAccount.id }
                if (match != null) g.name to match else null
            }
    }

    val otherAllocs = remember(otherGoalsOnAccount) { otherGoalsOnAccount.map { it.second } }
    val pool = remember(currentBalance, allocation, otherAllocs) {
        GoalAllocationEngine.computeAccountPool(currentBalance, otherAllocs + allocation)
    }
    val otherFixedCents = remember(otherAllocs) {
        otherAllocs
            .filter { it.allocationType == GoalAllocationType.FIXED }
            .sumOf { it.allocationAmountCents.coerceAtLeast(0L) }
    }
    val availableForFixedCents = max(0L, pool.allocatableCents - otherFixedCents)
    val maxOtherReserveCents = remember(otherAllocs) {
        otherAllocs.maxOfOrNull { it.reserveAmountCents.coerceAtLeast(0L) } ?: 0L
    }
    val otherPercentTotal = remember(otherAllocs) {
        otherAllocs
            .filter { it.allocationType == GoalAllocationType.PERCENT }
            .sumOf { it.allocationPercent }
    }
    val otherPercentCents = remember(pool.percentPoolCents, otherPercentTotal) {
        MoneyUtils.multiplyPercent(pool.percentPoolCents, otherPercentTotal)
    }
    val openBalanceCents = max(0L, pool.percentPoolCents - otherPercentCents)
    val thisAllocationCents = GoalAllocationEngine.resolveAllocationAmountCents(
        allocation = allocation,
        pool = pool,
        capFixedToAllocatable = true
    )
    val unclaimedPercent = (100.0 - otherPercentTotal).coerceIn(0.0, 100.0)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header Row: Account Selector & Delete Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OrbitDropdownField(
                    label = "Source Account",
                    selectedText = currentAccount?.name ?: allocation.accountName.ifBlank { "Select Account" },
                    options = eligibleAccounts,
                    optionLabel = { "${it.name} (${it.type.displayName} · ${MoneyUtils.formatCents(it.currentBalanceCents)})" },
                    onOptionSelected = { acct ->
                        onChange(allocation.copy(accountId = acct.id, accountName = acct.name))
                    },
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.padding(start = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Remove Allocation",
                        tint = OrbitTheme.colors.danger
                    )
                }
            }

            // Remaining / Open Balance Summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val summaryLabel = if (allocation.allocationType == GoalAllocationType.PERCENT) {
                    "Remaining Pool: ${MoneyUtils.formatCents(pool.percentPoolCents, showCents = false)} (of ${MoneyUtils.formatCents(currentBalance, showCents = false)})"
                } else {
                    "Open Balance: ${MoneyUtils.formatCents(openBalanceCents, showCents = false)} (of ${MoneyUtils.formatCents(currentBalance, showCents = false)})"
                }
                Text(
                    text = summaryLabel,
                    style = TabularNumStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Chips for other goals already allocated on this account
            if (otherGoalsOnAccount.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Other goals on this account:",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.outline
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        otherGoalsOnAccount.forEach { (name, otherAlloc) ->
                            val desc = if (otherAlloc.allocationType == GoalAllocationType.PERCENT) {
                                "${otherAlloc.allocationPercent.toInt()}%"
                            } else {
                                MoneyUtils.formatCents(otherAlloc.allocationAmountCents, showCents = false)
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = "$name: $desc",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Leave Unallocated Input (applied first before fixed & % allocations)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CurrencyTextField(
                    cents = allocation.reserveAmountCents,
                    onCentsChange = { onChange(allocation.copy(reserveAmountCents = it)) },
                    label = "Leave Unallocated"
                )
                Text(
                    text = if (maxOtherReserveCents > allocation.reserveAmountCents) {
                        "Another goal already leaves ${MoneyUtils.formatCents(maxOtherReserveCents, showCents = false)} unallocated on this account."
                    } else {
                        "Held back in this account; % goals use what's left above this."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Allocation Type Toggle (% Percent vs $ Fixed)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = allocation.allocationType == GoalAllocationType.PERCENT,
                    onClick = {
                        haptics.tick()
                        onChange(allocation.copy(allocationType = GoalAllocationType.PERCENT))
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {},
                    label = { Text("% Percent", style = MaterialTheme.typography.labelMedium) }
                )
                SegmentedButton(
                    selected = allocation.allocationType == GoalAllocationType.FIXED,
                    onClick = {
                        haptics.tick()
                        onChange(allocation.copy(allocationType = GoalAllocationType.FIXED))
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {},
                    label = { Text("$ Fixed", style = MaterialTheme.typography.labelMedium) }
                )
            }

            // Percent or Amount input with Interactive Slider & Live Dollar Preview
            AnimatedContent(
                targetState = allocation.allocationType,
                transitionSpec = { orbitMorphContentTransform(clip = false) },
                modifier = Modifier.fillMaxWidth()
            ) { allocType ->
                if (allocType == GoalAllocationType.PERCENT) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Share of Remaining",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${allocation.allocationPercent.toInt()}% · ${MoneyUtils.formatCents(thisAllocationCents, showCents = false)}",
                                style = TabularNumStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = allocation.allocationPercent.toFloat(),
                            onValueChange = { onChange(allocation.copy(allocationPercent = it.toDouble())) },
                            valueRange = 0f..100f,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (pool.percentPoolCents <= 0L) {
                            Text(
                                text = "$0 remaining after Leave Unallocated and fixed goals.",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (otherPercentTotal > 0.0) {
                            Text(
                                text = "${unclaimedPercent.toInt()}% of remaining pool unclaimed by other % goals.",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    val currentDollars = (allocation.allocationAmountCents / 100L).toFloat()
                    val maxFixedDollars = maxOf(10f, (availableForFixedCents / 100L).toFloat(), currentDollars)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Fixed Allocation Amount",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = MoneyUtils.formatCents(allocation.allocationAmountCents, showCents = false),
                                style = TabularNumStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = currentDollars.coerceIn(0f, maxFixedDollars),
                            onValueChange = { onChange(allocation.copy(allocationAmountCents = it.toLong() * 100L)) },
                            valueRange = 0f..maxFixedDollars,
                            modifier = Modifier.fillMaxWidth()
                        )
                        CurrencyTextField(
                            cents = allocation.allocationAmountCents,
                            onCentsChange = { onChange(allocation.copy(allocationAmountCents = it)) },
                            label = "Type Exact Amount"
                        )
                    }
                }
            }
        }
    }
}
