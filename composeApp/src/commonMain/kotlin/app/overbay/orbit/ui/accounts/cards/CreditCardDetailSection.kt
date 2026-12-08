package app.overbay.orbit.ui.accounts.cards

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.CardBenefit
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.*
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitBadge
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreditCardDetailSection(
    account: Account,
    profile: CreditCardProfile,
    transactions: List<Transaction> = emptyList(),
    subProgress: SubProgressSummary? = null,
    householdMembers: List<HouseholdMember> = emptyList(),
    rewardsToolsEnabled: Boolean = true,
    showBillingDetails: Boolean = true,
    onToggleBenefit: (benefitId: String) -> Unit,
    onOpenPerkUsage: (benefitId: String) -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDateUtils.todayLocalDate(),
    isPerksExpanded: Boolean? = null,
    onTogglePerksExpanded: ((defaultExpanded: Boolean) -> Unit)? = null,
    onEditHistory: (() -> Unit)? = null,
    onEditBilling: (() -> Unit)? = null
) {
    val openedDate = remember(profile.strategy.openedDate) {
        profile.strategy.openedDate?.let { LocalDateUtils.parseIsoDate(it) }
    }
    val upgradedProfile = remember(profile, today) {
        CreditCardBenefitEngine.upgradeProfile(profile, today)
    }
    val cycleStatus = remember(account, transactions, today) {
        CreditCardCycleEngine.status(account, transactions, today)
    }
    val ledger = remember(upgradedProfile, today) {
        CreditCardBenefitEngine.ledger(upgradedProfile, today)
    }
    val subEligibility = remember(profile, today) {
        CreditCardStrategyEngine.computeSubEligibility(profile, today)
    }
    val holderName = remember(profile, householdMembers, cycleStatus) {
        CardFormat.resolveCardholderName(profile, householdMembers)
            ?: cycleStatus?.holderLabel?.takeIf { it.isNotBlank() && it != "Unassigned" }
    }
    val auNames = remember(profile, householdMembers) {
        CardFormat.resolveAuthorizedUsers(profile, householdMembers)
    }
    val network = profile.network?.takeIf { it.isNotBlank() }
    val annualFee = profile.annualFeeCents?.takeIf { it > 0L }

    // Human-clear liability display consistent with WalletCardTile & CreditCardCycleEngine
    val balanceLabel = if (account.currentBalanceCents > 0L) "Credit Balance" else "Balance Owed"
    val balanceText = when {
        account.currentBalanceCents > 0L -> "+${MoneyUtils.formatCents(account.currentBalanceCents)}"
        account.currentBalanceCents < 0L -> MoneyUtils.formatCents(abs(account.currentBalanceCents))
        else -> MoneyUtils.formatCents(0L)
    }
    val balanceColor = when {
        account.currentBalanceCents > 0L -> OrbitTheme.colors.income
        account.currentBalanceCents < 0L -> OrbitTheme.colors.expense
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Fixed-width Card Plate + Clear Balance Owed & Identity Badges
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CardVisualPlate(
                name = profile.cardName ?: account.name,
                issuer = profile.issuerName ?: account.institution,
                artKey = profile.imageUrl,
                artworkUrl = profile.artworkUrl,
                last4 = account.accountNumberLast4,
                modifier = Modifier
                    .width(132.dp)
                    .aspectRatio(1.586f)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = balanceLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = balanceText,
                    style = TabularNumStyle.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                    color = balanceColor
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OrbitBadge(
                        text = annualFee?.let { "${CardFormat.formatAdaptiveCents(it)}/yr" } ?: "\$0/yr",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (network != null) {
                        OrbitBadge(
                            text = network,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (holderName != null) {
                        OrbitBadge(
                            text = holderName,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    auNames.forEach { au ->
                        OrbitBadge(
                            text = "AU \u00B7 $au",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }

        // 2. Quick Status Pills (only rendered when actionable cycle/util/promo pills exist)
        val hasStatusPills = cycleStatus?.daysUntilDue != null ||
            profile.creditLimitCents != null ||
            profile.promoAprBps != null
        if (hasStatusPills) {
            CardDetailStatsRow(account, profile, cycleStatus)
        }

        // 3. Unified Basic Account Overview, History & Welcome Bonus
        if (showBillingDetails) {
            CardDetailOverviewCard(
                account = account,
                profile = profile,
                cycle = cycleStatus,
                subProgress = subProgress,
                subEligibility = subEligibility,
                rewardsToolsEnabled = rewardsToolsEnabled,
                today = today,
                onEditHistory = onEditHistory,
                onEditBilling = onEditBilling
            )
        }

        // 4. Annual Fee & Value Ledger (clean 2-row layout, no column collisions)
        if (profile.annualFeeCents != null || upgradedProfile.benefits.isNotEmpty()) {
            CardDetailLedgerSection(ledger, cycleStatus?.nextAnnualFeeDate, cycleStatus?.daysUntilAnnualFee)
        }

        // 5. Collapsible Statement Credits & Perks (1 tap away without pushing basic data off-screen)
        if (upgradedProfile.benefits.isNotEmpty()) {
            val defaultExpanded = upgradedProfile.benefits.size <= 2
            val effectiveExpanded = isPerksExpanded ?: defaultExpanded
            val feePostDate = remember(profile.annualFeePostDate) {
                profile.annualFeePostDate?.let { LocalDateUtils.parseIsoDate(it) }
            }
            CardDetailPerksList(
                benefits = upgradedProfile.benefits,
                ledger = ledger,
                openedDate = openedDate,
                annualFeePostDate = feePostDate,
                today = today,
                isExpanded = effectiveExpanded,
                onToggleExpand = onTogglePerksExpanded?.let { toggle -> { toggle(defaultExpanded) } },
                onToggle = onToggleBenefit,
                onOpenUsage = onOpenPerkUsage
            )
        }

        // 6. Reward Multipliers
        if (profile.rewardCategories.isNotEmpty()) {
            CardDetailMultipliersSection(profile)
        }

        // 7. Notes
        profile.notes?.takeIf { it.isNotBlank() }?.let { notes ->
            Text(
                text = notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardDetailStatsRow(
    account: Account,
    profile: CreditCardProfile,
    cycle: CardCycleStatus?
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cycle?.daysUntilDue?.let { days ->
            val tone = when {
                days <= 3 -> CardStatusTone.CRITICAL
                days in 4..7 -> CardStatusTone.WARNING
                else -> CardStatusTone.NEUTRAL
            }
            CardStatusPill("Due ${CardFormat.formatDaysUntil(days)}", tone)
        }
        profile.creditLimitCents?.let { limit ->
            val ratio = profile.creditUtilizationRatio(account.currentBalanceCents)
            val pct = if (ratio != null) (ratio * 100.0).roundToInt() else 0
            val tone = if (pct > 30) CardStatusTone.CRITICAL else if (pct > 10) CardStatusTone.WARNING else CardStatusTone.POSITIVE
            CardStatusPill("$pct% Util of ${MoneyUtils.formatCents(limit)}", tone)
        }
        if (profile.promoAprBps != null && (cycle?.daysUntilPromoEnd == null || cycle.daysUntilPromoEnd >= 0)) {
            CardStatusPill("Promo APR ${CardFormat.formatBps(profile.promoAprBps)}", CardStatusTone.POSITIVE)
        } else if (profile.aprBps != null) {
            CardStatusPill("APR ${CardFormat.formatBps(profile.aprBps)}", CardStatusTone.NEUTRAL)
        }
    }
}

@Composable
private fun CardDetailPerksList(
    benefits: List<CardBenefit>,
    ledger: CardValueLedger,
    openedDate: LocalDate?,
    annualFeePostDate: LocalDate?,
    today: LocalDate,
    isExpanded: Boolean,
    onToggleExpand: (() -> Unit)?,
    onToggle: (String) -> Unit,
    onOpenUsage: (String) -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val capturedStr = CardFormat.formatAdaptiveCents(ledger.creditsCapturedCents)
    val availStr = CardFormat.formatAdaptiveCents(ledger.creditsAvailableCents)
    val subtitle = if (ledger.creditsAvailableCents > 0L) {
        "$capturedStr of $availStr captured \u00B7 ${benefits.size} credit${if (benefits.size == 1) "" else "s"}"
    } else {
        "${benefits.size} perk${if (benefits.size == 1) "" else "s"} tracked"
    }

    OrbitSectionCard(
        title = "Statement Credits & Perks",
        subtitle = subtitle,
        showHeaderDivider = isExpanded,
        actionText = when {
            onToggleExpand == null -> null
            isExpanded -> "Hide Perks"
            else -> "Show ${benefits.size} Perks"
        },
        onActionClick = onToggleExpand?.let { toggle ->
            {
                haptics.tick()
                toggle()
            }
        }
    ) {
        OrbitAccordionVisibility(visible = isExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                benefits.forEach { b ->
                    val period = remember(b, openedDate, annualFeePostDate, today) {
                        CreditCardBenefitEngine.currentPeriod(b, openedDate, today, annualFeePostDate)
                    }
                    val used = remember(b, period) { CreditCardBenefitEngine.usedCents(b, period) }
                    val value = remember(b) { CreditCardBenefitEngine.periodValueCents(b) }
                    val days = remember(period, today) { CreditCardBenefitEngine.daysUntilReset(period, today) }
                    CardPerkRow(
                        title = b.title,
                        subtitle = b.description ?: period.label,
                        valueCents = value,
                        usedCents = used,
                        daysUntilReset = days,
                        onToggle = { onToggle(b.id) },
                        onEditAmount = { onOpenUsage(b.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CardDetailLedgerSection(ledger: CardValueLedger, nextFeeDate: LocalDate?, daysUntilFee: Int?) {
    val isNetPositive = ledger.feeAfterCreditsCents <= 0L
    val netLabel = if (isNetPositive) "Net Card Value" else "Net Annual Fee"
    val netAmount = if (ledger.feeAfterCreditsCents < 0L) "+${MoneyUtils.formatCents(abs(ledger.feeAfterCreditsCents))}"
        else MoneyUtils.formatCents(ledger.feeAfterCreditsCents)
    val netColor = if (isNetPositive) OrbitTheme.colors.income else MaterialTheme.colorScheme.onSurface

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Annual Fee & Value Ledger", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                if (nextFeeDate != null) {
                    val daysSuffix = daysUntilFee?.let { " (${CardFormat.formatDaysUntil(it)})" } ?: ""
                    Text("Renews ${CardFormat.formatCardDate(nextFeeDate.toString())}$daysSuffix", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Annual Fee", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Text(MoneyUtils.formatCents(ledger.annualFeeCents), style = TabularNumStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Credits Captured", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    Text(
                        text = "${CardFormat.formatAdaptiveCents(ledger.creditsCapturedCents)} of ${CardFormat.formatAdaptiveCents(ledger.creditsAvailableCents)}",
                        style = TabularNumStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        color = OrbitTheme.colors.income
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = OrbitTheme.colors.cardBorder)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(netLabel, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = if (isNetPositive) "Annual fee offset by card-year credits" else "Annual fee minus card-year credits",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Text(netAmount, style = TabularNumStyle.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = netColor)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardDetailMultipliersSection(profile: CreditCardProfile) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Reward Multipliers", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            profile.rewardCategories.forEach { cat ->
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)) {
                        Text(CardFormat.formatEarnRate(cat), style = TabularNumStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(5.dp))
                        Text(cat.label.ifBlank { cat.category }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
