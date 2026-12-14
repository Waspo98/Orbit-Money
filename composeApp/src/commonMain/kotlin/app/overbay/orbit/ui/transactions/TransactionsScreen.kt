package app.overbay.orbit.ui.transactions

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.data.model.labelWithEmoji
import app.overbay.orbit.ui.components.FilterBottomSheet
import app.overbay.orbit.ui.components.OrbitConfirmationDialog
import app.overbay.orbit.ui.rules.RuleDraftDefaults
import app.overbay.orbit.ui.rules.sheets.RuleEditorSheet
import app.overbay.orbit.ui.transactions.components.TransactionBatchActionBar
import app.overbay.orbit.ui.transactions.components.TransactionDetailInspectorPane
import app.overbay.orbit.ui.transactions.components.TransactionsListPane
import app.overbay.orbit.ui.transactions.sheets.CategoryPickerSheet
import app.overbay.orbit.ui.transactions.sheets.CsvImportSheet
import app.overbay.orbit.ui.transactions.sheets.MerchantLogoFinderDialog
import app.overbay.orbit.ui.transactions.sheets.SplitTransactionSheet
import app.overbay.orbit.ui.transactions.sheets.TransactionActionsCustomizeSheet
import app.overbay.orbit.ui.transactions.sheets.TransactionEditorSheet
import app.overbay.orbit.util.BackHandler
import app.overbay.orbit.util.LocalDevicePosture
import app.overbay.orbit.util.LocalOrbitHaptics

