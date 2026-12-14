package app.overbay.orbit.ui.accounts.loans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.CurrencyTextField
import app.overbay.orbit.ui.components.DateFieldButton
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitDropdownField
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.components.OrbitSwitchRow
import app.overbay.orbit.ui.components.OrbitTextField
import kotlin.math.abs

@Composable
fun LinkLoanTransactionDialog(
    loanAccount: Account,
    profile: LoanProfile,
    allTransactions: List<Transaction>,
    searchQuery: String,
    selectedTxnId: Long?,
    paymentKind: LoanPaymentKind,
    onSearchQueryChange: (String) -> Unit,
    onSelectTxnId: (Long?) -> Unit,
    onPaymentKindChange: (LoanPaymentKind) -> Unit,
    isSaving: Boolean = false,
    errorMessage: String? = null,
    onLink: (Transaction, LoanPaymentKind) -> Unit,
    onDismiss: () -> Unit
) {
    val alreadyLinkedIds = remember(profile.entries) {
        profile.entries
            .filter { it.status == LoanEntryStatus.APPLIED && it.sourceTransactionId != null }
            .mapNotNull { it.sourceTransactionId }
            .toSet()
    }
    val candidates = remember(allTransactions, loanAccount.id, alreadyLinkedIds, searchQuery) {
        val q = searchQuery.trim().lowercase()
        allTransactions
            .asSequence()
            .filter { txn ->
                txn.accountId != loanAccount.id &&
                    !txn.effectiveIsIgnored &&
                    txn.effectiveAmountCents < 0L &&
                    txn.id !in alreadyLinkedIds &&
                    (q.isEmpty() ||
                        txn.effectiveMerchant.lowercase().contains(q) ||
                        (txn.originalDescription?.lowercase()?.contains(q) == true) ||
                        txn.accountName.lowercase().contains(q))
            }
            .sortedByDescending { it.effectiveDate }
            .take(30)
            .toList()
    }

    val selectedTxn = remember(allTransactions, selectedTxnId) {
        selectedTxnId?.let { id -> allTransactions.firstOrNull { it.id == id } }
    }

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        title = "Link Transaction to ${loanAccount.name}",
        confirmText = "Link Payment",
        confirmEnabled = selectedTxn != null && !isSaving,
        isSaving = isSaving,
        errorBannerText = errorMessage,
        onConfirm = { selectedTxn?.let { onLink(it, paymentKind) } },
        bodySpacing = 12.dp
    ) {
        OrbitDropdownField(
            label = "Apply As",
            selectedText = paymentKind.displayName,
            options = LoanPaymentKind.entries,
            optionLabel = { it.displayName },
            onOptionSelected = onPaymentKindChange,
            modifier = Modifier.fillMaxWidth()
        )
        OrbitTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text("Search Outflow Transactions") },
            placeholder = { Text("Merchant, description, or account") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (candidates.isEmpty()) {
            Text(
                text = "No matching unlinked outflow transactions found.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                candidates.forEach { txn ->
                    val isSelected = selectedTxn?.id == txn.id
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else OrbitTheme.colors.cardBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectTxnId(txn.id) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = txn.effectiveMerchant,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${txn.effectiveDate} • ${txn.accountName.ifBlank { "Account" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = MoneyUtils.formatCents(abs(txn.effectiveAmountCents)),
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LogManualLoanPaymentDialog(
    loanAccount: Account,
    defaultExtraPrincipal: Boolean,
    defaultAmountCents: Cents,
    isSaving: Boolean = false,
    errorMessage: String? = null,
    onSave: (
        paymentDate: String,
        totalPaidCents: Cents,
        paymentKind: LoanPaymentKind,
        isUserOverride: Boolean,
        principalCents: Cents,
        interestCents: Cents,
        escrowCents: Cents,
        notes: String?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var date by remember { mutableStateOf(LocalDateUtils.todayLocalDate()) }
    var paymentKind by remember {
        mutableStateOf(if (defaultExtraPrincipal) LoanPaymentKind.EXTRA_PRINCIPAL else LoanPaymentKind.REGULAR)
    }
    var totalPaidCents by remember {
        mutableStateOf(if (defaultExtraPrincipal) 0L else abs(defaultAmountCents))
    }
    var customSplit by remember { mutableStateOf(false) }
    var principalCents by remember { mutableStateOf(0L) }
    var interestCents by remember { mutableStateOf(0L) }
    var escrowCents by remember { mutableStateOf(0L) }
    var notes by remember { mutableStateOf("") }

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        title = if (paymentKind == LoanPaymentKind.EXTRA_PRINCIPAL) "Log Extra Principal" else "Log Loan Payment",
        confirmText = "Save Payment",
        confirmEnabled = totalPaidCents > 0L && !isSaving,
        isSaving = isSaving,
        errorBannerText = errorMessage,
        onConfirm = {
            onSave(
                LocalDateUtils.formatIsoDate(date),
                abs(totalPaidCents),
                paymentKind,
                customSplit,
                abs(principalCents),
                abs(interestCents),
                abs(escrowCents),
                notes.trim().ifBlank { null }
            )
        },
        bodySpacing = 12.dp
    ) {
        Text(
            text = "Applies directly to ${loanAccount.name} without creating a duplicate checking transaction.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OrbitDropdownField(
            label = "Payment Type",
            selectedText = paymentKind.displayName,
            options = LoanPaymentKind.entries,
            optionLabel = { it.displayName },
            onOptionSelected = { paymentKind = it },
            modifier = Modifier.fillMaxWidth()
        )
        DateFieldButton(
            date = date,
            onDateSelected = { date = it },
            label = "Payment Date",
            modifier = Modifier.fillMaxWidth()
        )
        CurrencyTextField(
            cents = totalPaidCents,
            onCentsChange = { totalPaidCents = abs(it) },
            label = "Payment Amount",
            modifier = Modifier.fillMaxWidth()
        )
        OrbitSwitchRow(
            title = "Custom Principal / Interest Split",
            subtitle = "Off calculates split automatically from loan terms",
            checked = customSplit,
            onCheckedChange = { customSplit = it }
        )
        OrbitAccordionVisibility(visible = customSplit) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.weight(1f)) {
                        CurrencyTextField(
                            cents = principalCents,
                            onCentsChange = { principalCents = abs(it) },
                            label = "Principal",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        CurrencyTextField(
                            cents = interestCents,
                            onCentsChange = { interestCents = abs(it) },
                            label = "Interest",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                CurrencyTextField(
                    cents = escrowCents,
                    onCentsChange = { escrowCents = abs(it) },
                    label = "Escrow (Optional)",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        OrbitTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Notes (Optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
