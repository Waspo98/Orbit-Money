package app.overbay.orbit.ui.goals.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.domain.GoalAllocationEngine.AllocationConflict
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.util.LocalOrbitHaptics

/**
 * M3E confirmation modal shown when an account's total goal allocations exceed 100% or allocatable funds.
 * Allows household owners to rebalance by reducing allocations on other goals, or cancel to adjust allocations.
 *
 */
@Composable
fun GoalConflictDialog(
    conflicts: List<AllocationConflict>,
    onConfirmSteal: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        title = "Account Over-Allocation Detected",
        confirmText = "Reduce Other Goals & Save",
        dismissText = "Adjust Allocations",
        onConfirm = {
            haptics.confirm()
            onConfirmSteal()
        },
        bodySpacing = 10.dp
    ) {
        Text(
            text = "Saving this goal will exceed available funds or 100% allocation on the following account(s):",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        conflicts.forEach { conflict ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Text(
                    text = "• ${conflict.accountName}",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val otherNames = conflict.conflictingGoals.joinToString(", ") { it.name }
                Text(
                    text = "Other goals linked: $otherNames",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
                if (conflict.totalPercent > 100.0) {
                    Text(
                        text = "Total combined percentage: ${conflict.totalPercent.toInt()}% (> 100%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.danger
                    )
                } else if (conflict.totalAllocatedCents > conflict.allocatableCents) {
                    Text(
                        text = "Total allocated: ${MoneyUtils.formatCents(conflict.totalAllocatedCents)} (Available: ${MoneyUtils.formatCents(conflict.allocatableCents)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.danger
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Would you like to prioritize this goal and reduce allocations on the other goals automatically?",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