@Composable
fun TransactionsScreen(
    viewModel: TransactionsViewModel,
    onNavigate: (OrbitNavKey) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val posture = LocalDevicePosture.current
    val haptics = LocalOrbitHaptics.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.syncSnackbarEvent) {
        val event = state.syncSnackbarEvent ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(
            message = event.message,
            duration = SnackbarDuration.Short
        )
        viewModel.clearSyncSnackbar(event.id)
    }

    BackHandler(enabled = state.isSelectionMode) {
        haptics.tick()
        viewModel.clearSelection()
    }

    BackHandler(enabled = state.isSearchActive) {
        haptics.tick()
        viewModel.setSearchActive(false)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= 600.dp || posture.supportsTwoPane
        val isDetailOpen = isTwoPane && (
            state.inspectingTransaction != null ||
                state.showEditorSheet ||
                (state.showSplitSheet && state.inspectingTransaction != null)
            )

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (state.isSelectionMode) {
                    TransactionBatchActionBar(
                        selectedCount = state.selectedCount,
                        totalCount = state.filteredTransactions.size,
                        onSelectAll = { viewModel.selectAll() },
                        onClearSelection = { viewModel.clearSelection() },
                        onCategorize = { viewModel.setShowCategoryBatchPicker(true) },
                        onMarkTransfer = { viewModel.batchMarkTransfer(true) },
                        onToggleMha = { viewModel.batchToggleMha() },
                        onDelete = { viewModel.setShowBatchDeleteConfirm(true) },
                        categories = state.categories,
                        showCategoryPicker = state.showCategoryBatchPicker,
                        onDismissCategoryPicker = { viewModel.setShowCategoryBatchPicker(false) },
                        onSelectCategory = { catId ->
                            viewModel.batchCategorize(catId)
                            viewModel.setShowCategoryBatchPicker(false)
                        },
                        showMha = state.mhaEnabled
                    )
                }
            }
        ) { paddingValues ->
            TransactionsListPane(
                state = state,
                viewModel = viewModel,
                onNavigate = onNavigate,
                onSelectForInspect = { id ->
                    if (isTwoPane) {
                        viewModel.selectTransactionForInspect(id)
                    } else {
                        viewModel.toggleExpandTransaction(id)
                    }
                },
                isWideScreen = isTwoPane,
                isDetailOpen = isDetailOpen,
                onDismissDetail = { viewModel.dismissInspectorPane() },
                detailPane = if (isTwoPane) {
                    {
                        TransactionDetailInspectorPane(
                            state = state,
                            viewModel = viewModel,
                            onNavigate = onNavigate,
                            onRequestDelete = { id -> viewModel.setSingleDeleteConfirmId(id) },
                            onClosePane = { viewModel.dismissInspectorPane() }
                        )
                    }
                } else null,
                modifier = Modifier.padding(paddingValues)
            )
        }

        // Compact Phone Modal Sheets (on wide screens these open inside the right morphing pane)
        if (!isTwoPane && state.showEditorSheet && state.inspectingTransactionId != null) {
            TransactionEditorSheet(
                transaction = state.inspectingTransaction,
                categories = state.categories,
                accounts = state.accounts,
                onSave = { id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId ->
                    viewModel.saveTransaction(id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId)
                },
                onResetToOriginal = { id -> viewModel.requestResetTransaction(id) },
                onDelete = { id -> viewModel.setSingleDeleteConfirmId(id) },
                onSplit = { id ->
                    viewModel.closeTransactionEditor()
                    viewModel.openSplitSheet(id)
                },
                onDismiss = { viewModel.closeTransactionEditor() },
                onCreateRule = { txn ->
                    viewModel.closeTransactionEditor()
                    viewModel.openCreateRuleModal(txn.id)
                },
                onMarkRecurring = { txn ->
                    viewModel.markTransactionRecurring(txn)
                    viewModel.closeTransactionEditor()
                    onNavigate(OrbitNavKey.Upcoming)
                },
                showMhaOption = state.mhaEnabled
            )
        }

        if (!isTwoPane && state.showEditorSheet && state.inspectingTransactionId == null) {
            TransactionEditorSheet(
                transaction = null,
                categories = state.categories,
                accounts = state.accounts,
                onSave = { id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId ->
                    viewModel.saveTransaction(id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId)
                },
                onResetToOriginal = {},
                onDelete = {},
                onSplit = {},
                onDismiss = { viewModel.closeTransactionEditor() },
                onImportCsv = {
                    viewModel.closeTransactionEditor()
                    viewModel.openCsvImportSheet()
                },
                showMhaOption = state.mhaEnabled
            )
        }

        if (!isTwoPane && state.showSplitSheet && state.inspectingTransaction != null) {
            SplitTransactionSheet(
                transaction = state.inspectingTransaction!!,
                categories = state.categories,
                onSplitConfirmed = { parentId, splits ->
                    viewModel.splitTransaction(parentId, splits)
                },
                onDismiss = { viewModel.closeSplitSheet() }
            )
        }
    }

    if (state.showCsvImportSheet) {
        CsvImportSheet(
            controller = viewModel.csvImport,
            accounts = state.accounts,
            categories = state.categories,
            existingTransactions = state.transactions,
            onImportPreview = { fileName, preview, fallbackAcctId, includeRules ->
                viewModel.importCsvPreview(fileName, preview, fallbackAcctId, includeRules)
            },
            isImporting = state.isImportingCsv,
            externalError = state.csvImportError,
            importBatches = viewModel.getImportBatches(),
            onUndoBatch = { batchId -> viewModel.undoImportBatch(batchId) },
            onDismiss = { viewModel.closeCsvImportSheet() }
        )
    }

    if (state.showFilterSheet) {
        FilterBottomSheet(
            initialFilter = state.filterDraft,
            onApply = { draft -> viewModel.applyFilterDraft(draft) },
            onDismiss = { viewModel.closeFilterSheet() },
            initialSort = state.sortOption,
            onApplySort = { sort -> viewModel.setSortOption(sort) },
            accountNames = state.accounts.associate { it.id to it.name },
            categoryNames = state.categories.associate { it.id to it.labelWithEmoji }
        )
    }

    val categoryPickerTxn = state.categoryPickerTransaction
    if (categoryPickerTxn != null) {
        CategoryPickerSheet(
            transaction = categoryPickerTxn,
            categories = state.categories,
            onSaveCategory = { categoryId -> viewModel.quickSetCategory(categoryPickerTxn.id, categoryId) },
            onDismiss = { viewModel.closeCategoryPicker() }
        )
    }

    if (state.showCustomizeActionsSheet) {
        TransactionActionsCustomizeSheet(
            pinnedIds = state.transactionPinnedActions,
            orderIds = state.transactionActionOrder,
            mhaEnabled = state.mhaEnabled,
            onSave = { pinned, ordered -> viewModel.saveTransactionQuickActions(pinned, ordered) },
            onDismiss = { viewModel.closeCustomizeActionsSheet() }
        )
    }

    val logoFinderTxn = state.logoFinderTransaction
    if (logoFinderTxn != null) {
        val scopeContext = remember(logoFinderTxn, state.accounts, state.transactions) {
            app.overbay.orbit.data.model.MerchantLogoResolver.buildScopeSelectorContext(
                transaction = logoFinderTxn,
                accounts = state.accounts,
                transactions = state.transactions
            )
        }
        MerchantLogoFinderDialog(
            transaction = logoFinderTxn,
            scopeContext = scopeContext,
            onSearchBrands = { query -> viewModel.searchMerchantLogos(logoFinderTxn.id, query) },
            onSaveLogoUrl = { url, scope -> viewModel.saveMerchantLogoOverride(logoFinderTxn.id, url, scope) },
            onUseCategoryIcon = { scope -> viewModel.useCategoryIconSuspend(logoFinderTxn.id, scope) },
            onDismiss = { viewModel.closeLogoFinder() }
        )
    }

    val ruleDraftTxn = state.ruleDraftTransaction
    if (ruleDraftTxn != null) {
        val draftRule = remember(ruleDraftTxn.id, state.nextRulePriority) {
            RuleDraftDefaults.makeRuleDraftFromTransaction(
                transaction = ruleDraftTxn,
                nextPriority = state.nextRulePriority
            )
        }
        RuleEditorSheet(
            rule = draftRule,
            categories = state.categories,
            accounts = state.accounts,
            sourceTransaction = ruleDraftTxn,
            onSave = { savedRule -> viewModel.saveRuleFromTransaction(savedRule) },
            onPreviewCount = { conditions -> viewModel.previewRuleMatchCount(conditions) },
            onPreviewMatches = { conditions -> viewModel.previewRuleMatches(conditions) },
            onDismiss = { viewModel.closeCreateRuleModal() }
        )
    }

    if (state.showBatchDeleteConfirm) {
        OrbitConfirmationDialog(
            title = "Delete ${state.selectedCount} Transactions?",
            message = "Are you sure you want to delete these transactions? This action cannot be undone.",
            confirmText = "Delete",
            isDestructive = true,
            onConfirm = {
                viewModel.batchDelete()
                viewModel.setShowBatchDeleteConfirm(false)
            },
            onDismiss = { viewModel.setShowBatchDeleteConfirm(false) }
        )
    }

    if (state.singleDeleteConfirmId != null) {
        val deleteId = state.singleDeleteConfirmId!!
        OrbitConfirmationDialog(
            title = "Delete Transaction?",
            message = "Are you sure you want to permanently delete this transaction?",
            confirmText = "Delete",
            isDestructive = true,
            onConfirm = {
                viewModel.deleteTransaction(deleteId)
                viewModel.setSingleDeleteConfirmId(null)
            },
            onDismiss = { viewModel.setSingleDeleteConfirmId(null) }
        )
    }

    val pendingReset = state.pendingResetConfirm
    if (pendingReset != null) {
        val fieldLabel = pendingReset.fieldLabel
        OrbitConfirmationDialog(
            title = if (fieldLabel != null) "Reset $fieldLabel?" else "Restore Original Transaction?",
            message = if (fieldLabel != null) {
                "Revert $fieldLabel back to its original value?"
            } else {
                "Revert all manual edits on this transaction back to the original imported values?"
            },
            confirmText = if (fieldLabel != null) "Reset" else "Restore All",
            onConfirm = {
                haptics.confirm()
                viewModel.confirmPendingReset()
            },
            onDismiss = { viewModel.dismissPendingReset() }
        )
    }
}
