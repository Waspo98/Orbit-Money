package app.overbay.orbit.ui.transactions.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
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
import androidx.compose.ui.unit.sp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.displayEmoji
import app.overbay.orbit.data.model.labelWithEmoji
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.theme.toComposeColor
import app.overbay.orbit.ui.transactions.TransactionsUiState
import app.overbay.orbit.ui.transactions.TransactionsViewModel
import app.overbay.orbit.ui.transactions.sheets.SplitTransactionContent
import app.overbay.orbit.ui.transactions.sheets.TransactionEditorContent
import app.overbay.orbit.util.BackHandler
import app.overbay.orbit.util.LocalOrbitHaptics

private enum class InspectorSubMode { DETAIL, EDIT, SPLIT }

/**
 * Right-hand morphing inspector pane for Transactions on unfolded phones, tablets, and desktops.
 * Shows the read-only Transaction Detail view by default when a row is tapped, and morphs
 * smoothly into the Edit or Split form when those actions are triggered.
 *
 */
@Composable
fun TransactionDetailInspectorPane(
    state: TransactionsUiState,
    viewModel: TransactionsViewModel,
    onNavigate: (OrbitNavKey) -> Unit,
    onRequestDelete: (Long) -> Unit,
    onClosePane: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    var cachedTransaction by remember { mutableStateOf<Transaction?>(null) }
    if (state.inspectingTransaction != null) {
        cachedTransaction = state.inspectingTransaction
    }
    val inspecting = state.inspectingTransaction ?: cachedTransaction

    val subMode = when {
        state.showSplitSheet && inspecting != null -> InspectorSubMode.SPLIT
        state.showEditorSheet -> InspectorSubMode.EDIT
        else -> InspectorSubMode.DETAIL
    }

    BackHandler(enabled = (subMode == InspectorSubMode.EDIT && inspecting != null) || subMode == InspectorSubMode.SPLIT) {
        haptics.tick()
        if (subMode == InspectorSubMode.SPLIT) viewModel.closeSplitSheet() else viewModel.closeTransactionEditor()
    }

    AnimatedContent(
        targetState = subMode,
        transitionSpec = { fadeIn(OrbitSprings.effectsDefault()) togetherWith fadeOut(OrbitSprings.effectsDefault()) },
        modifier = modifier.fillMaxSize(),
        label = "transactionInspectorSubModeTransition"
    ) { mode ->
        when (mode) {
            InspectorSubMode.SPLIT -> {
                if (inspecting != null) {
                    SplitTransactionContent(
                        transaction = inspecting,
                        categories = state.categories,
                        onSplitConfirmed = { parentId, splits -> viewModel.splitTransaction(parentId, splits) },
                        onDismiss = { viewModel.closeSplitSheet() }
                    )
                }
            }
            InspectorSubMode.EDIT -> {
                TransactionEditorContent(
                    transaction = state.inspectingTransaction,
                    categories = state.categories,
                    accounts = state.accounts,
                    onSave = { id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId ->
                        viewModel.saveTransaction(id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId)
                    },
                    onResetToOriginal = { id -> viewModel.requestResetTransaction(id) },
                    onDelete = { id -> onRequestDelete(id) },
                    onSplit = { id ->
                        viewModel.closeTransactionEditor()
                        viewModel.openSplitSheet(id)
                    },
                    onDismiss = { if (state.inspectingTransaction != null) viewModel.closeTransactionEditor() else onClosePane() },
                    onCreateRule = { txn ->
                        viewModel.closeTransactionEditor()
                        viewModel.openCreateRuleModal(txn.id)
                    },
                    onMarkRecurring = { txn ->
                        viewModel.markTransactionRecurring(txn)
                        viewModel.closeTransactionEditor()
                        onNavigate(OrbitNavKey.Upcoming)
                    },
                    onImportCsv = {
                        viewModel.closeTransactionEditor()
                        viewModel.openCsvImportSheet()
                    },
                    showMhaOption = state.mhaEnabled
                )
            }
            InspectorSubMode.DETAIL -> {
                if (inspecting != null) {
                    val cat = state.categoryMap[inspecting.effectiveCategoryId]
                    val origCat = inspecting.originalCategoryId?.let { state.categoryMap[it] }
                    TransactionReadOnlyDetailContent(
                        transaction = inspecting,
                        categoryName = cat?.labelWithEmoji,
                        categoryIcon = cat?.displayEmoji,
                        categoryColorHex = cat?.color,
                        originalCategoryLabel = origCat?.labelWithEmoji,
                        accountName = state.accountMap[inspecting.accountId]?.name ?: inspecting.accountName,
                        mhaEnabled = state.mhaEnabled,
                        pinnedActions = state.transactionPinnedActions,
                        actionOrder = state.transactionActionOrder,
                        onClose = onClosePane,
                        onOpenCategoryPicker = { viewModel.openCategoryPicker(inspecting.id) },
                        onEdit = { viewModel.openTransactionEditor(inspecting.id) },
                        onSplit = { viewModel.openSplitSheet(inspecting.id) },
                        onCreateRule = { viewModel.openCreateRuleModal(inspecting.id) },
                        onMarkRecurring = {
                            viewModel.markTransactionRecurring(inspecting)
                            onNavigate(OrbitNavKey.Upcoming)
                        },
                        onToggleTransfer = { viewModel.toggleTransfer(inspecting.id) },
                        onToggleMha = { viewModel.toggleMha(inspecting.id) },
                        onToggleIgnore = { viewModel.toggleIgnore(inspecting.id) },
                        onDelete = { onRequestDelete(inspecting.id) },
                        onCustomizeActions = { viewModel.openCustomizeActionsSheet() },
                        onResetMerchant = { viewModel.requestResetField(inspecting.id, "merchant") },
                        onResetCategory = { viewModel.requestResetField(inspecting.id, "category") },
                        onResetField = { field -> viewModel.requestResetField(inspecting.id, field) },
                        onResetAll = { viewModel.requestResetTransaction(inspecting.id) },
                        onViewRule = { ruleId ->
                            viewModel.requestOpenRuleEditor(ruleId)
                            onNavigate(OrbitNavKey.Rules)
                        },
                        onViewBudgetMonth = { month ->
                            viewModel.requestOpenBudgetMonth(month)
                            onNavigate(OrbitNavKey.Budgets)
                        },
                        onFindLogo = { viewModel.openLogoFinder(inspecting.id) },
                        onUseCategoryIcon = { viewModel.useCategoryIconForTransaction(inspecting.id) },
                        onReportLogoStatus = { key, status -> viewModel.reportMerchantLogoStatus(key, status) },
                        accounts = state.accounts,
                        onLinkToLoan = { loanId, kind -> viewModel.linkTransactionToLoan(loanId, inspecting, kind) },
                        onUnlinkFromLoan = { loanId, entryId -> viewModel.unlinkTransactionFromLoan(loanId, entryId) },
                        onOpenLoanAccount = { loanId -> onNavigate(OrbitNavKey.Accounts(accountId = loanId)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionReadOnlyDetailContent(
    transaction: Transaction,
    categoryName: String?,
    categoryIcon: String?,
    categoryColorHex: String?,
    originalCategoryLabel: String? = null,
    accountName: String,
    mhaEnabled: Boolean,
    pinnedActions: List<String>,
    actionOrder: List<String>,
    onClose: () -> Unit,
    onOpenCategoryPicker: () -> Unit,
    onEdit: () -> Unit,
    onSplit: () -> Unit,
    onCreateRule: () -> Unit,
    onMarkRecurring: () -> Unit,
    onToggleTransfer: () -> Unit,
    onToggleMha: () -> Unit,
    onToggleIgnore: () -> Unit,
    onDelete: () -> Unit,
    onCustomizeActions: () -> Unit,
    onResetMerchant: () -> Unit,
    onResetCategory: () -> Unit,
    onResetField: (String) -> Unit,
    onResetAll: () -> Unit,
    onViewRule: (Long) -> Unit,
    onViewBudgetMonth: (String) -> Unit,
    onFindLogo: () -> Unit = {},
    onUseCategoryIcon: () -> Unit = {},
    onReportLogoStatus: (String, String) -> Unit = { _, _ -> },
    accounts: List<app.overbay.orbit.data.model.Account> = emptyList(),
    onLinkToLoan: (Long, app.overbay.orbit.data.model.LoanPaymentKind) -> Unit = { _, _ -> },
    onUnlinkFromLoan: (Long, Long) -> Unit = { _, _ -> },
    onOpenLoanAccount: (Long) -> Unit = {}
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors
    val catColor = categoryColorHex.toComposeColor(MaterialTheme.colorScheme.primary)
    val amountColor = when {
        transaction.effectiveIsTransfer -> MaterialTheme.colorScheme.secondary
        transaction.isIncome -> colors.income
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TransactionMerchantMark(
                transaction = transaction,
                categoryIcon = categoryIcon,
                categoryColor = catColor,
                size = 44.dp,
                cornerRadius = 12.dp,
                onFindLogo = onFindLogo,
                onUseCategoryIcon = onUseCategoryIcon,
                onReportLogoStatus = onReportLogoStatus
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = transaction.effectiveMerchant,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = MoneyUtils.formatCents(transaction.effectiveAmountCents, signed = true),
                    style = TabularNumStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                    color = amountColor
                )
            }
            IconButton(onClick = { haptics.tick(); onClose() }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close Details", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(thickness = 1.dp, color = OrbitTheme.colors.cardBorder)
        Spacer(modifier = Modifier.height(14.dp))

        // Provenance & Quick Links Card
        TransactionProvenanceCard(
            transaction = transaction,
            onResetToOriginal = { onResetAll() },
            mhaEnabled = mhaEnabled,
            onResetField = onResetField,
            onViewRule = onViewRule,
            onViewBudgetMonth = onViewBudgetMonth,
            onMarkRecurring = onMarkRecurring
        )

        Spacer(modifier = Modifier.height(14.dp))

        TransactionLoanLinkRow(
            transaction = transaction,
            accounts = accounts,
            onLinkToLoan = onLinkToLoan,
            onUnlinkFromLoan = onUnlinkFromLoan,
            onOpenLoanAccount = onOpenLoanAccount
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InspectorMetaItem(
                    label = "DATE",
                    value = transaction.effectiveDate,
                    subtitle = if (transaction.editedDate != null) "Orig: ${transaction.originalDate}" else null,
                    onReset = if (transaction.editedDate != null) ({ onResetField("date") }) else null
                )
                InspectorMetaItem(label = "ACCOUNT", value = accountName.ifBlank { "Account" })
                InspectorMetaItem(
                    label = "MERCHANT",
                    value = transaction.effectiveMerchant,
                    subtitle = if (transaction.editedMerchant != null && transaction.originalMerchant.isNotBlank()) {
                        "Originally: ${transaction.originalMerchant}"
                    } else null,
                    onReset = if (transaction.editedMerchant != null && !transaction.editedMerchantSource.orEmpty().startsWith("rule:")) onResetMerchant else null
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val categoryEdited = transaction.editedCategoryIdSource != null || transaction.editedCategoryId != null
                val categoryProv = parseFieldProvenance(categoryEdited, transaction.editedCategoryIdSource)
                Column {
                    FieldLabelWithProvenance(
                        label = "CATEGORY",
                        provenance = categoryProv,
                        onReset = onResetCategory,
                        onViewRule = onViewRule
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    TransactionCategoryChip(
                        categoryLabel = categoryName ?: if (transaction.effectiveIsTransfer) "🔄 Transfer" else "❓ Uncategorized",
                        categoryColor = catColor,
                        onClick = onOpenCategoryPicker
                    )
                    if (categoryProv != FieldEditProvenance.None) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Originally: ${originalCategoryLabel ?: "Uncategorized"}",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                InspectorMetaItem(
                    label = "ORIGINAL DESCRIPTION",
                    value = transaction.originalDescription ?: transaction.originalMerchant,
                    isMono = true
                )
                InspectorMetaItem(label = "NOTES", value = transaction.notes?.takeIf { it.isNotBlank() } ?: "None")
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
        HorizontalDivider(thickness = 1.dp, color = OrbitTheme.colors.cardBorder)
        Spacer(modifier = Modifier.height(16.dp))

        TransactionQuickActionStrip(
            transaction = transaction,
            pinnedIds = pinnedActions,
            orderIds = actionOrder,
            mhaEnabled = mhaEnabled,
            onEdit = onEdit,
            onSplit = onSplit,
            onCreateRule = onCreateRule,
            onMarkRecurring = onMarkRecurring,
            onToggleTransfer = onToggleTransfer,
            onToggleMha = onToggleMha,
            onToggleIgnore = onToggleIgnore,
            onDelete = onDelete,
            onCustomizeActions = onCustomizeActions
        )
    }
}
