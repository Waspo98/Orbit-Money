package app.overbay.orbit.ui.goals.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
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
import app.overbay.orbit.ui.components.EmptyStateCard
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitActionChip
import app.overbay.orbit.ui.components.OrbitAnimatedEntryColumn
import app.overbay.orbit.ui.components.OrbitEntryKeyGenerator
import app.overbay.orbit.ui.components.rememberAnimatedExternalEntries
import app.overbay.orbit.util.LocalOrbitHaptics

/**
 * Multi-account allocation rows editor allowing household owners to assign savings percentages
 * or fixed dollar amounts across eligible asset accounts with Leave Unallocated protection.
 */
@Composable
fun GoalAllocationRowEditor(
    allocations: List<GoalAllocation>,
    accounts: List<Account>,
    existingGoals: List<Goal> = emptyList(),
    editingGoalId: Long = 0L,
    onAllocationsChange: (List<GoalAllocation>) -> Unit,
    resetKey: Any = Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val eligibleAccounts = remember(accounts) {
        accounts.filter { GoalAllocationEngine.isAccountEligible(it) }
    }
    val keyGen = remember(resetKey) { OrbitEntryKeyGenerator() }
    val rowKeys = remember(resetKey) {
        mutableStateListOf<Long>().apply {
            repeat(allocations.size) { add(keyGen.nextKey()) }
        }
    }
    while (rowKeys.size < allocations.size) {
        rowKeys.add(keyGen.nextKey())
    }
    while (rowKeys.size > allocations.size) {
        rowKeys.removeAt(rowKeys.lastIndex)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "ACCOUNT ALLOCATIONS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Fund this goal from one or multiple asset accounts",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (eligibleAccounts.isNotEmpty()) {
                OrbitActionChip(
                    label = "+ Add Account",
                    leadingIcon = Icons.Default.Add,
                    onClick = {
                        haptics.tick()
                        val unused = eligibleAccounts.firstOrNull { acct ->
                            allocations.none { it.accountId == acct.id }
                        } ?: eligibleAccounts.first()
                        val newAlloc = GoalAllocation(
                            goalId = editingGoalId,
                            accountId = unused.id,
                            accountName = unused.name,
                            allocationType = GoalAllocationType.PERCENT,
                            allocationPercent = if (allocations.isEmpty()) 100.0 else 50.0,
                            allocationAmountCents = 0L,
                            reserveAmountCents = 0L
                        )
                        rowKeys.add(keyGen.nextKey())
                        onAllocationsChange(allocations + newAlloc)
                    }
                )
            }
        }

        val keyedAllocations = allocations.mapIndexed { idx, alloc -> rowKeys[idx] to alloc }
        val (allocationEntries, onAllocationRemoveFinished) = rememberAnimatedExternalEntries(
            items = keyedAllocations,
            itemKey = { it.first },
            resetKey = resetKey
        )

        Column(modifier = Modifier.fillMaxWidth()) {
            OrbitAccordionVisibility(visible = allocations.isEmpty()) {
                EmptyStateCard(
                    title = "No Accounts Linked Yet",
                    description = "Tap '+ Add Account' above to allocate savings from your checking or savings accounts."
                )
            }
            OrbitAnimatedEntryColumn(
                entries = allocationEntries,
                onRemoveFinished = onAllocationRemoveFinished,
                minActiveCount = 0,
                itemSpacing = 12.dp,
                bringIntoViewOnAdd = false
            ) { entry, _, _ ->
                SingleAllocationCard(
                    allocation = entry.value.second,
                    eligibleAccounts = eligibleAccounts,
                    existingGoals = existingGoals,
                    editingGoalId = editingGoalId,
                    onChange = { updated ->
                        if (!entry.isRemoving) {
                            val idx = rowKeys.indexOf(entry.key)
                            if (idx in allocations.indices) {
                                val list = allocations.toMutableList()
                                list[idx] = updated
                                onAllocationsChange(list)
                            }
                        }
                    },
                    onDelete = {
                        if (!entry.isRemoving) {
                            haptics.reject()
                            val idx = rowKeys.indexOf(entry.key)
                            if (idx in allocations.indices) {
                                val list = allocations.toMutableList()
                                list.removeAt(idx)
                                rowKeys.removeAt(idx)
                                onAllocationsChange(list)
                            }
                        }
                    }
                )
            }
        }
    }
}
