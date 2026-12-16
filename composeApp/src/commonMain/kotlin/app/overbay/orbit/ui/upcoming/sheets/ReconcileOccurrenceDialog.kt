package app.overbay.orbit.ui.upcoming.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.UpcomingEngine
import app.overbay.orbit.domain.UpcomingItemScheduleStatus
import app.overbay.orbit.domain.UpcomingRowBadgeKind
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitDropdownField
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.components.OrbitSheetHeader
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.abs

@Composable
fun ReconcileOccurrenceDialog(
    item: UpcomingItem,
    recentTransactions: List<Transaction> = emptyList(),
    scheduleStatus: UpcomingItemScheduleStatus? = null,
    matchedTransaction: Transaction? = null,
    onMarkPaid: (upcomingId: Long, date: String, matchedTxnId: Long?) -> Unit,
    onSkipMissed: (upcomingId: Long, date: String) -> Unit,
    onResetPending: (upcomingId: Long, date: String) -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val isIncome = item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME
    val isExpense = !isIncome
    val targetDate = scheduleStatus?.effectiveNextDate ?: item.nextDate
    val latestMatched = scheduleStatus?.latestMatchedOccurrence
    val isMissed = scheduleStatus?.badgeKind == UpcomingRowBadgeKind.MISSED

    // Find plausible candidate matches from recent posted transactions
    val candidateMatches = remember(item, recentTransactions, latestMatched) {
        val target = item.merchant ?: item.name
        val alreadyMatchedId = latestMatched?.matchedTransactionId
        recentTransactions.filter { txn ->
            txn.id != alreadyMatchedId &&
                !txn.effectiveIsIgnored && !txn.effectiveIsTransfer &&
                (if (isIncome) txn.effectiveAmountCents > 0L else txn.effectiveAmountCents < 0L) &&
                UpcomingEngine.textMatchScore(target, txn.effectiveMerchant) >= UpcomingEngine.MIN_MERCHANT_SCORE
        }.take(8)
    }

    var selectedTxnId by rememberSaveable(item.id, targetDate, candidateMatches.firstOrNull()?.id) {
        mutableStateOf<Long?>(candidateMatches.firstOrNull()?.id)
    }

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        footer = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        haptics.confirm()
                        onMarkPaid(item.id, targetDate, selectedTxnId)
                    },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isExpense) "Mark Paid" else "Mark Received",
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 44.dp)
                    ) {
                        Text("Cancel", textAlign = TextAlign.Center)
                    }
                    OutlinedButton(
                        onClick = {
                            haptics.tick()
                            onSkipMissed(item.id, targetDate)
                        },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 44.dp)
                    ) {
                        Text("Skip Occurrence", textAlign = TextAlign.Center)
                    }
                }
            }
        }
    ) {
        OrbitSheetHeader(
            title = if (isExpense) "Reconcile Bill Occurrence" else "Reconcile Income Occurrence",
            onDismiss = onDismiss,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )
        HorizontalDivider(thickness = 1.dp, color = OrbitTheme.colors.cardBorder)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name.ifBlank { item.merchant ?: "Recurring Item" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Next Unpaid Due: $targetDate",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Text(
                            text = MoneyUtils.formatCents(abs(item.amountCents)),
                            style = TabularNumStyle.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isExpense) OrbitTheme.colors.expense else OrbitTheme.colors.income
                            )
                        )
                    }
                }

                if (latestMatched != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = OrbitTheme.colors.income.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, OrbitTheme.colors.income.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                val paidVerb = if (isExpense) "Paid" else "Received"
                                val postedDate = latestMatched.matchedAt ?: latestMatched.expectedDate
                                Text(
                                    text = "$paidVerb · $postedDate (cycle ${latestMatched.expectedDate})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = OrbitTheme.colors.income
                                )
                                if (matchedTransaction != null) {
                                    Text(
                                        text = "${matchedTransaction.effectiveMerchant} · ${MoneyUtils.formatCents(abs(matchedTransaction.effectiveAmountCents))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            TextButton(
                                onClick = {
                                    haptics.tick()
                                    onResetPending(item.id, latestMatched.expectedDate)
                                }
                            ) {
                                Text("Undo Match", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (isMissed) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "This occurrence passed the 4-day grace window without a matching posted transaction. Link a transaction below, mark it manually, or skip it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                OrbitAccordionVisibility(visible = candidateMatches.isNotEmpty()) {
                    Column {
                        Text(
                            text = "LINK POSTED TRANSACTION (OPTIONAL)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        val selectedMatch = candidateMatches.find { it.id == selectedTxnId }
                        OrbitDropdownField(
                            label = "Matched Transaction",
                            selectedText = selectedMatch?.let {
                                "${it.effectiveMerchant} · ${it.effectiveDate} (${MoneyUtils.formatCents(abs(it.effectiveAmountCents))})"
                            } ?: "Record New Transaction Automatically",
                            options = candidateMatches,
                            optionLabel = {
                                "${it.effectiveMerchant} · ${it.effectiveDate} (${MoneyUtils.formatCents(abs(it.effectiveAmountCents))})"
                            },
                            onOptionSelected = { selectedTxnId = it.id },
                            nullOptionLabel = "Record New Transaction Automatically",
                            onNullSelected = { selectedTxnId = null }
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }

                Text(
                    text = "Marking as paid advances the recurring schedule to the next occurrence date.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
        }
    }
}
