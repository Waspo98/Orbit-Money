package app.overbay.orbit.ui.upcoming.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.labelWithEmoji
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.RecurringEstimatePreview
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitScaleBadgeVisibility
import app.overbay.orbit.ui.components.orbitMorphContentTransform

@Composable
fun RecurringEstimatePreviewWindow(
    merchantQuery: String,
    isExpense: Boolean,
    amountStrategy: AmountStrategy,
    lookbackMonths: Int,
    preview: RecurringEstimatePreview,
    accounts: List<Account>,
    categories: List<Category>,
    modifier: Modifier = Modifier
) {
    val hasMerchant = merchantQuery.isNotBlank()
    val isHistoryAvg = amountStrategy == AmountStrategy.HISTORY_AVERAGE
    val accountMap = remember(accounts) { accounts.associateBy { it.id } }
    val categoryMap = remember(categories) { categories.associateBy { it.id } }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "Estimate Source Transactions",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isHistoryAvg) {
                            "ESTIMATE TRANSACTIONS (${lookbackMonths}M)"
                        } else {
                            "RECENT MATCHING TRANSACTIONS"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OrbitScaleBadgeVisibility(visible = hasMerchant) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val avgCents = preview.estimatedAverageCents
                        if (isHistoryAvg && avgCents != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "Avg ${MoneyUtils.formatCents(avgCents)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        val count = preview.totalMatchCount
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "$count match${if (count == 1) "" else "es"}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            val bodyMode = when {
                !hasMerchant -> 0
                preview.matchingTransactions.isEmpty() -> 1
                else -> 2
            }
            AnimatedContent(
                targetState = bodyMode,
                transitionSpec = { orbitMorphContentTransform() },
                modifier = Modifier.fillMaxWidth()
            ) { mode ->
                when (mode) {
                    0 -> Text(
                        text = "Enter a merchant name above to preview transactions used for estimates.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                    1 -> {
                        val directionLabel = if (isExpense) "expense" else "income"
                        val emptyText = if (isHistoryAvg) {
                            "No matching $directionLabel transactions in the past $lookbackMonths months. The entered amount will be used as fallback."
                        } else {
                            "No past $directionLabel transactions match this merchant yet."
                        }
                        Text(
                            text = emptyText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            preview.matchingTransactions.forEach { txn ->
                                RecurringEstimatePreviewRow(
                                    transaction = txn,
                                    accountName = accountMap[txn.accountId]?.name ?: txn.accountName,
                                    categoryLabel = txn.effectiveCategoryId?.let { categoryMap[it]?.labelWithEmoji }
                                )
                            }
                            val outlierNote = if (preview.excludedOutlierCount > 0) {
                                " · ${preview.excludedOutlierCount} outlier${if (preview.excludedOutlierCount == 1) "" else "s"} (>25% from avg) excluded"
                            } else {
                                ""
                            }
                            val footerText = when {
                                preview.totalMatchCount > preview.matchingTransactions.size -> {
                                    val suffix = if (isHistoryAvg) " used in this average" else ""
                                    "Showing latest ${preview.matchingTransactions.size} of ${preview.totalMatchCount} matching transactions$suffix$outlierNote"
                                }
                                isHistoryAvg -> {
                                    val count = preview.totalMatchCount
                                    "Averaging $count transaction${if (count == 1) "" else "s"} from the past $lookbackMonths months$outlierNote"
                                }
                                outlierNote.isNotEmpty() -> outlierNote.removePrefix(" · ")
                                else -> null
                            }
                            if (footerText != null) {
                                Text(
                                    text = footerText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecurringEstimatePreviewRow(
    transaction: Transaction,
    accountName: String,
    categoryLabel: String?
) {
    val colors = OrbitTheme.colors
    val metaText = remember(
        transaction.effectiveDate,
        accountName,
        categoryLabel,
        transaction.originalMerchant,
        transaction.effectiveMerchant
    ) {
        buildList {
            add(transaction.effectiveDate)
            if (accountName.isNotBlank()) add(accountName)
            if (!categoryLabel.isNullOrBlank()) add(categoryLabel)
            if (transaction.originalMerchant.isNotBlank() && transaction.originalMerchant != transaction.effectiveMerchant) {
                add("Orig: ${transaction.originalMerchant}")
            }
        }.joinToString(" • ")
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = transaction.effectiveMerchant.ifBlank { transaction.originalMerchant },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = MoneyUtils.formatCents(transaction.effectiveAmountCents, signed = true),
                style = TabularNumStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                color = if (transaction.effectiveAmountCents > 0L) colors.income else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
