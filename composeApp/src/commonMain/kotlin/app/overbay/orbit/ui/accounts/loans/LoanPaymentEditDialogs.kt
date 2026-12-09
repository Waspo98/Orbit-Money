package app.overbay.orbit.ui.accounts.loans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.LoanAnnualResetOverride
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.ui.accounts.cards.CardEditorDraft
import app.overbay.orbit.ui.components.CurrencyTextField
import app.overbay.orbit.ui.components.DateFieldButton
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitDropdownField
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.components.OrbitSwitchRow
import app.overbay.orbit.ui.components.OrbitTextField
import kotlin.math.abs

@Composable
fun EditLoanPaymentDialog(
    entry: LoanPaymentEntry,
    isSaving: Boolean = false,
    errorMessage: String? = null,
    onSave: (
        paymentKind: LoanPaymentKind,
        paymentDate: String,
        totalPaidCents: Cents,
        principalCents: Cents,
        interestCents: Cents,
        escrowCents: Cents,
        isUserOverride: Boolean,
        notes: String?
    ) -> Unit,
    onUnlinkOrDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var date by remember(entry) { mutableStateOf(LocalDateUtils.parseIsoDate(entry.paymentDate) ?: LocalDateUtils.todayLocalDate()) }
    var paymentKind by remember(entry) { mutableStateOf(entry.paymentKind) }
    var totalPaidCents by remember(entry) { mutableStateOf(entry.totalPaidCents) }
    var isUserOverride by remember(entry) { mutableStateOf(entry.isUserOverride) }
    var principalCents by remember(entry) { mutableStateOf(entry.principalCents) }
    var interestCents by remember(entry) { mutableStateOf(entry.interestCents) }
    var escrowCents by remember(entry) { mutableStateOf(entry.escrowCents) }
    var notes by remember(entry) { mutableStateOf(entry.notes.orEmpty()) }

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        title = "Edit Loan Payment",
        confirmText = "Save Changes",
        confirmEnabled = totalPaidCents > 0L && !isSaving,
        isSaving = isSaving,
        errorBannerText = errorMessage,
        onConfirm = {
            onSave(
                paymentKind,
                LocalDateUtils.formatIsoDate(date),
                abs(totalPaidCents),
                abs(principalCents),
                abs(interestCents),
                abs(escrowCents),
                isUserOverride,
                notes.trim().ifBlank { null }
            )
        },
        bodySpacing = 12.dp
    ) {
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
            label = "Total Paid",
            modifier = Modifier.fillMaxWidth()
        )
        OrbitSwitchRow(
            title = "Override Principal / Interest Split",
            subtitle = "Turn off to recalculate automatically from your loan rules",
            checked = isUserOverride,
            onCheckedChange = { isUserOverride = it }
        )
        OrbitAccordionVisibility(visible = isUserOverride) {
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
                    label = "Escrow",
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
        TextButton(
            onClick = onUnlinkOrDelete,
            enabled = !isSaving,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) {
            Text(if (entry.sourceTransactionId != null) "Unlink Transaction From Loan" else "Delete Manual Payment")
        }
    }
}

@Composable
fun EditAnnualResetOverrideDialog(
    year: Int,
    existingOverride: LoanAnnualResetOverride?,
    defaultAprBps: Int,
    isSaving: Boolean = false,
    errorMessage: String? = null,
    onSave: (LoanAnnualResetOverride?) -> Unit,
    onDismiss: () -> Unit
) {
    var monthlyInterestCents by remember(year, existingOverride) {
        mutableStateOf(existingOverride?.monthlyInterestCents ?: 0L)
    }
    var resetBalanceCents by remember(year, existingOverride) {
        mutableStateOf(existingOverride?.resetBalanceCents ?: 0L)
    }
    var aprText by remember(year, existingOverride) {
        mutableStateOf(existingOverride?.aprBps?.let { CardEditorDraft.formatBpsForInput(it) }.orEmpty())
    }
    var notes by remember(year, existingOverride) { mutableStateOf(existingOverride?.notes.orEmpty()) }
    val aprError = aprText.isNotBlank() && CardEditorDraft.parseBps(aprText) == null
    val resolvedError = if (aprError) "APR must be between 0% and 100%" else errorMessage

    OrbitModalSheet(
        onDismissRequest = onDismiss,
        title = "$year Annual Rate Lock",
        confirmText = "Save Override",
        confirmEnabled = !aprError && !isSaving,
        isSaving = isSaving,
        errorBannerText = resolvedError,
        onConfirm = {
            val parsedApr = aprText.takeIf { it.isNotBlank() }?.let { CardEditorDraft.parseBps(it) }
            onSave(
                LoanAnnualResetOverride(
                    resetBalanceCents = resetBalanceCents.takeIf { it > 0L },
                    aprBps = parsedApr,
                    monthlyInterestCents = monthlyInterestCents.takeIf { it > 0L },
                    notes = notes.trim().ifBlank { null }
                )
            )
        },
        bodySpacing = 12.dp
    ) {
        Text(
            text = "Customize the locked monthly interest or reset balance for $year (for example, if you and your lender rounded to a whole dollar).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        CurrencyTextField(
            cents = monthlyInterestCents,
            onCentsChange = { monthlyInterestCents = abs(it) },
            label = "Locked Monthly Interest (Optional)",
            modifier = Modifier.fillMaxWidth()
        )
        CurrencyTextField(
            cents = resetBalanceCents,
            onCentsChange = { resetBalanceCents = abs(it) },
            label = "Override Reset Balance (Optional)",
            modifier = Modifier.fillMaxWidth()
        )
        OrbitTextField(
            value = aprText,
            onValueChange = { aprText = it },
            label = { Text("Override APR % (Optional)") },
            placeholder = { Text("Default (${CardEditorDraft.formatBpsForInput(defaultAprBps)}%)") },
            isError = aprError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )
        OrbitTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Notes (Optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (existingOverride != null) {
            TextButton(
                onClick = { onSave(null) },
                enabled = !isSaving,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Reset $year Back to Automatic")
            }
        }
    }
}
