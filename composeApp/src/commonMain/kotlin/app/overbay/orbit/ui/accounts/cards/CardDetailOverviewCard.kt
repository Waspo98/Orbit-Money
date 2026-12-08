package app.overbay.orbit.ui.accounts.cards

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.domain.CardCycleStatus
import app.overbay.orbit.domain.CardSubHistoryStatus
import app.overbay.orbit.domain.CardValueLedger
import app.overbay.orbit.domain.CreditCardHistoryEngine
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.SubEligibilityInfo
import app.overbay.orbit.domain.SubProgressSummary
import app.overbay.orbit.domain.SubTrackerStatus
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitPillProgressBar
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Unified basic account overview, lifecycle history, and welcome bonus summary
 * displayed near the top of the Card Detail modal so core account facts are immediately scannable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardDetailOverviewCard(
    account: Account,
    profile: CreditCardProfile,
    cycle: CardCycleStatus?,
    ledger: CardValueLedger,
    subProgress: SubProgressSummary?,
    subEligibility: SubEligibilityInfo?,
    rewardsToolsEnabled: Boolean,
    today: LocalDate,
    onEditHistory: (() -> Unit)? = null,
    onEditBilling: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val strat = profile.strategy
    val openedIso = strat.openedDate?.trim()?.takeIf { it.isNotBlank() }
    val closedIso = strat.closedDate?.trim()?.takeIf { it.isNotBlank() }
    val ageLabel = CardFormat.formatAccountAge(openedIso, today, closedIso)
    val subStatus = CreditCardHistoryEngine.resolveSubStatus(strat, subProgress = subProgress)
    val subOffer = strat.subRewardText?.trim()?.takeIf { it.isNotBlank() }
    val subReceivedIso = strat.subReceivedDate?.trim()?.takeIf { it.isNotBlank() }

    val feeValue = profile.annualFeeCents?.takeIf { it > 0L }?.let { fee ->
        val renewSuffix = cycle?.nextAnnualFeeDate?.let { dt ->
            val daysSuffix = cycle.daysUntilAnnualFee?.let { " (${CardFormat.formatDaysUntil(it)})" }.orEmpty()
            " \u00B7 Renews ${CardFormat.formatCardDate(dt.toString())}$daysSuffix"
        }.orEmpty()
        "${CardFormat.formatAdaptiveCents(fee)}/yr$renewSuffix"
    } ?: "\$0/yr"

    val limitValue = profile.creditLimitCents?.takeIf { it > 0L }?.let { limit ->
        val ratio = profile.creditUtilizationRatio(account.currentBalanceCents)
        val utilSuffix = ratio?.let { " (${(it * 100.0).roundToInt()}% util)" }.orEmpty()
        "${CardFormat.formatAdaptiveCents(limit)}$utilSuffix"
    }

    val aprValue = when {
        profile.promoAprBps != null && (cycle?.daysUntilPromoEnd == null || cycle.daysUntilPromoEnd >= 0) -> {
            val endText = profile.promoEndDate?.let { " until ${CardFormat.formatCardDate(it)}" }.orEmpty()
            "${CardFormat.formatBps(profile.promoAprBps)} promo$endText"
        }
        profile.aprBps != null -> CardFormat.formatBps(profile.aprBps)
        else -> null
    }

    val billingValue = buildList {
        val closeText = cycle?.nextCloseDate?.let { "Closes ${CardFormat.formatCardDate(it.toString())}" }
            ?: profile.statementClosingDay?.let { "Closes Day $it" }
        val dueText = cycle?.dueDate?.let { "Due ${CardFormat.formatCardDate(it.toString())}" }
            ?: profile.paymentDueDay?.let { "Due Day $it" }
        if (closeText != null) add(closeText)
        if (dueText != null) add(dueText)
    }.joinToString(" \u00B7 ").takeIf { it.isNotBlank() }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Account Overview",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (onEditHistory != null) {
                    Text(
                        text = "Edit History",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                haptics.tick()
                                onEditHistory()
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                OverviewKeyValueRow(
                    label = "Opened",
                    value = if (openedIso != null) {
                        val ageSuffix = ageLabel?.let { " ($it)" }.orEmpty()
                        "${CardFormat.formatMilestoneDate(openedIso)}$ageSuffix"
                    } else null,
                    missingLabel = "Not Set",
                    actionLabel = if (openedIso == null && onEditHistory != null) "Add" else null,
                    onAction = onEditHistory
                )

                if (closedIso != null || account.isArchived) {
                    OverviewKeyValueRow(
                        label = "Closed",
                        value = closedIso?.let { CardFormat.formatMilestoneDate(it) } ?: "Archived"
                    )
                }

                strat.productChangedFrom?.takeIf { it.isNotBlank() }?.let { pcFrom ->
                    OverviewKeyValueRow(label = "Product Change", value = "From $pcFrom")
                }

                OverviewKeyValueRow(label = "Annual Fee", value = feeValue)

                if (ledger.annualFeeCents > 0L || ledger.creditsAvailableCents > 0L) {
                    val isNetPositive = ledger.feeAfterCreditsCents <= 0L
                    val netLabel = if (isNetPositive) "Net Card Value" else "Net Annual Fee"
                    val netAmount = when {
                        ledger.feeAfterCreditsCents < 0L -> "+${MoneyUtils.formatCents(abs(ledger.feeAfterCreditsCents))}"
                        ledger.feeAfterCreditsCents == 0L -> "\$0 (Offset)"
                        else -> MoneyUtils.formatCents(ledger.feeAfterCreditsCents)
                    }
                    OverviewKeyValueRow(
                        label = netLabel,
                        value = netAmount,
                        valueColor = if (isNetPositive) OrbitTheme.colors.income else null
                    )
                }

                OverviewKeyValueRow(
                    label = "Credit Limit",
                    value = limitValue,
                    missingLabel = "Not Set",
                    actionLabel = if (limitValue == null && onEditBilling != null) "Set" else null,
                    onAction = onEditBilling
                )

                if (aprValue != null) {
                    OverviewKeyValueRow(label = "Purchase APR", value = aprValue)
                }

                OverviewKeyValueRow(
                    label = "Billing Cycle",
                    value = billingValue,
                    missingLabel = "Not Set",
                    actionLabel = if (billingValue == null && onEditBilling != null) "Set" else null,
                    onAction = onEditBilling
                )

                cycle?.estimatedStatementBalanceCents?.let { est ->
                    OverviewKeyValueRow(label = "Est. Statement", value = MoneyUtils.formatCents(est))
                }
            }

            HorizontalDivider(thickness = 1.dp, color = OrbitTheme.colors.cardBorder)

            // Welcome Bonus (SUB) & Eligibility block
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Welcome Bonus (SUB)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    when (subStatus) {
                        CardSubHistoryStatus.EARNED -> CardStatusPill("SUB Earned", CardStatusTone.POSITIVE)
                        CardSubHistoryStatus.SPEND_MET -> CardStatusPill("Spend Met", CardStatusTone.POSITIVE)
                        CardSubHistoryStatus.EXPIRED -> CardStatusPill("Expired", CardStatusTone.NEUTRAL)
                        CardSubHistoryStatus.IN_PROGRESS -> {
                            val pct = subProgress?.let { (it.progressRatio * 100f).roundToInt() }
                            val tone = if (subProgress?.status == SubTrackerStatus.AT_RISK) CardStatusTone.CRITICAL else CardStatusTone.WARNING
                            CardStatusPill(pct?.let { "$it% Active" } ?: "In Progress", tone)
                        }
                        CardSubHistoryStatus.NONE -> {
                            if (onEditHistory != null) {
                                Text(
                                    text = "Log SUB",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            haptics.tick()
                                            onEditHistory()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                when (subStatus) {
                    CardSubHistoryStatus.EARNED -> {
                        if (subOffer != null) {
                            Text(
                                text = subOffer,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        val receivedLine = subReceivedIso?.let { "Received ${CardFormat.formatMilestoneDate(it)}" }
                            ?: "Received date not set"
                        Text(
                            text = receivedLine,
                            style = TabularNumStyle.copy(fontSize = 12.5.sp),
                            color = if (subReceivedIso != null) OrbitTheme.colors.income else MaterialTheme.colorScheme.outline
                        )
                    }

                    CardSubHistoryStatus.IN_PROGRESS,
                    CardSubHistoryStatus.SPEND_MET,
                    CardSubHistoryStatus.EXPIRED -> {
                        if (subOffer != null) {
                            Text(
                                text = subOffer,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (subProgress != null) {
                            OrbitPillProgressBar(percent = subProgress.progressRatio, height = 6.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Est. ${MoneyUtils.formatCents(subProgress.currentSpendCents)} of ${MoneyUtils.formatCents(subProgress.targetSpendCents)}",
                                    style = TabularNumStyle.copy(fontSize = 12.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val deadlineText = subProgress.daysRemaining?.let {
                                    if (it >= 0) "${it}d left" else "Ended"
                                } ?: "${MoneyUtils.formatCents(subProgress.remainingSpendCents)} left"
                                Text(
                                    text = if (subProgress.deadlineIsEstimated) "$deadlineText (Est.)" else deadlineText,
                                    style = TabularNumStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = if (subProgress.status == SubTrackerStatus.AT_RISK) OrbitTheme.colors.danger else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            val disclaimer = if (subProgress.windowStartIsEstimated) {
                                "Best guess from earliest synced activity (excludes transfers, payments, fees & credits; subtracts refunds). Confirm with your issuer."
                            } else {
                                "Best guess from synced purchases (excludes transfers, payments, fees & credits; subtracts refunds). Confirm with your issuer."
                            }
                            Text(
                                text = disclaimer,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.outline
                            )
                        } else {
                            val targetHint = strat.subTargetSpendCents?.let {
                                "Min spend ${MoneyUtils.formatCents(it)} \u00B7 Add Opened Date to track spend progress"
                            } ?: "Add Opened Date & Min Spend in History to track spend progress"
                            Text(
                                text = targetHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }

                    CardSubHistoryStatus.NONE -> {
                        Text(
                            text = "No welcome bonus logged for this card.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                val show524Pill = rewardsToolsEnabled && (!strat.countsToward524 || openedIso != null)
                if (show524Pill || subEligibility != null) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (show524Pill) {
                            if (!strat.countsToward524) {
                                val exemptLabel = if (strat.isBusinessCard) "5/24 Exempt (Biz)" else "5/24 Exempt"
                                CardStatusPill(exemptLabel, CardStatusTone.POSITIVE)
                            } else if (openedIso != null) {
                                val dropOff = LocalDateUtils.parseIsoDate(openedIso)?.let { LocalDateUtils.addMonthsClamped(it, 24) }
                                val active524 = dropOff != null && dropOff > today
                                val text = if (active524) "5/24 until ${CardFormat.formatMilestoneDate(LocalDateUtils.formatIsoDate(dropOff!!))}" else "5/24 Clear"
                                CardStatusPill(text, if (active524) CardStatusTone.WARNING else CardStatusTone.POSITIVE)
                            }
                        }
                        subEligibility?.let { elig ->
                            CardStatusPill(
                                text = elig.statusLabel,
                                tone = if (elig.isEligibleNow) CardStatusTone.POSITIVE else CardStatusTone.NEUTRAL
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewKeyValueRow(
    label: String,
    value: String?,
    missingLabel: String = "Not Set",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    valueColor: Color? = null
) {
    val haptics = LocalOrbitHaptics.current
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value ?: missingLabel,
                style = TabularNumStyle.copy(fontSize = 13.sp, fontWeight = if (value != null) FontWeight.SemiBold else FontWeight.Normal),
                color = valueColor ?: if (value != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { haptics.tick(); onAction() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
