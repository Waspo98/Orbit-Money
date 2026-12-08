package app.overbay.orbit.ui.transactions.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitActionChip
import app.overbay.orbit.ui.components.OrbitDropdownField

/**
 * Displays the linked loan payment breakdown (principal/interest) for a transaction,
 * or offers a one-tap inline picker to link an outflow transaction to any tracked loan.
 */
@Composable
fun TransactionLoanLinkRow(
    transaction: Transaction,
    accounts: List<Account>,
    onLinkToLoan: (loanAccountId: Long, paymentKind: LoanPaymentKind) -> Unit,
    onUnlinkFromLoan: (loanAccountId: Long, entryId: Long) -> Unit,
    onOpenLoanAccount: (loanAccountId: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val trackedLoans = remember(accounts, transaction.accountId) {
        accounts.filter { !it.isArchived && it.loanProfile != null && it.id != transaction.accountId }
    }
    if (trackedLoans.isEmpty()) return

    val linkedMatch: Pair<Account, LoanPaymentEntry>? = remember(trackedLoans, transaction.id) {
        trackedLoans.firstNotNullOfOrNull { acct ->
            val entry = acct.loanProfile?.entries?.firstOrNull {
                it.status == LoanEntryStatus.APPLIED && it.sourceTransactionId == transaction.id
            }
            if (entry != null) acct to entry else null
        }
    }

    // Only allow linking outflows (or show existing link)
    if (linkedMatch == null && (transaction.effectiveAmountCents >= 0L || transaction.effectiveIsIgnored)) {
        return
    }

    val colors = OrbitTheme.colors
    var expandedPicker by remember(transaction.id) { mutableStateOf(false) }
    var selectedLoanId by remember(transaction.id, trackedLoans) { mutableStateOf(trackedLoans.firstOrNull()?.id) }
    var selectedKind by remember(transaction.id) { mutableStateOf(LoanPaymentKind.REGULAR) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (linkedMatch != null) {
                val (loanAcct, entry) = linkedMatch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Linked Loan Payment",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = loanAcct.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Principal ${MoneyUtils.formatCents(entry.principalCents)} • Interest ${MoneyUtils.formatCents(entry.interestCents)}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrbitActionChip(
                        label = "View Loan",
                        leadingIcon = Icons.AutoMirrored.Filled.ArrowForward,
                        onClick = { onOpenLoanAccount(loanAcct.id) }
                    )
                    OrbitActionChip(
                        label = "Unlink",
                        leadingIcon = Icons.Default.Close,
                        isDestructive = true,
                        onClick = { onUnlinkFromLoan(loanAcct.id, entry.id) }
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Loan Payment",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Apply this payment to a tracked loan balance",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OrbitActionChip(
                        label = if (expandedPicker) "Hide" else "Link to Loan",
                        leadingIcon = Icons.Default.Add,
                        onClick = { expandedPicker = !expandedPicker }
                    )
                }

                OrbitAccordionVisibility(visible = expandedPicker) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(modifier = Modifier.height(2.dp))
                        val chosenLoan = trackedLoans.firstOrNull { it.id == selectedLoanId } ?: trackedLoans.first()
                        OrbitDropdownField(
                            label = "Loan Account",
                            selectedText = chosenLoan.name,
                            options = trackedLoans,
                            optionLabel = { it.name },
                            onOptionSelected = { selectedLoanId = it.id },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OrbitDropdownField(
                            label = "Payment Type",
                            selectedText = selectedKind.displayName,
                            options = LoanPaymentKind.entries,
                            optionLabel = { it.displayName },
                            onOptionSelected = { selectedKind = it },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { expandedPicker = false }) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    onLinkToLoan(chosenLoan.id, selectedKind)
                                    expandedPicker = false
                                }
                            ) {
                                Text("Apply Payment")
                            }
                        }
                    }
                }
            }
        }
    }
}
