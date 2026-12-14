package app.overbay.orbit.ui.upcoming.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.domain.CardCycleStatus
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.UpcomingEngine
import app.overbay.orbit.domain.UpcomingItemScheduleStatus
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.components.OrbitScaleBadgeVisibility
import app.overbay.orbit.ui.components.orbitTactilePress
import app.overbay.orbit.util.LocalOrbitHaptics

@Composable
fun UpcomingCalendarStrip(
    selectedDate: String?,
    items: List<UpcomingItem>,
    onSelectDate: (String?) -> Unit,
    annualFees: List<CardCycleStatus> = emptyList(),
    scheduleStatuses: Map<Long, UpcomingItemScheduleStatus> = emptyMap(),
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val todayIso = LocalDateUtils.todayIsoDate()
    val todayParsed = LocalDateUtils.parseIsoDate(todayIso) ?: return

    val dates = remember(todayIso) {
        (0..13).map { dayOffset ->
            LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(todayParsed, dayOffset))
        }
    }
    val endDateIso = dates.last()
    val colors = OrbitTheme.colors

    val (incomeDates, expenseDates) = remember(items, annualFees, scheduleStatuses, todayIso, endDateIso) {
        val inc = mutableSetOf<String>()
        val exp = mutableSetOf<String>()
        items.forEach { item ->
            val isInc = item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME
            val matchedDates = scheduleStatuses[item.id]?.matchedDates.orEmpty()
            val projected = UpcomingEngine.generateDates(item, todayIso, endDateIso)
                .filterNot { it in matchedDates }
            if (isInc) inc.addAll(projected) else exp.addAll(projected)
        }
        annualFees.forEach { fee ->
            val feeIso = fee.nextAnnualFeeDate?.let { LocalDateUtils.formatIsoDate(it) }
            if (feeIso != null && feeIso in todayIso..endDateIso) exp.add(feeIso)
        }
        inc to exp
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        dates.forEach { dateIso ->
            val isSelected = selectedDate == dateIso
            val isToday = dateIso == todayIso
            val hasIncome = incomeDates.contains(dateIso)
            val hasExpense = expenseDates.contains(dateIso)
            val parsed = LocalDateUtils.parseIsoDate(dateIso)

            val dayOfWeek = parsed?.dayOfWeek?.name?.take(3) ?: ""
            val dayNum = parsed?.dayOfMonth?.toString() ?: ""

            val pillColor by animateColorAsState(
                targetValue = when {
                    isSelected -> MaterialTheme.colorScheme.primaryContainer
                    isToday -> MaterialTheme.colorScheme.surfaceContainerHigh
                    else -> MaterialTheme.colorScheme.surface
                },
                animationSpec = OrbitSprings.ColorEffectsFast,
                label = "calendarPillColor"
            )
            val pillBorderColor by animateColorAsState(
                targetValue = when {
                    isSelected -> MaterialTheme.colorScheme.primary
                    isToday -> MaterialTheme.colorScheme.outline
                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                },
                animationSpec = OrbitSprings.ColorEffectsFast,
                label = "calendarPillBorder"
            )
            val dayTextColor by animateColorAsState(
                targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = OrbitSprings.ColorEffectsFast,
                label = "calendarDayTextColor"
            )
            val numTextColor by animateColorAsState(
                targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                animationSpec = OrbitSprings.ColorEffectsFast,
                label = "calendarNumTextColor"
            )

            Surface(
                onClick = {
                    haptics.tick()
                    onSelectDate(if (isSelected) null else dateIso)
                },
                shape = RoundedCornerShape(16.dp),
                color = pillColor,
                border = BorderStroke(
                    width = if (isSelected || isToday) 1.5.dp else 1.dp,
                    color = pillBorderColor
                ),
                modifier = Modifier
                    .width(52.dp)
                    .height(74.dp)
                    .orbitTactilePress()
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = dayOfWeek,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = dayTextColor
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = dayNum,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = numTextColor
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.height(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OrbitScaleBadgeVisibility(visible = hasIncome) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(colors.income)
                            )
                        }
                        OrbitScaleBadgeVisibility(visible = hasExpense) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(colors.expense)
                            )
                        }
                    }
                }
            }
        }
    }
}
