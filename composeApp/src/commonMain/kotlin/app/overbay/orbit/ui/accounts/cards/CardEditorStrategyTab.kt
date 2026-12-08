package app.overbay.orbit.ui.accounts.cards

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.CreditCardStrategyEngine
import app.overbay.orbit.domain.LIFETIME_COOLDOWN_MONTHS
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.NO_COOLDOWN_OVERRIDE
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.CurrencyTextField
import app.overbay.orbit.ui.components.DateFieldButton
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitFieldLabel
import app.overbay.orbit.ui.components.OrbitOptionGrid
import app.overbay.orbit.ui.components.OrbitOptionTile
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.ui.components.OrbitSegmentedTabRow
import app.overbay.orbit.ui.components.OrbitSwitchRow
import app.overbay.orbit.ui.components.OrbitTextField
import app.overbay.orbit.ui.components.orbitMorphContentTransform
import app.overbay.orbit.util.LocalOrbitHaptics

private val COOLDOWN_OVERRIDE_OPTIONS = listOf(
    24 to "24 Months",
    48 to "48 Months",
    LIFETIME_COOLDOWN_MONTHS to "Lifetime",
    NO_COOLDOWN_OVERRIDE to "None"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardEditorStrategyTab(
    draft: CardEditorDraft,
    controller: CardEditorController,
    transactions: List<Transaction>,
    rewardsToolsEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val today = remember { LocalDateUtils.todayLocalDate() }
    val historySuggestions = remember(draft.accountId, transactions, draft.annualFeeCents) {
        CreditCardStrategyEngine.detectHistorySuggestions(
            accountId = draft.accountId,
            transactions = transactions,
            templateAnnualFeeCents = draft.annualFeeCents?.takeIf { it > 0L }
        )
    }

    val parsedOpened = remember(draft.openedDate) { LocalDateUtils.parseIsoDate(draft.openedDate) }
    val ageLabel = remember(draft.openedDate, draft.closedDate, today) {
        CardFormat.formatAccountAge(draft.openedDate, today, draft.closedDate)
    }
    val autoCooldown = remember(draft.cardName, draft.issuer) {
        CreditCardStrategyEngine.resolveAutoCooldownMonths(draft.cardName, draft.issuer)
    }
    val autoCooldownLabel = remember(autoCooldown) {
        val (months, _) = autoCooldown
        if (months >= LIFETIME_COOLDOWN_MONTHS) "Lifetime" else "$months Months"
    }
    val liveEligibility = remember(
        draft.cardName,
        draft.issuer,
        draft.openedDate,
        draft.subReceivedDate,
        draft.subCooldownMonths,
        draft.welcomeBonusMode
    ) {
        if (draft.subCooldownMonths != NO_COOLDOWN_OVERRIDE) {
            CreditCardStrategyEngine.computeSubEligibility(draft.toProfile(), today)
        } else null
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Account Timeline — ALWAYS visible (core lifecycle history)
        OrbitSectionCard(
            title = "Account Timeline",
            subtitle = "Opening date, closure date & product-change history",
            showHeaderDivider = false
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OrbitAccordionVisibility(
                    visible = historySuggestions.suggestedOpenedDate != null &&
                        draft.openedDate != historySuggestions.suggestedOpenedDate
                ) {
                    historySuggestions.suggestedOpenedDate?.let { opDate ->
                        AssistChip(
                            onClick = {
                                haptics.confirm()
                                controller.setOpenedDate(opDate)
                            },
                            label = {
                                Text("Earliest activity ${CardFormat.formatMilestoneDate(opDate)} \u00B7 Set as Opened Date")
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DateFieldButton(
                        date = parsedOpened,
                        onDateSelected = { dt -> controller.setOpenedDate(LocalDateUtils.formatIsoDate(dt)) },
                        onClear = { controller.setOpenedDate(null) },
                        label = "Opened Date",
                        placeholder = "Not Set",
                        isError = draft.errors.containsKey("openedDate"),
                        modifier = Modifier.weight(1f)
                    )
                    DateFieldButton(
                        date = draft.closedDate?.let { LocalDateUtils.parseIsoDate(it) },
                        onDateSelected = { dt ->
                            controller.updateDraft { it.copy(closedDate = LocalDateUtils.formatIsoDate(dt)) }
                        },
                        onClear = {
                            controller.updateDraft { it.copy(closedDate = null) }
                        },
                        label = "Closed Date",
                        placeholder = "Active",
                        isError = draft.errors.containsKey("closedDate"),
                        modifier = Modifier.weight(1f)
                    )
                }

                OrbitTextField(
                    value = draft.productChangedFrom.orEmpty(),
                    onValueChange = { pc ->
                        controller.updateDraft { it.copy(productChangedFrom = pc.ifBlank { null }) }
                    },
                    label = { Text("Product Changed From (Optional)") },
                    placeholder = { Text("e.g. Sapphire Preferred") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (parsedOpened != null) {
                    val summaryParts = buildList {
                        ageLabel?.let { add("Age: $it") }
                        add("Anniversary: ${LocalDateUtils.monthShortName(parsedOpened.monthNumber)} ${parsedOpened.dayOfMonth}")
                        if (rewardsToolsEnabled) {
                            val countsToward524 = draft.countsToward524Override ?: !draft.isBusinessCard
                            if (!countsToward524) {
                                add(if (draft.isBusinessCard) "5/24 Exempt (Biz)" else "5/24 Exempt")
                            } else {
                                val dropOff = LocalDateUtils.addMonthsClamped(parsedOpened, 24)
                                if (dropOff > today) {
                                    add("Drops off 5/24 ${CardFormat.formatMilestoneDate(LocalDateUtils.formatIsoDate(dropOff))}")
                                } else {
                                    add("5/24 Clear")
                                }
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = summaryParts.joinToString(" \u00B7 "),
                            style = TabularNumStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // 2. Welcome Bonus (SUB) — ALWAYS visible; keeps Bonus Offer editable in Earned mode too
        OrbitSectionCard(
            title = "Welcome Bonus (SUB)",
            subtitle = "Track sign-up bonus offer, spend target & earned date",
            showHeaderDivider = false
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OrbitSegmentedTabRow(
                    items = WelcomeBonusMode.entries,
                    selected = draft.welcomeBonusMode,
                    onSelect = { controller.setWelcomeBonusMode(it) },
                    label = { mode ->
                        when (mode) {
                            WelcomeBonusMode.NONE -> "None"
                            WelcomeBonusMode.WORKING -> "In Progress"
                            WelcomeBonusMode.EARNED -> "Earned"
                        }
                    }
                )

                AnimatedContent(
                    targetState = draft.welcomeBonusMode,
                    transitionSpec = { orbitMorphContentTransform(clip = false) },
                    modifier = Modifier.fillMaxWidth(),
                    label = "welcomeBonusModeTransition"
                ) { bonusMode ->
                    when (bonusMode) {
                        WelcomeBonusMode.WORKING -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OrbitTextField(
                                    value = draft.subRewardText.orEmpty(),
                                    onValueChange = { t -> controller.updateDraft { it.copy(subRewardText = t.ifBlank { null }) } },
                                    label = { Text("Bonus Offer") },
                                    placeholder = { Text("e.g. 75,000 Ultimate Rewards pts") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CurrencyTextField(
                                        cents = draft.targetSpendCents ?: 0L,
                                        onCentsChange = { c ->
                                            controller.updateDraft { it.copy(targetSpendCents = c.takeIf { it > 0L }) }
                                        },
                                        label = "Min Spend",
                                        modifier = Modifier.weight(1f)
                                    )
                                    DateFieldButton(
                                        date = draft.targetDeadlineDate?.let { LocalDateUtils.parseIsoDate(it) },
                                        onDateSelected = { dt ->
                                            controller.updateDraft { it.copy(targetDeadlineDate = LocalDateUtils.formatIsoDate(dt)) }
                                        },
                                        onClear = {
                                            controller.updateDraft { it.copy(targetDeadlineDate = null) }
                                        },
                                        label = "Spend Deadline",
                                        placeholder = "Not Set",
                                        isError = draft.errors.containsKey("targetDeadlineDate"),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                CurrencyTextField(
                                    cents = draft.subManualSpendOffsetCents,
                                    onCentsChange = { c ->
                                        controller.updateDraft { it.copy(subManualSpendOffsetCents = c.coerceAtLeast(0L)) }
                                    },
                                    label = "Prior / Unsynced Spend (Optional)",
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "Progress is estimated from synced purchases (excluding transfers, payments, fees & credits, minus refunds). Add prior spend here if charges occurred before syncing.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                        WelcomeBonusMode.EARNED -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OrbitTextField(
                                    value = draft.subRewardText.orEmpty(),
                                    onValueChange = { t -> controller.updateDraft { it.copy(subRewardText = t.ifBlank { null }) } },
                                    label = { Text("Bonus Offer Earned") },
                                    placeholder = { Text("e.g. 75,000 Ultimate Rewards pts") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                DateFieldButton(
                                    date = draft.subReceivedDate?.let { LocalDateUtils.parseIsoDate(it) },
                                    onDateSelected = { dt ->
                                        controller.updateDraft { it.copy(subReceivedDate = LocalDateUtils.formatIsoDate(dt)) }
                                    },
                                    onClear = {
                                        controller.updateDraft { it.copy(subReceivedDate = null) }
                                    },
                                    label = "Bonus Received Date",
                                    placeholder = "Not Set",
                                    isError = draft.errors.containsKey("subReceivedDate")
                                )
                            }
                        }
                        WelcomeBonusMode.NONE -> Unit
                    }
                }

                if (liveEligibility != null && (parsedOpened != null || !draft.subReceivedDate.isNullOrBlank())) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CardStatusPill(
                            text = liveEligibility.statusLabel,
                            tone = if (liveEligibility.isEligibleNow) CardStatusTone.POSITIVE else CardStatusTone.NEUTRAL
                        )
                    }
                }
            }
        }

        // 3. 5/24 & Cooldown Rules (Strategy Tools)
        if (rewardsToolsEnabled) {
            OrbitSectionCard(
                title = "5/24 & Cooldown Rules",
                subtitle = "Chase 5/24 slot eligibility & issuer bonus cooldown",
                showHeaderDivider = false
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OrbitSwitchRow(
                        title = "Business Card (5/24 Exempt)",
                        subtitle = "Exclude this card from personal Chase 5/24 count",
                        checked = draft.isBusinessCard,
                        onCheckedChange = { b -> controller.updateDraft { it.copy(isBusinessCard = b) } }
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrbitFieldLabel("Issuer Cooldown Rule")
                        OrbitOptionTile(
                            label = "Auto ($autoCooldownLabel)",
                            selected = draft.subCooldownMonths == null,
                            onClick = { controller.updateDraft { it.copy(subCooldownMonths = null) } },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OrbitOptionGrid(
                            items = COOLDOWN_OVERRIDE_OPTIONS,
                            selected = COOLDOWN_OVERRIDE_OPTIONS.firstOrNull { it.first == draft.subCooldownMonths },
                            onSelect = { (months, _) ->
                                controller.updateDraft { it.copy(subCooldownMonths = months) }
                            },
                            label = { it.second },
                            columns = 2
                        )
                    }
                }
            }
        }

        // 4. Notes & Memo
        OrbitSectionCard(
            title = "Notes & Memo",
            subtitle = "Retention offers, downgrade paths & private card notes",
            showHeaderDivider = false
        ) {
            OrbitTextField(
                value = draft.notes.orEmpty(),
                onValueChange = { t -> controller.updateDraft { it.copy(notes = t.ifBlank { null }) } },
                placeholder = { Text("Add retention offers, downgrade paths, or card notes\u2026") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
