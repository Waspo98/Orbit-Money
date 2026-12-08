package app.overbay.orbit.ui.cardperks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Close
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
 * Dedicated top-of-feed spotlight card for active credit card sign-up bonuses.
 * Auto-hides when [activeSubs] is empty, renders M3E wavy-spring progress bars
 * paired with rolling percentage tickers, and plays a celebratory confetti shimmer
 * with a one-tap Clear button once a bonus is met/earned.
 */
@Composable
internal fun ActiveSubSpotlightCard(
    activeSubs: List<SubProgressSummary>,
    accountsById: Map<Long, Account>,
    onInspectAccount: (Long) -> Unit,
    onDismissSubCelebration: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (activeSubs.isEmpty()) return

    val celebratingCount = activeSubs.count { isCelebratingSub(it.status) }
    val workingCount = activeSubs.size - celebratingCount
    val subtitle = when {
        celebratingCount > 0 && workingCount > 0 ->
            "$workingCount in progress \u00B7 $celebratingCount bonus${if (celebratingCount == 1) "" else "es"} hit"
        celebratingCount > 0 ->
            "$celebratingCount bonus${if (celebratingCount == 1) "" else "es"} unlocked!"
        else ->
            "$workingCount bonus${if (workingCount == 1) "" else "es"} in progress"
    }

    OrbitSectionCard(
        title = "Active Sign-Up Bonuses",
        subtitle = subtitle,
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            activeSubs.forEach { sub ->
                ActiveSubSpotlightRow(
                    sub = sub,
                    account = accountsById[sub.accountId],
                    onClick = { onInspectAccount(sub.accountId) },
                    onDismiss = { onDismissSubCelebration(sub.accountId) }
                )
            }
        }
    }
}

@Composable
private fun ActiveSubSpotlightRow(
    sub: SubProgressSummary,
    account: Account?,
    onClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val isCelebrating = isCelebratingSub(sub.status)
    val isReceived = sub.status == SubTrackerStatus.RECEIVED
    val palette = rememberSubProgressPalette(sub.progressRatio, sub.status)
    val pct = (sub.progressRatio * 100f).roundToInt().coerceIn(0, 100)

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
        color = if (isCelebrating) {
            palette.containerColor.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (isCelebrating) 1.5.dp else 1.dp,
            color = palette.barColor.copy(alpha = if (isCelebrating) 0.6f else 0.28f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .orbitTactilePress()
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                haptics.tick()
                onClick()
            }
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (isCelebrating) {
                SubCelebrationBackdrop(
                    accentColor = palette.barColor,
                    modifier = Modifier.matchParentSize()
                )
            }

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
                    if (isCelebrating) {
                        Surface(
                            shape = CircleShape,
                            color = palette.containerColor,
                            border = BorderStroke(1.dp, palette.barColor.copy(alpha = 0.5f))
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
                                    text = if (isReceived) "Bonus Earned!" else "Spend Met!",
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
                    percent = if (isCelebrating) 1f else sub.progressRatio,
                    fillColor = palette.barColor,
                    isComplete = isCelebrating,
                    height = 14.dp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCelebrating) {
                        val celebrationNote = if (isReceived) {
                            "Welcome bonus unlocked \uD83C\uDF89"
                        } else {
                            "Spend target met \u00B7 Awaiting payout"
                        }
                        Text(
                            text = celebrationNote,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = palette.barColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    haptics.tick()
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear Bonus Banner",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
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

                        val pace = sub.dailyPaceNeededCents?.let {
                            "${MoneyUtils.formatCents(it, showCents = false)}/d \u00B7 "
                        }.orEmpty()
                        val deadline = when {
                            sub.daysRemaining != null && sub.daysRemaining >= 0 -> "${pace}${sub.daysRemaining}d left"
                            !sub.deadlineDate.isNullOrBlank() -> "Due ${CardFormat.formatCardDate(sub.deadlineDate)}"
                            else -> "${MoneyUtils.formatCents(sub.remainingSpendCents, showCents = false)} left"
                        }
                        val rightText = if (sub.deadlineIsEstimated) "$deadline (Est.)" else deadline

                        Text(
                            text = rightText,
                            style = TabularNumStyle.copy(
                                fontSize = 12.sp,
                                fontWeight = if (sub.status == SubTrackerStatus.AT_RISK) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (sub.status == SubTrackerStatus.AT_RISK) OrbitTheme.colors.danger else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
