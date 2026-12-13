package app.overbay.orbit.ui.upcoming.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.ui.components.EmptyStateCard
import app.overbay.orbit.ui.components.OrbitBadge
import app.overbay.orbit.ui.components.OrbitModalScaffold
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.upcoming.components.UpcomingCandidateRow

@Composable
fun UpcomingSuggestionsSheet(
    candidates: List<RecurringCandidate>,
    candidatesByKind: Map<UpcomingKind, List<RecurringCandidate>>,
    highConfidenceCount: Int,
    categoryMap: Map<Long, Category>,
    accountMap: Map<Long, Account>,
    onQuickAccept: (RecurringCandidate) -> Unit,
    onTrackHighConfidence: () -> Unit,
    onReviewCandidate: (RecurringCandidate) -> Unit,
    onDismissCandidate: (RecurringCandidate) -> Unit,
    onAddFromTransaction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasBulkAction = highConfidenceCount >= 2

    OrbitModalSheet(onDismissRequest = onDismiss, modifier = modifier) {
        OrbitModalScaffold(
            title = "Detected Recurring Items",
            subtitle = "Auto-identified income, subscriptions, bills, and giving from your transactions.",
            onDismiss = onDismiss,
            confirmText = if (hasBulkAction) "Track $highConfidenceCount Top" else "Done",
            onConfirm = {
                if (hasBulkAction) onTrackHighConfidence() else onDismiss()
            },
            dismissText = if (hasBulkAction) "Close" else null,
            bodySpacing = 12.dp
        ) {
            if (candidates.isEmpty()) {
                EmptyStateCard(
                    title = "You're All Caught Up!",
                    description = "All detected recurring items have been tracked or dismissed."
                )
            } else {
                val orderedKinds = listOf(
                    UpcomingKind.INCOME to "Income",
                    UpcomingKind.SUBSCRIPTION to "Subscriptions",
                    UpcomingKind.BILL to "Bills",
                    UpcomingKind.GIVING to "Giving"
                )
                orderedKinds.forEach { (kind, label) ->
                    val group = candidatesByKind[kind].orEmpty()
                    if (group.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            OrbitBadge(text = group.size.toString())
                        }
                        group.forEach { candidate ->
                            UpcomingCandidateRow(
                                candidate = candidate,
                                category = candidate.suggestedCategoryId?.let { categoryMap[it] },
                                accountName = candidate.suggestedAccountId?.let { accountMap[it]?.name },
                                onQuickAccept = { onQuickAccept(candidate) },
                                onReview = { onReviewCandidate(candidate) },
                                onDismiss = { onDismissCandidate(candidate) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            OutlinedButton(
                onClick = {
                    onDismiss()
                    onAddFromTransaction()
                },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Add From Transaction",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
