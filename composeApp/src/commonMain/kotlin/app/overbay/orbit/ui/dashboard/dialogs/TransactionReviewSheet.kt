package app.overbay.orbit.ui.dashboard.dialogs

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.domain.RuleMatcherEngine
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.components.LocalOrbitSheetDismiss
import app.overbay.orbit.ui.components.OrbitConfirmationDialog
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.components.OrbitSheetHeader
import app.overbay.orbit.ui.dashboard.CategorizeReviewState
import app.overbay.orbit.ui.dashboard.DashboardAction
import app.overbay.orbit.ui.rules.sheets.RuleEditorSheet
import app.overbay.orbit.ui.transactions.sheets.TransactionEditorSheet

private val ReviewStageScaleInSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioLowBouncy,
    stiffness = 650f
)

/**
 * Interactive "Categorize Recent Transactions" modal sheet matching `TransactionReviewModal` on `main`.
 */
@Composable
fun TransactionReviewSheet(
    state: CategorizeReviewState,
    onAction: (DashboardAction) -> Unit,
    onPreviewRuleMatches: (List<RuleCondition>) -> Int = { conditions ->
        RuleMatcherEngine.countMatches(state.allTransactions, conditions)
    },
    modifier: Modifier = Modifier
) {
    val colors = OrbitTheme.colors
    val currentTxn = state.currentTxn
    val categoryById = remember(state.categories) { state.categories.associateBy { it.id } }

    OrbitModalSheet(
        onDismissRequest = { onAction(DashboardAction.CloseCategorizeReview) },
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        val sheetDismiss = LocalOrbitSheetDismiss.current
        val closeSheet: () -> Unit = {
            val dismissAction = { onAction(DashboardAction.CloseCategorizeReview) }
            sheetDismiss?.invoke(dismissAction) ?: dismissAction()
        }
        val reviewStage = resolveReviewSheetStage(state)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            OrbitSheetHeader(
                title = reviewStage.headerTitle,
                onDismiss = { onAction(DashboardAction.CloseCategorizeReview) }
            )

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = colors.cardBorder)
            Spacer(modifier = Modifier.height(14.dp))

            AnimatedContent(
                targetState = reviewStage,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                transitionSpec = {
                    (fadeIn(OrbitSprings.FloatEffectsFast) + scaleIn(
                        animationSpec = ReviewStageScaleInSpring,
                        initialScale = 0.95f
                    ) togetherWith fadeOut(OrbitSprings.FloatEffectsFast)).using(
                        SizeTransform(clip = false) { _, _ -> OrbitSprings.IntSizeAccordionFast }
                    )
                },
                label = "ReviewSheetStageTransition"
            ) { stage ->
                val stageScrollModifier = if (stage == ReviewSheetStage.CATEGORY_PICKER) {
                    Modifier
                } else {
                    Modifier.verticalScroll(rememberScrollState())
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(stageScrollModifier)
                ) {
                    when (stage) {
                        ReviewSheetStage.ALL_DONE -> ReviewEmptyStateContent(
                            badgeText = "!",
                            title = "PHEW all transactions are categorized for now.",
                            subtitle = "Want to go through more transactions just for fun, ya sicko?",
                            primaryButtonText = "Yes I Need The Dopamine",
                            secondaryButtonText = "No Thanks, I Have Self-Control",
                            onPrimaryClick = { onAction(DashboardAction.StartFunReviewMode) },
                            onSecondaryClick = closeSheet
                        )

                        ReviewSheetStage.BATCH_COMPLETE -> ReviewEmptyStateContent(
                            badgeText = "10",
                            title = "Ten down.",
                            subtitle = "Want another stack, or are we calling that a responsible little victory?",
                            primaryButtonText = "View More Transactions",
                            secondaryButtonText = "Done For Now",
                            onPrimaryClick = { onAction(DashboardAction.LoadMoreReviewTransactions) },
                            onSecondaryClick = closeSheet
                        )

                        ReviewSheetStage.CATEGORY_PICKER -> if (currentTxn != null) {
                            CategoryReviewPickerContent(
                                txn = currentTxn,
                                categories = state.categories,
                                onChooseCategory = { catId -> onAction(DashboardAction.RequestConfirmReviewCategory(catId)) },
                                onBack = { onAction(DashboardAction.CloseReviewCategoryPicker) }
                            )
                        }

                        ReviewSheetStage.SWIPE_STAGE -> if (currentTxn != null) {
                            val nextTxn = if (state.batchReviewed + 1 < 10) {
                                state.items.getOrNull(state.currentIndex + 1)
                            } else null
                            val hasThirdCard = state.batchReviewed + 2 < 10 &&
                                state.items.getOrNull(state.currentIndex + 2) != null
                            ReviewSwipeStage(
                                currentTxn = currentTxn,
                                nextTxn = nextTxn,
                                hasThirdCard = hasThirdCard,
                                currentIndex = state.currentIndex,
                                batchReviewed = state.batchReviewed,
                                category = currentTxn.categoryId?.let { categoryById[it] },
                                nextCategory = nextTxn?.categoryId?.let { categoryById[it] },
                                isStageActive = reviewStage == ReviewSheetStage.SWIPE_STAGE,
                                onAction = onAction
                            )
                        }
                    }
                }
            }
        }
    }

    val pendingCategoryId = state.pendingConfirmCategoryId
    if (pendingCategoryId != null && currentTxn != null) {
        val nextCategory = categoryById[pendingCategoryId]
        OrbitConfirmationDialog(
            title = "Confirm Category",
            message = "Change \"${currentTxn.merchant.ifBlank { "this transaction" }}\" to \"${nextCategory?.name ?: "this category"}\"?",
            confirmText = "Change Category",
            dismissText = "Keep Looking",
            onConfirm = { onAction(DashboardAction.ConfirmReviewCategory) },
            onDismiss = { onAction(DashboardAction.CancelConfirmReviewCategory) }
        )
    }

    val ruleTxn = state.ruleDraftTransaction
    if (ruleTxn != null) {
        RuleEditorSheet(
            rule = remember(ruleTxn, state.categories) { makeReviewRuleDraft(ruleTxn, state.categories) },
            categories = state.categories,
            accounts = state.accounts,
            onSave = { savedRule -> onAction(DashboardAction.SaveReviewRule(savedRule)) },
            onPreviewCount = onPreviewRuleMatches,
            onPreviewMatches = { conditions ->
                RuleMatcherEngine.matchingTransactions(state.allTransactions, conditions)
            },
            onDismiss = { onAction(DashboardAction.CloseReviewRuleCreator) },
            sourceTransaction = state.allTransactions.find { it.id == ruleTxn.id }
        )
    }

    var pendingDeleteId by remember { mutableStateOf<Long?>(null) }
    val editingTxn = state.editingTransaction
    if (editingTxn != null) {
        TransactionEditorSheet(
            transaction = editingTxn,
            categories = state.categories,
            accounts = state.accounts,
            onSave = { id, merchant, amount, date, catId, notes, isTrans, isIgn, mha, acctId ->
                onAction(
                    DashboardAction.SaveReviewTransactionEdit(
                        id = id,
                        merchant = merchant,
                        amountCents = amount,
                        date = date,
                        categoryId = catId,
                        notes = notes,
                        isTransfer = isTrans,
                        isIgnored = isIgn,
                        mhaEligible = mha,
                        accountId = acctId
                    )
                )
            },
            onResetToOriginal = { id -> onAction(DashboardAction.ResetReviewTransactionToOriginal(id)) },
            onDelete = { id -> pendingDeleteId = id },
            onDismiss = { onAction(DashboardAction.CloseReviewTransactionEditor) },
            onCreateRule = {
                onAction(DashboardAction.CloseReviewTransactionEditor)
                onAction(DashboardAction.OpenReviewRuleCreator)
            },
            showMhaOption = state.mhaEnabled
        )
    }

    pendingDeleteId?.let { deleteId ->
        OrbitConfirmationDialog(
            title = "Delete Transaction?",
            message = "Are you sure you want to permanently delete this transaction?",
            confirmText = "Delete",
            isDestructive = true,
            onConfirm = {
                pendingDeleteId = null
                onAction(DashboardAction.DeleteReviewTransaction(deleteId))
            },
            onDismiss = { pendingDeleteId = null }
        )
    }
}
