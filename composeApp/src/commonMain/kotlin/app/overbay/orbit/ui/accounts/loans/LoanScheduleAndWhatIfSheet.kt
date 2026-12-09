package app.overbay.orbit.ui.accounts.loans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LoanEngine
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.CurrencyTextField
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.ui.components.OrbitSegmentedTabRow
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.abs

private enum class ScheduleGranularity(val label: String) {
    BY_YEAR("By Year"),
    BY_MONTH("By Month")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanScheduleAndWhatIfSheet(
    account: Account,
    profile: LoanProfile,
    extraMonthlyCents: Cents,
    oneTimeLumpSumCents: Cents,
    scheduleByYear: Boolean,
    onExtraMonthlyChange: (Cents) -> Unit,
    onLumpSumChange: (Cents) -> Unit,
    onToggleScheduleByYear: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = OrbitTheme.colors
    val haptics = LocalOrbitHaptics.current
    val todayIso = remember { LocalDateUtils.todayIsoDate() }

    val replay = remember(profile, todayIso) {
        LoanEngine.replayLedger(profile, profile.entries, todayIso)
    }
    val whatIf = remember(profile, replay.currentBalanceCents, replay.entries, todayIso, extraMonthlyCents, oneTimeLumpSumCents) {
        LoanEngine.computeWhatIf(
            profile = profile,
            currentBalanceCents = replay.currentBalanceCents,
            appliedEntries = replay.entries,
            asOfDate = todayIso,
            extraMonthlyCents = extraMonthlyCents,
            oneTimeLumpSumCents = oneTimeLumpSumCents
        )
    }
    var expandedYear by remember { mutableStateOf<Int?>(null) }
    val selectedTab = if (scheduleByYear) ScheduleGranularity.BY_YEAR else ScheduleGranularity.BY_MONTH

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        title = "${account.name} — Schedule & What-If",
        confirmText = "Done",
        onConfirm = onDismiss,
        dismissText = null,
        bodySpacing = 14.dp
    ) {
        // 1. What-If Extra Payment Accelerator
        OrbitSectionCard(
            title = "What-If Payoff Accelerator",
            subtitle = "Test extra principal payments using your loan's exact ${profile.interestMode.displayName} rules"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        CurrencyTextField(
                            cents = extraMonthlyCents,
                            onCentsChange = { onExtraMonthlyChange(abs(it)) },
                            label = "Extra Monthly",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        CurrencyTextField(
                            cents = oneTimeLumpSumCents,
                            onCentsChange = { onLumpSumChange(abs(it)) },
                            label = "One-Time Lump Sum",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0L to "Reset", 10_000L to "+\$100/mo", 25_000L to "+\$250/mo", 50_000L to "+\$500/mo", 100_000L to "+\$1k/mo")
                        .forEach { (presetCents, label) ->
                            FilterChip(
                                selected = extraMonthlyCents == presetCents && (presetCents > 0L || oneTimeLumpSumCents == 0L),
                                onClick = {
                                    haptics.tick()
                                    if (presetCents == 0L) {
                                        onExtraMonthlyChange(0L)
                                        onLumpSumChange(0L)
                                    } else {
                                        onExtraMonthlyChange(presetCents)
                                    }
                                },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                }

                // Savings summary strip
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Payoff Date", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = whatIf.acceleratedPayoffDate?.let { iso ->
                                    LocalDateUtils.parseIsoDate(iso)?.let { "${loanMonthLabel(it.monthNumber).take(3)} ${it.year}" } ?: iso
                                } ?: "N/A",
                                style = MaterialTheme.typography.titleSmall.merge(TabularNumStyle),
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Time Saved", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val savedYrs = whatIf.monthsSaved / 12
                            val savedMos = whatIf.monthsSaved % 12
                            Text(
                                text = when {
                                    whatIf.monthsSaved == 0 -> "—"
                                    savedYrs > 0 -> "${savedYrs}y ${savedMos}m"
                                    else -> "${savedMos}m"
                                },
                                style = MaterialTheme.typography.titleSmall.merge(TabularNumStyle),
                                fontWeight = FontWeight.Bold,
                                color = if (whatIf.monthsSaved > 0) colors.income else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Interest Saved", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = if (whatIf.interestSavedCents > 0L) MoneyUtils.formatCents(whatIf.interestSavedCents) else "—",
                                style = MaterialTheme.typography.titleSmall.merge(TabularNumStyle),
                                fontWeight = FontWeight.Bold,
                                color = if (whatIf.interestSavedCents > 0L) colors.income else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // 2. Amortization Projection Table
        OrbitSegmentedTabRow(
            items = ScheduleGranularity.entries,
            selected = selectedTab,
            onSelect = { onToggleScheduleByYear(it == ScheduleGranularity.BY_YEAR) },
            label = { it.label }
        )

        val schedule = whatIf.schedule
        if (schedule.negativeAmortization) {
            Text(
                text = "Scheduled payment is less than or equal to monthly interest. Increase payment or add extra monthly principal above to project payoff.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.expense
            )
        } else if (schedule.months.isEmpty()) {
            Text(
                text = "Loan is projected to be paid off!",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.income,
                fontWeight = FontWeight.SemiBold
            )
        } else if (scheduleByYear) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                schedule.years.forEach { yr ->
                    val isExpanded = expandedYear == yr.year
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptics.tick()
                                expandedYear = if (isExpanded) null else yr.year
                            }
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
                                Column {
                                    Text(
                                        text = "${yr.year} (${yr.paymentCount} pmts)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (profile.interestMode == LoanInterestMode.ANNUAL_RESET) {
                                        val locksInYear = remember(schedule.months, yr.year) {
                                            schedule.months
                                                .filter { it.paymentDate.startsWith("${yr.year}-") }
                                                .mapNotNull { it.lockedMonthlyInterestCents }
                                                .distinct()
                                        }
                                        val lockLabel = when {
                                            locksInYear.size > 1 -> "Locked ${MoneyUtils.formatCents(locksInYear.first())} → ${MoneyUtils.formatCents(locksInYear.last())}/mo interest"
                                            locksInYear.size == 1 -> "Locked ${MoneyUtils.formatCents(locksInYear.first())}/mo interest"
                                            else -> null
                                        }
                                        if (lockLabel != null) {
                                            Text(
                                                text = lockLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "End ${MoneyUtils.formatCents(yr.endingBalanceCents)}",
                                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Prin ${MoneyUtils.formatCents(yr.principalCents)} • Int ${MoneyUtils.formatCents(yr.interestCents)}",
                                        style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            OrbitAccordionVisibility(visible = isExpanded) {
                                val yearMonths = remember(schedule.months, yr.year) {
                                    schedule.months.filter { it.paymentDate.startsWith("${yr.year}-") }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    HorizontalDivider(color = colors.cardBorder)
                                    yearMonths.forEach { m ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = m.paymentDate,
                                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "P ${MoneyUtils.formatCents(m.principalCents)} · I ${MoneyUtils.formatCents(m.interestCents)}",
                                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle)
                                            )
                                            Text(
                                                text = MoneyUtils.formatCents(m.endingBalanceCents),
                                                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val previewMonths = remember(schedule.months) { schedule.months.take(120) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                previewMonths.forEach { m ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "#${m.monthIndex} ${m.paymentDate}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "P ${MoneyUtils.formatCents(m.principalCents)} · I ${MoneyUtils.formatCents(m.interestCents)}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle)
                        )
                        Text(
                            text = MoneyUtils.formatCents(m.endingBalanceCents),
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    HorizontalDivider(color = colors.cardBorder.copy(alpha = 0.5f))
                }
                if (schedule.months.size > previewMonths.size) {
                    Text(
                        text = "Showing first ${previewMonths.size} of ${schedule.months.size} months. Switch to By Year for the full multi-decade view.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
