package app.overbay.orbit.ui.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.domain.RuleMatcherEngine
import app.overbay.orbit.ui.components.CanopyIconButton
import app.overbay.orbit.ui.components.CanopySettingsButton
import app.overbay.orbit.ui.components.HeroScrollState
import app.overbay.orbit.ui.components.LocalFloatingBottomDockInset
import app.overbay.orbit.ui.components.MorphingPageHero
import app.overbay.orbit.ui.components.OrbitAlertDialog
import app.overbay.orbit.ui.components.OrbitConfirmationDialog
import app.overbay.orbit.ui.components.OrbitIcons
import app.overbay.orbit.ui.components.OrbitMorphingSplitLayout
import app.overbay.orbit.ui.components.heroScrollHost
import app.overbay.orbit.ui.components.orbitFadeContentTransform
import app.overbay.orbit.ui.components.orbitTopSystemBarPadding
import app.overbay.orbit.ui.components.rememberHeroScrollState
import app.overbay.orbit.ui.components.rememberOrbitStaggeredGridState
import app.overbay.orbit.ui.dashboard.dialogs.DashboardCustomizePane
import app.overbay.orbit.ui.dashboard.dialogs.DashboardCustomizeSheet
import app.overbay.orbit.ui.dashboard.dialogs.TransactionReviewPaneContent
import app.overbay.orbit.ui.dashboard.dialogs.TransactionReviewSheet
import app.overbay.orbit.ui.rules.RuleDraftDefaults
import app.overbay.orbit.ui.rules.sheets.RuleEditorSheet
import app.overbay.orbit.ui.transactions.components.TransactionsSearchBar
import app.overbay.orbit.ui.transactions.sheets.CategoryPickerSheet
import app.overbay.orbit.util.BackHandler
import app.overbay.orbit.util.LocalDevicePosture

private enum class DashboardSidePane {
    NONE,
    REVIEW,
    CUSTOMIZE
}

