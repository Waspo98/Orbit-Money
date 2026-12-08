package app.overbay.orbit.ui.cardperks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.SubProgressSummary
import app.overbay.orbit.domain.SubTrackerStatus
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.accounts.cards.CardFormat
import app.overbay.orbit.ui.accounts.cards.CardVisualPlate
import app.overbay.orbit.ui.components.OrbitExpressiveProgressBar
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.ui.components.RollingTickerText
import app.overbay.orbit.ui.components.orbitTactilePress
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Active SUB filter shared by the top Spotlight Card and Card Wallet badges.
 * Includes in-progress and spend-met bonuses awaiting payout; excludes received & expired.
 */
internal fun isActiveSubForTracker(status: SubTrackerStatus): Boolean =
    status == SubTrackerStatus.ON_TRACK ||
        status == SubTrackerStatus.AT_RISK ||
        status == SubTrackerStatus.SPEND_MET

internal data class SubProgressPalette(
    val barColor: Color,
    val containerColor: Color,
    val onContainerColor: Color
)

/**
 * Progress-based color ramp for active sign-up bonuses:
 * - 0–39%: warm warning amber
 * - 40–79%: primary theme accent
 * - 80–99% / Spend Met: positive income green
 */
@Composable
internal fun rememberSubProgressPalette(
    progressRatio: Float,
    status: SubTrackerStatus
): SubProgressPalette {
    val orbit = OrbitTheme.colors
    val scheme = MaterialTheme.colorScheme
    return when {
        status == SubTrackerStatus.SPEND_MET || progressRatio >= 0.80f -> SubProgressPalette(
            barColor = orbit.income,
            containerColor = orbit.incomeContainer,
            onContainerColor = orbit.onIncomeContainer
        )
        progressRatio >= 0.40f -> SubProgressPalette(
            barColor = scheme.primary,
            containerColor = scheme.primaryContainer,
            onContainerColor = scheme.onPrimaryContainer
        )
        else -> SubProgressPalette(
            barColor = orbit.warning,
            containerColor = orbit.warningContainer,
            onContainerColor = orbit.onWarningContainer
        )
    }
}

/**
 * Prominent progress-colored badge shown on Card Wallet tiles for actively tracked SUBs.
 */
@Composable
internal fun ActiveSubWalletBadge(
    progressRatio: Float,
    status: SubTrackerStatus,
    modifier: Modifier = Modifier
) {
    val palette = rememberSubProgressPalette(progressRatio, status)
    val isSpendMet = status == SubTrackerStatus.SPEND_MET
    val pct = (progressRatio * 100f).roundToInt().coerceIn(0, 100)
    val label = if (isSpendMet) "SUB Spend Met" else "SUB $pct%"
    val icon = if (isSpendMet) Icons.Filled.CheckCircle else Icons.Filled.Star

    Surface(
        shape = CircleShape,
        color = palette.containerColor,
        border = BorderStroke(1.dp, palette.barColor.copy(alpha = 0.5f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.onContainerColor,
                modifier = Modifier.size(12.5.dp)
            )
            Text(
                text = label,
                style = TabularNumStyle.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.onContainerColor,
                maxLines = 1
            )
        }
    }
}

/**
 * Dedicated top-of-feed spotlight card for active credit card sign-up bonuses.
 * Auto-hides when [activeSubs] is empty and renders M3E wavy-spring progress bars
 * paired with rolling percentage tickers.
 */
@Composable
internal fun ActiveSubSpotlightCard(
    activeSubs: List<SubProgressSummary>,
    accountsById: Map<Long, Account>,
    onInspectAccount: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (activeSubs.isEmpty()) return

    OrbitSectionCard(
        title = "Active Sign-Up Bonuses",
        subtitle = "${activeSubs.size} bonus${if (activeSubs.size == 1) "" else "es"} in progress",
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            activeSubs.forEach { sub ->
                ActiveSubSpotlightRow(
                    sub = sub,
                    account = accountsById[sub.accountId],
                    onClick = { onInspectAccount(sub.accountId) }
                )
            }
        }
    }
}

@Composable
private fun ActiveSubSpotlightRow(
    sub: SubProgressSummary,
    account: Account?,
    onClick: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val isSpendMet = sub.status == SubTrackerStatus.SPEND_MET
    val palette = rememberSubProgressPalette(sub.progressRatio, sub.status)
    val pct = (sub.progressRatio * 100f).roundToInt().coerceIn(0, 100)

    // Roll odometer from 0% -> target shortly after entry to synchronize with progress bar sweep
    var tickerRevealed by remember(sub.accountId) { mutableStateOf(false) }
    LaunchedEffect(sub.accountId) {
        delay(90L)
        tickerRevealed = true
    }

    val profile = account?.creditCardProfile
    val institution = account?.institution?.takeIf { it.isNotBlank() }
        ?: profile?.issuerName?.takeIf { it.isNotBlank() }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, palette.barColor.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .orbitTactilePress()
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                haptics.tick()
                onClick()
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CardVisualPlate(
                    name = sub.cardTitle,
                    issuer = institution,
                    artKey = profile?.imageUrl,
                    artworkUrl = profile?.artworkUrl,
                    last4 = account?.accountNumberLast4,
                    modifier = Modifier
                        .width(56.dp)
                        .aspectRatio(1.586f)
                )
                Spacer(modifier = Modifier.width(11.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = sub.cardTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = sub.rewardText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.barColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                if (isSpendMet) {
                    Surface(
                        shape = CircleShape,
                        color = palette.containerColor,
                        border = BorderStroke(1.dp, palette.barColor.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = palette.onContainerColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Spend Met",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.onContainerColor,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    RollingTickerText(
                        text = "${if (tickerRevealed) pct else 0}%",
                        style = TabularNumStyle.copy(
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = palette.barColor,
                        rollDirectionHint = 1
                    )
                }
            }

            OrbitExpressiveProgressBar(
                percent = sub.progressRatio,
                fillColor = palette.barColor,
                isComplete = isSpendMet,
                height = 14.dp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val spentStr = MoneyUtils.formatCents(
                    sub.currentSpendCents,
                    showCents = sub.currentSpendCents % 100L != 0L
                )
                val targetStr = MoneyUtils.formatCents(
                    sub.targetSpendCents,
                    showCents = sub.targetSpendCents % 100L != 0L
                )
                Text(
                    text = "$spentStr of $targetStr",
                    style = TabularNumStyle.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val rightText = if (isSpendMet) {
                    "Awaiting bonus payout"
                } else {
                    val pace = sub.dailyPaceNeededCents?.let {
                        "${MoneyUtils.formatCents(it, showCents = false)}/d \u00B7 "
                    }.orEmpty()
                    val deadline = when {
                        sub.daysRemaining != null && sub.daysRemaining >= 0 -> "${pace}${sub.daysRemaining}d left"
                        !sub.deadlineDate.isNullOrBlank() -> "Due ${CardFormat.formatCardDate(sub.deadlineDate)}"
                        else -> "${MoneyUtils.formatCents(sub.remainingSpendCents, showCents = false)} left"
                    }
                    if (sub.deadlineIsEstimated) "$deadline (Est.)" else deadline
                }

                Text(
                    text = rightText,
                    style = TabularNumStyle.copy(
                        fontSize = 12.sp,
                        fontWeight = if (sub.status == SubTrackerStatus.AT_RISK || isSpendMet) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = when {
                        isSpendMet -> palette.barColor
                        sub.status == SubTrackerStatus.AT_RISK -> OrbitTheme.colors.danger
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}
