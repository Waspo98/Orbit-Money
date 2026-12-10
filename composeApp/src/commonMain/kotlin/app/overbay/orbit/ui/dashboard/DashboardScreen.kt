package app.overbay.orbit.ui.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.overbay.orbit.ui.components.heroScrollHost
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.domain.RuleMatcherEngine
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.ui.components.CanopyIconButton
import app.overbay.orbit.ui.components.CanopySettingsButton
import app.overbay.orbit.ui.components.HeroScrollState
import app.overbay.orbit.ui.components.MorphingPageHero
import app.overbay.orbit.ui.components.OrbitAlertDialog
import app.overbay.orbit.ui.components.OrbitConfirmationDialog
import app.overbay.orbit.ui.components.OrbitIcons
import app.overbay.orbit.ui.components.orbitFadeContentTransform
import app.overbay.orbit.ui.components.rememberHeroScrollState
import app.overbay.orbit.ui.components.rememberOrbitLazyListState
import app.overbay.orbit.ui.dashboard.cards.EmptyWorkspaceSetupCard
import app.overbay.orbit.ui.dashboard.dialogs.DashboardCustomizeSheet
import app.overbay.orbit.ui.dashboard.dialogs.TransactionReviewSheet
import app.overbay.orbit.ui.rules.RuleDraftDefaults
import app.overbay.orbit.ui.rules.sheets.RuleEditorSheet
import app.overbay.orbit.ui.settings.SettingsSection
import app.overbay.orbit.ui.transactions.components.TransactionsSearchBar
import app.overbay.orbit.ui.transactions.sheets.CategoryPickerSheet
import app.overbay.orbit.util.LocalDevicePosture

/**
 * Editorial Orbit Money Dashboard screen supporting all 15 customizable cards.
 * Root Dashboard screen composable.
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigate: (OrbitNavKey) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberOrbitLazyListState(),
    heroScrollState: HeroScrollState = rememberHeroScrollState()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    DashboardScreen(
        uiState = uiState,
        onAction = viewModel::onAction,
        onNavigate = onNavigate,
        modifier = modifier,
        listState = listState,
        heroScrollState = heroScrollState
    )
}

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onAction: (DashboardAction) -> Unit,
    onNavigate: (OrbitNavKey) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberOrbitLazyListState(),
    heroScrollState: HeroScrollState = rememberHeroScrollState()
) {
    val posture = LocalDevicePosture.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .heroScrollHost(heroScrollState)
        ) {
            // Edge-to-edge curved green canopy hero with 2-axis morphing summary & controls bar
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
                        onClick = { onAction(DashboardAction.OpenCustomizeSheet) },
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
                val gridRows = remember(visibleConfigs, posture.supportsTwoPane) {
                    if (posture.supportsTwoPane) buildDashboardGridRows(visibleConfigs) else emptyList()
                }
                val horizontalPadding = if (posture.supportsTwoPane) 20.dp else 16.dp

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .widthIn(max = 1440.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = horizontalPadding,
                            end = horizontalPadding,
                            top = 14.dp,
                            bottom = 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (uiState.isEmptyWorkspace) {
                            item(key = "empty_workspace_setup") {
                                EmptyWorkspaceSetupCard(
                                    onRunSetupGuide = {
                                        onNavigate(OrbitNavKey.Onboarding(isReplay = true))
                                    },
                                    onImportCsv = {
                                        onNavigate(OrbitNavKey.Transactions())
                                    },
                                    onConnectSimpleFin = {
                                        onNavigate(OrbitNavKey.Settings(SettingsSection.BANK_FEEDS))
                                    },
                                    onAddManualAccount = {
                                        onNavigate(OrbitNavKey.Accounts())
                                    },
                                    onDismiss = {
                                        onAction(DashboardAction.DismissEmptyWorkspaceCard)
                                    },
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = OrbitSprings.FloatEffectsDefault,
                                        placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                                        fadeOutSpec = OrbitSprings.FloatEffectsFast
                                    )
                                )
                            }
                        }

                        if (posture.supportsTwoPane) {
                            items(
                                items = gridRows,
                                key = { row -> "${row.leftCard.name}_${row.rightCard?.name ?: "single"}" },
                                contentType = { row ->
                                    if (row.isFullSpan) "full_${row.leftCard.name}"
                                    else "pair_${row.leftCard.name}_${row.rightCard?.name ?: "none"}"
                                }
                            ) { row ->
                                val itemMod = Modifier.animateItem(
                                    fadeInSpec = OrbitSprings.FloatEffectsDefault,
                                    placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                                    fadeOutSpec = OrbitSprings.FloatEffectsFast
                                )
                                if (row.isFullSpan) {
                                    DashboardCardItem(row.leftCard, uiState, onAction, onNavigate, modifier = itemMod)
                                } else {
                                    Row(
                                        modifier = itemMod.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Box(modifier = Modifier.weight(1f)) {
                                            DashboardCardItem(
                                                cardType = row.leftCard,
                                                uiState = uiState,
                                                onAction = onAction,
                                                onNavigate = onNavigate
                                            )
                                        }
                                        if (row.rightCard != null) {
                                            Box(modifier = Modifier.weight(1f)) {
                                                DashboardCardItem(
                                                    cardType = row.rightCard,
                                                    uiState = uiState,
                                                    onAction = onAction,
                                                    onNavigate = onNavigate
                                                )
                                            }
                                        } else {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        } else {
                            items(
                                items = visibleConfigs,
                                key = { config -> config.type.name },
                                contentType = { config -> config.type }
                            ) { config ->
                                DashboardCardItem(
                                    cardType = config.type,
                                    uiState = uiState,
                                    onAction = onAction,
                                    onNavigate = onNavigate,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = OrbitSprings.FloatEffectsDefault,
                                        placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                                        fadeOutSpec = OrbitSprings.FloatEffectsFast
                                    )
                                )
                            }
                        }
                    }
                }
            }
            }
        }

        // Customization Bottom Sheet
        if (uiState.customization.isCustomizing) {
            val customizableCards = remember(uiState.customization.cardConfigs, uiState.mhaEnabled) {
                uiState.customization.cardConfigs.filter {
                    it.type != DashboardCardType.MHA_SUMMARY || uiState.mhaEnabled
                }
            }
            DashboardCustomizeSheet(
                cards = customizableCards,
                onAction = onAction,
                onDismiss = { onAction(DashboardAction.CloseCustomizeSheet) }
            )
        }

        if (uiState.isReviewModalOpen) {
            TransactionReviewSheet(state = uiState.categorizeReview, onAction = onAction)
        }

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
}

private data class ConfirmCopy(
    val title: String,
    val message: String,
    val confirmText: String,
    val isDestructive: Boolean
)
