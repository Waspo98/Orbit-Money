package app.overbay.orbit.ui.rules.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.RuleAction
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.ui.components.OrbitCompactDropdownPill

@Composable
internal fun RuleLoanActionFields(
    action: RuleAction,
    accounts: List<Account>,
    onActionChanged: (RuleAction) -> Unit
) {
    val loanAccounts = remember(accounts) {
        accounts.filter { !it.isArchived && it.type in setOf(AccountType.MORTGAGE, AccountType.LOAN) }
    }
    val resolvedLoanId = action.targetAccountId ?: action.value.toLongOrNull()
    val selectedLoan = loanAccounts.find { it.id == resolvedLoanId }
    val currentKind = LoanPaymentKind.fromStorage(action.paymentKind)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Spacer(modifier = Modifier.height(2.dp))
        OrbitCompactDropdownPill(
            selectedText = selectedLoan?.name ?: "Select Loan / Mortgage",
            options = loanAccounts,
            optionLabel = { it.name },
            onOptionSelected = { loanAcct ->
                onActionChanged(
                    action.copy(
                        type = RuleActionType.LINK_LOAN_PAYMENT,
                        value = loanAcct.id.toString(),
                        targetAccountId = loanAcct.id,
                        paymentKind = currentKind.storageKey
                    )
                )
            },
            fillWidth = true,
            isPlaceholder = selectedLoan == null,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
        OrbitCompactDropdownPill(
            selectedText = currentKind.displayName,
            options = LoanPaymentKind.entries,
            optionLabel = { it.displayName },
            onOptionSelected = { kind ->
                onActionChanged(
                    action.copy(
                        type = RuleActionType.LINK_LOAN_PAYMENT,
                        paymentKind = kind.storageKey
                    )
                )
            },
            fillWidth = true,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    }
}
