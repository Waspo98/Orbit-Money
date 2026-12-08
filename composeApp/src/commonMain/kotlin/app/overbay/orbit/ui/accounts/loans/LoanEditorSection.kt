package app.overbay.orbit.ui.accounts.loans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.extractLoanAutoMatchConfig
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.LoanAutoMatchConfig
import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.accounts.cards.CardEditorDraft
import app.overbay.orbit.ui.components.CurrencyTextField
import app.overbay.orbit.ui.components.DateFieldButton
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitDropdownField
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.ui.components.OrbitSwitchRow
import app.overbay.orbit.ui.components.OrbitTextField
import kotlin.math.abs

private val MONTH_NAMES = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December"
)

fun loanMonthLabel(month: Int): String = MONTH_NAMES.getOrElse((month - 1).coerceIn(0, 11)) { "January" }

class AccountLoanFieldsState(
    initialProfile: LoanProfile?,
    private val accountId: Long,
    initialBalanceCents: Long,
    rules: List<TransactionRule>
) {
    private val initialAutoMatch = if (initialProfile != null) {
        extractLoanAutoMatchConfig(accountId, initialProfile.managedRuleId, rules)
    } else LoanAutoMatchConfig()

    var enabled by mutableStateOf(initialProfile != null)
    var interestMode by mutableStateOf(initialProfile?.interestMode ?: LoanInterestMode.STANDARD_MONTHLY)
    var openingBalanceCents by mutableStateOf(
        initialProfile?.openingBalanceCents ?: abs(initialBalanceCents)
    )
    var startDate by mutableStateOf(
        initialProfile?.startDate?.ifBlank { LocalDateUtils.todayIsoDate() } ?: LocalDateUtils.todayIsoDate()
    )
    var aprText by mutableStateOf(
        if (initialProfile != null) CardEditorDraft.formatBpsForInput(initialProfile.aprBps) else ""
    )
    var resetMonth by mutableStateOf(initialProfile?.resetMonth?.coerceIn(1, 12) ?: 1)
    var scheduledPaymentCents by mutableStateOf(initialProfile?.scheduledPaymentCents ?: 0L)
    var paymentDayText by mutableStateOf(initialProfile?.paymentDayOfMonth?.toString().orEmpty())
    var escrowPortionCents by mutableStateOf(initialProfile?.escrowPortionCents ?: 0L)
    var lenderName by mutableStateOf(initialProfile?.lenderName.orEmpty())
    var autoApplyPending by mutableStateOf(initialProfile?.autoApplyPending ?: false)
    var linkedHousingUpcomingIds by mutableStateOf(initialProfile?.linkedHousingUpcomingIds.orEmpty().toSet())

    // Auto-Match managed rule fields
    var autoMatchEnabled by mutableStateOf(initialAutoMatch.enabled)
    var fundingAccountId by mutableStateOf(initialAutoMatch.fundingAccountId)
    var merchantContains by mutableStateOf(initialAutoMatch.merchantContains)
    var matchMinCents by mutableStateOf(initialAutoMatch.minAmountCents ?: 0L)
    var matchMaxCents by mutableStateOf(initialAutoMatch.maxAmountCents ?: 0L)
    var matchPaymentKind by mutableStateOf(initialAutoMatch.paymentKind)

    val aprError: Boolean
        get() = enabled && interestMode != LoanInterestMode.ZERO_INTEREST &&
            aprText.isNotBlank() && CardEditorDraft.parseBps(aprText) == null
    val paymentDayError: Boolean
        get() = enabled && paymentDayText.trim().let { it.isNotEmpty() && it.toIntOrNull()?.let { d -> d in 1..31 } != true }
    val openingBalanceError: Boolean
        get() = enabled && openingBalanceCents <= 0L
    val isValid: Boolean
        get() = !aprError && !paymentDayError && !openingBalanceError

    val firstErrorMessage: String?
        get() = when {
            openingBalanceError -> "Enter a starting loan principal balance greater than \$0"
            aprError -> "APR must be between 0% and 100%"
            paymentDayError -> "Payment day must be between 1 and 31"
            else -> null
        }

    fun toLoanProfile(existing: LoanProfile?, resolvedAccountId: Long): LoanProfile {
        val base = existing ?: LoanProfile(accountId = resolvedAccountId)
        val parsedAprBps = if (interestMode == LoanInterestMode.ZERO_INTEREST) {
            0
        } else {
            aprText.takeIf { it.isNotBlank() }?.let { CardEditorDraft.parseBps(it) } ?: 0
        }
        return base.copy(
            accountId = resolvedAccountId,
            interestMode = interestMode,
            openingBalanceCents = abs(openingBalanceCents),
            startDate = startDate.ifBlank { LocalDateUtils.todayIsoDate() },
            aprBps = parsedAprBps,
            resetMonth = resetMonth.coerceIn(1, 12),
            scheduledPaymentCents = abs(scheduledPaymentCents),
            paymentDayOfMonth = paymentDayText.trim().toIntOrNull()?.takeIf { it in 1..31 },
            escrowPortionCents = abs(escrowPortionCents),
            lenderName = lenderName.trim().ifBlank { null },
            autoApplyPending = autoApplyPending,
            linkedHousingUpcomingIds = linkedHousingUpcomingIds.toList().sorted()
        )
    }

    fun toAutoMatchConfig(): LoanAutoMatchConfig = LoanAutoMatchConfig(
        enabled = autoMatchEnabled,
        fundingAccountId = fundingAccountId,
        merchantContains = merchantContains.trim(),
        minAmountCents = matchMinCents.takeIf { it > 0L },
        maxAmountCents = matchMaxCents.takeIf { it > 0L && it >= matchMinCents },
        paymentKind = matchPaymentKind
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanEditorSection(
    state: AccountLoanFieldsState,
    fundingAccounts: List<Account>,
    housingUpcomingItems: List<UpcomingItem>,
    modifier: Modifier = Modifier
) {
    OrbitSectionCard(
        title = "Custom Loan & Amortization",
        modifier = modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OrbitSwitchRow(
                title = "Track Loan Schedule & Payments",
                subtitle = "Calculate principal vs. interest and auto-update balance when payments post",
                checked = state.enabled,
                onCheckedChange = { state.enabled = it }
            )

            OrbitAccordionVisibility(visible = state.enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(color = OrbitTheme.colors.cardBorder)

                    OrbitDropdownField(
                        label = "Interest Calculation Mode",
                        selectedText = state.interestMode.displayName,
                        options = LoanInterestMode.entries,
                        optionLabel = { it.displayName },
                        onOptionSelected = { state.interestMode = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = state.interestMode.shortDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            CurrencyTextField(
                                cents = state.openingBalanceCents,
                                onCentsChange = { state.openingBalanceCents = abs(it) },
                                label = "Starting Principal",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            DateFieldButton(
                                date = LocalDateUtils.parseIsoDate(state.startDate) ?: LocalDateUtils.todayLocalDate(),
                                onDateSelected = { state.startDate = LocalDateUtils.formatIsoDate(it) },
                                label = "Start Date",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.interestMode != LoanInterestMode.ZERO_INTEREST) {
                            Box(modifier = Modifier.weight(1f)) {
                                OrbitTextField(
                                    value = state.aprText,
                                    onValueChange = { state.aprText = it },
                                    label = { Text("Annual Interest (APR %)") },
                                    placeholder = { Text("e.g. 4.00") },
                                    isError = state.aprError,
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            CurrencyTextField(
                                cents = state.scheduledPaymentCents,
                                onCentsChange = { state.scheduledPaymentCents = abs(it) },
                                label = "Monthly Payment",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    OrbitAccordionVisibility(visible = state.interestMode == LoanInterestMode.ANNUAL_RESET) {
                        OrbitDropdownField(
                            label = "Annual Interest Reset Month",
                            selectedText = loanMonthLabel(state.resetMonth),
                            options = (1..12).toList(),
                            optionLabel = ::loanMonthLabel,
                            onOptionSelected = { state.resetMonth = it },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            CurrencyTextField(
                                cents = state.escrowPortionCents,
                                onCentsChange = { state.escrowPortionCents = abs(it) },
                                label = "Included Escrow (Optional)",
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            OrbitTextField(
                                value = state.paymentDayText,
                                onValueChange = { state.paymentDayText = it.filter(Char::isDigit).take(2) },
                                label = { Text("Due Day (1-31)") },
                                placeholder = { Text("e.g. 1") },
                                isError = state.paymentDayError,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    OrbitTextField(
                        value = state.lenderName,
                        onValueChange = { state.lenderName = it },
                        label = { Text("Lender / Note Holder (Optional)") },
                        placeholder = { Text("e.g. Mom & Dad, Private Lender") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider(color = OrbitTheme.colors.cardBorder)

                    OrbitSwitchRow(
                        title = "Auto-Link Matching Payments",
                        subtitle = "Creates a synced Rule that applies matching checking/bank payments automatically",
                        checked = state.autoMatchEnabled,
                        onCheckedChange = { state.autoMatchEnabled = it }
                    )

                    OrbitAccordionVisibility(visible = state.autoMatchEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val acctOptions = listOf<Long?>(null) + fundingAccounts.map { it.id }
                            val selectedFunding = fundingAccounts.firstOrNull { it.id == state.fundingAccountId }
                            OrbitDropdownField(
                                label = "Paid From Account (Optional)",
                                selectedText = selectedFunding?.name ?: "Any Account",
                                options = acctOptions,
                                optionLabel = { id ->
                                    if (id == null) "Any Account"
                                    else fundingAccounts.firstOrNull { it.id == id }?.name ?: "Account"
                                },
                                onOptionSelected = { state.fundingAccountId = it },
                                modifier = Modifier.fillMaxWidth()
                            )

                            OrbitTextField(
                                value = state.merchantContains,
                                onValueChange = { state.merchantContains = it },
                                label = { Text("Merchant / Description Contains") },
                                placeholder = { Text("e.g. Zelle Mom & Dad, Mortgage") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    CurrencyTextField(
                                        cents = state.matchMinCents,
                                        onCentsChange = { state.matchMinCents = abs(it) },
                                        label = "Min / Exact Amount",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    CurrencyTextField(
                                        cents = state.matchMaxCents,
                                        onCentsChange = { state.matchMaxCents = abs(it) },
                                        label = "Max Amount (Optional)",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            OrbitDropdownField(
                                label = "Matched Payment Type",
                                selectedText = state.matchPaymentKind.displayName,
                                options = LoanPaymentKind.entries,
                                optionLabel = { it.displayName },
                                onOptionSelected = { state.matchPaymentKind = it },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    OrbitSwitchRow(
                        title = "Apply Pending Transactions Immediately",
                        subtitle = "Off waits until payments post before updating principal",
                        checked = state.autoApplyPending,
                        onCheckedChange = { state.autoApplyPending = it }
                    )

                    if (housingUpcomingItems.isNotEmpty()) {
                        HorizontalDivider(color = OrbitTheme.colors.cardBorder)
                        Text(
                            text = "Related Monthly Housing Costs (Optional)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Tag separate Taxes, HOA, or Insurance items to view your All-In Monthly Housing cost",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            housingUpcomingItems.forEach { item ->
                                val selected = item.id in state.linkedHousingUpcomingIds
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        state.linkedHousingUpcomingIds = if (selected) {
                                            state.linkedHousingUpcomingIds - item.id
                                        } else {
                                            state.linkedHousingUpcomingIds + item.id
                                        }
                                    },
                                    label = {
                                        Text(
                                            "${item.name} (${MoneyUtils.formatCents(item.amountCents)})",
                                            fontSize = 12.sp
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
