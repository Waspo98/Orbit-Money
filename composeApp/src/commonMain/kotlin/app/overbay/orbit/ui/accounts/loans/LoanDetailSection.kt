package app.overbay.orbit.ui.accounts.loans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.domain.LoanEngine
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitActionChip
import app.overbay.orbit.ui.components.OrbitSectionCard
import kotlin.math.abs
import kotlin.math.roundToInt

private fun upcomingMonthlyEquivalentCents(item: UpcomingItem): Long {
    val amt = abs(item.amountCents)
    val interval = item.frequencyInterval.coerceAtLeast(1)
    return when (item.frequencyType) {
        RecurrenceFrequency.WEEKLY -> (amt * 52L + 6L * interval) / (12L * interval)
        RecurrenceFrequency.BIWEEKLY -> (amt * 26L + 6L * interval) / (12L * interval)
        RecurrenceFrequency.SEMIMONTHLY -> amt * 2L
        RecurrenceFrequency.MONTHLY -> (amt + interval / 2) / interval
        RecurrenceFrequency.BIMONTHLY -> (amt + 1L) / 2L
        RecurrenceFrequency.QUARTERLY -> (amt + 1L) / 3L
        RecurrenceFrequency.YEARLY -> (amt + 6L) / 12L
        RecurrenceFrequency.CUSTOM -> when (item.frequencyUnit.lowercase()) {
            "days" -> (amt * 365L + (12L * interval) / 2L) / (12L * interval)
            "weeks" -> (amt * 52L + (12L * interval) / 2L) / (12L * interval)
            else -> (amt + interval / 2) / interval
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanDetailSection(
    profile: LoanProfile,
    allTransactions: List<Transaction>,
    rules: List<TransactionRule>,
    upcomingItems: List<UpcomingItem>,
    onOpenSchedule: () -> Unit,
    onLinkTransaction: () -> Unit,
    onLogExtraPrincipal: () -> Unit,
    onEditLoanTerms: () -> Unit,
    onEditAnnualReset: (Int) -> Unit,
    onSelectPaymentEntry: (LoanPaymentEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = OrbitTheme.colors
    val todayIso = remember { LocalDateUtils.todayIsoDate() }

    val pendingMatches = remember(profile, allTransactions, rules) {
        LoanEngine.findPendingMatchesForLoan(profile, allTransactions, rules)
    }
    val replay = remember(profile, todayIso, pendingMatches) {
        LoanEngine.replayLedger(profile, profile.entries, todayIso, pendingMatches)
    }
    val schedule = remember(profile, replay.currentBalanceCents, replay.entries, todayIso) {
        LoanEngine.buildAmortizationSchedule(profile, replay.currentBalanceCents, replay.entries, todayIso)
    }
    val linkedHousingItems = remember(profile.linkedHousingUpcomingIds, upcomingItems) {
        if (profile.linkedHousingUpcomingIds.isEmpty()) emptyList()
        else upcomingItems.filter { it.id in profile.linkedHousingUpcomingIds }
    }
    val relatedHousingMonthlyCents = remember(linkedHousingItems) {
        linkedHousingItems.sumOf(::upcomingMonthlyEquivalentCents)
    }

    val aprLabel = remember(profile.aprBps) {
        val whole = profile.aprBps / 100
        val frac = (profile.aprBps % 100).toString().padStart(2, '0')
        "$whole.$frac%"
    }
    val paidPct = (replay.payoffProgressFraction * 100f).roundToInt()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OrbitSectionCard(
            title = "Loan Overview",
            subtitle = buildString {
                append(profile.interestMode.displayName)
                if (profile.interestMode != LoanInterestMode.ZERO_INTEREST) {
                    append(" • $aprLabel APR")
                }
                profile.lenderName?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Active Rate-Lock Banner for ANNUAL_RESET
                val activeLock = replay.activeResetLock
                if (profile.interestMode == LoanInterestMode.ANNUAL_RESET && activeLock != null) {
                    val scheduledPi = (profile.scheduledPaymentCents - profile.escrowPortionCents).coerceAtLeast(0L)
                    val estPrincipal = (scheduledPi - activeLock.lockedMonthlyInterestCents).coerceAtLeast(0L)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${activeLock.periodYear} Rate Lock (${loanMonthLabel(profile.resetMonth)} Balance ${MoneyUtils.formatCents(activeLock.resetBalanceCents)})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                OrbitActionChip(
                                    label = if (activeLock.isOverridden) "Custom" else "Adjust",
                                    leadingIcon = Icons.Default.Edit,
                                    onClick = { onEditAnnualReset(activeLock.periodYear) }
                                )
                            }
                            Text(
                                text = "${MoneyUtils.formatCents(activeLock.lockedMonthlyInterestCents)}/mo interest • ${MoneyUtils.formatCents(estPrincipal)}/mo principal",
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
                                fontWeight = FontWeight.SemiBold
                            )
                            replay.nextResetPreview?.let { next ->
                                Text(
                                    text = "Projected ${loanMonthLabel(next.resetMonth)} ${next.periodYear} reset (${MoneyUtils.formatCents(next.projectedResetBalanceCents)}): ${MoneyUtils.formatCents(next.projectedMonthlyInterestCents)}/mo interest • ${MoneyUtils.formatCents(next.projectedMonthlyPrincipalCents)}/mo principal",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Payoff progress bar
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Payoff Progress ($paidPct%)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${MoneyUtils.formatCents(replay.totalPrincipalPaidCents)} of ${MoneyUtils.formatCents(profile.openingBalanceCents)} paid",
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumStyle),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(replay.payoffProgressFraction.coerceIn(0f, 1f))
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.income)
                        )
                    }
                }

                // Key Metrics Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LoanStatTile(
                        label = "Projected Payoff",
                        value = schedule.payoffDate?.let { iso ->
                            LocalDateUtils.parseIsoDate(iso)?.let { "${loanMonthLabel(it.monthNumber).take(3)} ${it.year}" } ?: iso
                        } ?: if (replay.currentBalanceCents == 0L) "Paid Off" else "Payment < Interest",
                        subtitle = if (schedule.monthsRemaining > 0) {
                            val yrs = schedule.monthsRemaining / 12
                            val mos = schedule.monthsRemaining % 12
                            if (yrs > 0) "${yrs}y ${mos}m left" else "${mos}m left"
                        } else null,
                        modifier = Modifier.weight(1f)
                    )
                    LoanStatTile(
                        label = "YTD Paid",
                        value = MoneyUtils.formatCents(replay.ytdPrincipalPaidCents),
                        subtitle = "Principal • ${MoneyUtils.formatCents(replay.ytdInterestPaidCents)} int",
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LoanStatTile(
                        label = "Total Interest Paid",
                        value = MoneyUtils.formatCents(replay.totalInterestPaidCents),
                        subtitle = "Remaining est. ${MoneyUtils.formatCents(schedule.totalRemainingInterestCents)}",
                        modifier = Modifier.weight(1f)
                    )
                    LoanStatTile(
                        label = "Scheduled Payment",
                        value = MoneyUtils.formatCents(profile.scheduledPaymentCents),
                        subtitle = if (relatedHousingMonthlyCents > 0L) {
                            "All-In ${MoneyUtils.formatCents(profile.scheduledPaymentCents + relatedHousingMonthlyCents)}/mo"
                        } else if (profile.escrowPortionCents > 0L) {
                            "Includes ${MoneyUtils.formatCents(profile.escrowPortionCents)} escrow"
                        } else "Principal & Interest",
                        modifier = Modifier.weight(1f)
                    )
                }

                if (replay.pendingMatchedTransactions.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "${replay.pendingMatchedTransactions.size} pending payment(s) matched — will apply automatically once posted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                HorizontalDivider(color = colors.cardBorder)

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OrbitActionChip(
                        label = "Schedule & What-If",
                        leadingIcon = Icons.Default.DateRange,
                        onClick = onOpenSchedule
                    )
                    OrbitActionChip(
                        label = "Link Transaction",
                        leadingIcon = Icons.Default.Share,
                        onClick = onLinkTransaction
                    )
                    OrbitActionChip(
                        label = "Extra Principal",
                        leadingIcon = Icons.Default.Add,
                        onClick = onLogExtraPrincipal
                    )
                    OrbitActionChip(
                        label = "Edit Terms",
                        leadingIcon = Icons.Default.Edit,
                        onClick = onEditLoanTerms
                    )
                }
            }
        }

        LoanPaymentLedgerSection(
            entries = replay.entries,
            transactionsById = remember(allTransactions) { allTransactions.associateBy { it.id } },
            onSelectEntry = onSelectPaymentEntry,
            onLinkTransaction = onLinkTransaction,
            onLogManualPayment = onLogExtraPrincipal
        )
    }
}

@Composable
private fun LoanStatTile(
    label: String,
    value: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.merge(TabularNumStyle),
                fontWeight = FontWeight.Bold
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
        }
    }
}