/**
 * Editorial Orbit Money Dashboard screen supporting all 15 customizable cards.
 * Root Dashboard screen composable.
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigate: (OrbitNavKey) -> Unit,
    modifier: Modifier = Modifier,
    heroScrollState: HeroScrollState = rememberHeroScrollState()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    DashboardScreen(
        uiState = uiState,
        onAction = viewModel::onAction,
        onNavigate = onNavigate,
        modifier = modifier,
        heroScrollState = heroScrollState
    )
}

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onAction: (DashboardAction) -> Unit,
    onNavigate: (OrbitNavKey) -> Unit,
    modifier: Modifier = Modifier,
    heroScrollState: HeroScrollState = rememberHeroScrollState(),
    gridState: LazyStaggeredGridState = rememberOrbitStaggeredGridState("dashboard_masonry")
) {
    val posture = LocalDevicePosture.current
    val isTabletopReview = posture.isTabletop && uiState.isReviewModalOpen
    val activeSidePane = when {
        !posture.supportsTwoPane || isTabletopReview -> DashboardSidePane.NONE
        uiState.isReviewModalOpen -> DashboardSidePane.REVIEW
        uiState.customization.isCustomizing -> DashboardSidePane.CUSTOMIZE
        else -> DashboardSidePane.NONE
    }
    val customizableCards = remember(uiState.customization.cardConfigs, uiState.mhaEnabled) {
        uiState.customization.cardConfigs.filter {
            it.type != DashboardCardType.MHA_SUMMARY || uiState.mhaEnabled
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (isTabletopReview) {
            val dockInset = LocalFloatingBottomDockInset.current
            BackHandler(enabled = true) {
                onAction(DashboardAction.CloseCategorizeReview)
            }
            TransactionReviewPaneContent(
                state = uiState.categorizeReview,
                onAction = onAction,
                onClose = { onAction(DashboardAction.CloseCategorizeReview) },
                isTabletop = true,
                modifier = Modifier
                    .fillMaxSize()
                    .orbitTopSystemBarPadding()
                    .padding(bottom = dockInset)
            )
            return@Box
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .heroScrollHost(heroScrollState)
        ) {
            MorphingPageHero(
                kicker = "FINANCIAL ORBIT",
                title = "Dashboard",
                subtitle = "${uiState.dateLabel} · ${uiState.greeting}",
                scrollState = heroScrollState,
                canopyBar = { _, isCompact, barHeight ->
                    TransactionsSearchBar(
                        searchQuery = "",
                        onSearchQueryChange = {},
                        isSearchActive = false,
                        onSearchActiveChange = { active ->
                            if (active) onNavigate(OrbitNavKey.Transactions(openSearch = true))
                        },
                        isCompact = isCompact,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )

                    CanopyIconButton(
                        icon = OrbitIcons.ViewSliders,
                        contentDescription = "Customize Dashboard",
                        onClick = {
                            if (uiState.isReviewModalOpen) {
                                onAction(DashboardAction.CloseCategorizeReview)
                            }
                            onAction(DashboardAction.OpenCustomizeSheet)
                        },
                        buttonSize = barHeight,
                        isActive = uiState.customization.isCustomizing
                    )

                    CanopySettingsButton(
                        buttonSize = barHeight,
                        onClick = { onNavigate(OrbitNavKey.Settings()) }
                    )
                }
            )

            AnimatedContent(
                targetState = uiState.isLoading,
                transitionSpec = { orbitFadeContentTransform() },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "dashboardLoadingState"
            ) { isLoading ->
                if (isLoading) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                } else {
                    val visibleConfigs = remember(
                        uiState.customization.cardConfigs,
                        uiState.visibleCards,
                        uiState.mhaEnabled
                    ) {
                        uiState.customization.cardConfigs
                            .ifEmpty {
                                uiState.visibleCards.mapIndexed { idx, type ->
                                    DashboardCardConfigItem(
                                        type = type,
                                        title = type.defaultTitle,
                                        description = type.defaultDescription,
                                        isVisible = true,
                                        sortOrder = idx,
                                        wideSpan = type.defaultWideSpan
                                    )
                                }
                            }
                            .filter { config ->
                                config.isVisible && (if (config.type == DashboardCardType.MHA_SUMMARY) uiState.mhaEnabled else true)
                            }
                    }

                    val masonryFeed: @Composable () -> Unit = {
                        DashboardMasonryFeed(
                            visibleConfigs = visibleConfigs,
                            uiState = uiState,
                            gridState = gridState,
                            isSidePaneOpen = activeSidePane != DashboardSidePane.NONE,
                            onAction = onAction,
                            onNavigate = onNavigate
                        )
                    }

                    if (posture.supportsTwoPane) {
                        OrbitMorphingSplitLayout(
                            isDetailOpen = activeSidePane != DashboardSidePane.NONE,
                            onDismissDetail = {
                                when (activeSidePane) {
                                    DashboardSidePane.REVIEW -> onAction(DashboardAction.CloseCategorizeReview)
                                    DashboardSidePane.CUSTOMIZE -> onAction(DashboardAction.CloseCustomizeSheet)
                                    DashboardSidePane.NONE -> Unit
                                }
                            },
                            masterContent = masonryFeed,
                            detailContent = {
                                when (activeSidePane) {
                                    DashboardSidePane.REVIEW -> TransactionReviewPaneContent(
                                        state = uiState.categorizeReview,
                                        onAction = onAction,
                                        onClose = { onAction(DashboardAction.CloseCategorizeReview) }
                                    )
                                    DashboardSidePane.CUSTOMIZE -> DashboardCustomizePane(
                                        cards = customizableCards,
                                        onAction = onAction,
                                        onDismiss = { onAction(DashboardAction.CloseCustomizeSheet) }
                                    )
                                    DashboardSidePane.NONE -> Unit
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        masonryFeed()
                    }
                }
            }
        }

        // Compact-phone modal sheets (on unfolded/tablet screens these open in the right split pane)
        if (!posture.supportsTwoPane && uiState.customization.isCustomizing) {
            DashboardCustomizeSheet(
                cards = customizableCards,
                onAction = onAction,
                onDismiss = { onAction(DashboardAction.CloseCustomizeSheet) }
            )
        }

        if (!posture.supportsTwoPane && uiState.isReviewModalOpen) {
            TransactionReviewSheet(state = uiState.categorizeReview, onAction = onAction)
        }

        DashboardRecentTransactionDialogs(uiState = uiState, onAction = onAction)
    }
}

@Composable
private fun DashboardRecentTransactionDialogs(
    uiState: DashboardUiState,
    onAction: (DashboardAction) -> Unit
) {
    uiState.recentTransactions.categoryPickerTransaction?.let { pickerTxn ->
        CategoryPickerSheet(
            transaction = pickerTxn,
            categories = uiState.availableCategories,
            onSaveCategory = { categoryId ->
                onAction(DashboardAction.SetRecentTransactionCategory(pickerTxn.id, categoryId))
            },
            onDismiss = { onAction(DashboardAction.CloseRecentCategoryPicker) }
        )
    }

    uiState.recentTransactions.ruleDraftTransaction?.let { ruleDraftTxn ->
        val draftRule = remember(ruleDraftTxn.id, uiState.recentTransactions.nextRulePriority) {
            RuleDraftDefaults.makeRuleDraftFromTransaction(
                transaction = ruleDraftTxn,
                nextPriority = uiState.recentTransactions.nextRulePriority
            )
        }
        RuleEditorSheet(
            rule = draftRule,
            categories = uiState.availableCategories,
            accounts = uiState.recentTransactions.ruleAccounts,
            sourceTransaction = ruleDraftTxn,
            onSave = { savedRule -> onAction(DashboardAction.SaveRecentRule(savedRule)) },
            onPreviewCount = { conditions ->
                if (conditions.isEmpty()) 0
                else RuleMatcherEngine.countMatches(uiState.recentTransactions.ruleTransactions, conditions)
            },
            onPreviewMatches = { conditions ->
                RuleMatcherEngine.matchingTransactions(uiState.recentTransactions.ruleTransactions, conditions)
            },
            onDismiss = { onAction(DashboardAction.CloseRecentRuleCreator) }
        )
    }

    uiState.recentTransactions.pendingConfirm?.let { pending ->
        val (title, message, confirmText, isDestructive) = when (pending.kind) {
            RecentTransactionConfirmKind.DELETE -> ConfirmCopy(
                title = "Delete Transaction?",
                message = "Permanently delete \"${pending.merchant}\"? This cannot be undone.",
                confirmText = "Delete",
                isDestructive = true
            )
            RecentTransactionConfirmKind.RESET_EDITS -> ConfirmCopy(
                title = "Reset Edits?",
                message = "Restore \"${pending.merchant}\" to its original bank statement values?",
                confirmText = "Reset",
                isDestructive = false
            )
            RecentTransactionConfirmKind.MARK_RECURRING -> ConfirmCopy(
                title = "Mark as Recurring?",
                message = "Create a recurring upcoming item from \"${pending.merchant}\"?",
                confirmText = "Add to Upcoming",
                isDestructive = false
            )
        }
        OrbitConfirmationDialog(
            title = title,
            message = message,
            confirmText = confirmText,
            isDestructive = isDestructive,
            onConfirm = { onAction(DashboardAction.ConfirmRecentTransactionAction) },
            onDismiss = { onAction(DashboardAction.DismissRecentTransactionConfirm) }
        )
    }

    uiState.recentTransactions.actionErrorMessage?.let { errorMsg ->
        OrbitAlertDialog(
            title = "Action Failed",
            message = errorMsg,
            onDismiss = { onAction(DashboardAction.DismissRecentTransactionError) }
        )
    }
}

private data class ConfirmCopy(
    val title: String,
    val message: String,
    val confirmText: String,
    val isDestructive: Boolean
)
