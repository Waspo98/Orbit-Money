package app.overbay.orbit.ui.accounts.loans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitActionChip
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.util.LocalOrbitHaptics

@Composable
fun LoanPaymentLedgerSection(
    entries: List<LoanPaymentEntry>,
    transactionsById: Map<Long, Transaction>,
    onSelectEntry: (LoanPaymentEntry) -> Unit,
    onLinkTransaction: () -> Unit,
    onLogManualPayment: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors
    val newestFirst = remember(entries) { entries.asReversed() }

    OrbitSectionCard(
        title = "Payment Ledger (${newestFirst.size})",
        subtitle = "Tap any payment to inspect, override split, or unlink",
        modifier = modifier.fillMaxWidth()
    ) {
        if (newestFirst.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "No payments applied yet. Link an existing checking payment, set up Auto-Link in Edit Terms, or log a manual payment.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrbitActionChip(label = "Link Transaction", onClick = onLinkTransaction)
                    OrbitActionChip(label = "Log Payment", onClick = onLogManualPayment)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                newestFirst.forEachIndexed { index, entry ->
                    val linkedTxn = entry.sourceTransactionId?.let { transactionsById[it] }
                    val formattedDate = remember(entry.paymentDate) {
                        LocalDateUtils.parseIsoDate(entry.paymentDate)?.let {
                            LocalDateUtils.formatDisplayDate(it)
                        } ?: entry.paymentDate
                    }
                    val badgeLabel = when {
                        entry.isUserOverride -> "Custom Split"
                        entry.paymentKind == LoanPaymentKind.EXTRA_PRINCIPAL -> "Extra Principal"
                        entry.isRuleMatched -> "Auto-Rule"
                        entry.sourceTransactionId != null -> "Linked Txn"
                        else -> "Manual"
                    }
                    val totalPi = (entry.principalCents + entry.interestCents).coerceAtLeast(1L)
                    val principalRatio = (entry.principalCents.toFloat() / totalPi.toFloat()).coerceIn(0f, 1f)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                haptics.tick()
                                onSelectEntry(entry)
                            }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formattedDate,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                    ) {
                                        Text(
                                            text = badgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                val desc = linkedTxn?.effectiveMerchant ?: entry.notes
                                if (!desc.isNullOrBlank()) {
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = MoneyUtils.formatCents(entry.totalPaidCents),
                                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Bal ${MoneyUtils.formatCents(entry.balanceAfterCents)}",
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        // Principal vs Interest split bar + numbers
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Principal ${MoneyUtils.formatCents(entry.principalCents)}",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = colors.income,
                                fontSize = 11.sp
                            )
                            Text(
                                text = buildString {
                                    append("Interest ${MoneyUtils.formatCents(entry.interestCents)}")
                                    if (entry.escrowCents > 0L) {
                                        append(" • Escrow ${MoneyUtils.formatCents(entry.escrowCents)}")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                color = colors.expense,
                                fontSize = 11.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.expense.copy(alpha = 0.35f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(principalRatio)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(colors.income)
                            )
                        }
                    }

                    if (index < newestFirst.lastIndex) {
                        HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}
