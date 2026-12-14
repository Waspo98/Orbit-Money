package app.overbay.orbit.ui.budgets

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.overbay.orbit.ui.components.heroScrollHost
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.data.model.CategorySortOption
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.ui.budgets.components.BudgetDetailInspectorPane
import app.overbay.orbit.ui.budgets.components.BudgetSummaryHeroCard
import app.overbay.orbit.ui.budgets.components.SpendingMixPanel
import app.overbay.orbit.ui.budgets.components.budgetCategoryGroupItems
import app.overbay.orbit.ui.budgets.dialogs.AddBudgetCategorySheet
import app.overbay.orbit.ui.budgets.dialogs.BudgetAmountEditorSheet
import app.overbay.orbit.ui.components.CanopyMenuAction
import app.overbay.orbit.ui.components.CanopyMoreMenuButton
import app.overbay.orbit.ui.components.CanopySettingsButton
import app.overbay.orbit.ui.components.MorphingPageHero
import app.overbay.orbit.ui.components.orbitFadeContentTransform
import app.overbay.orbit.ui.components.OrbitFloatingActionButton
import app.overbay.orbit.ui.components.OrbitIcons
import app.overbay.orbit.ui.components.OrbitMorphingSplitLayout
import app.overbay.orbit.ui.components.PeriodNavigatorPill
import app.overbay.orbit.ui.components.rememberHeroScrollState
import app.overbay.orbit.ui.components.rememberOrbitLazyListState
import app.overbay.orbit.util.LocalDevicePosture
import kotlinx.coroutines.launch

/**
 * Editorial Budgets screen featuring flat emerald canopy hero with period navigation & active month selector,
 * 2x2 snapshot metrics panel, notable actionable insights panel, spending mix strip, inline expandable category rows,
 * morphing dual-screen inspector pane, and scroll-reactive FAB.
 * Root Budgets screen composable.
 */
@Composable
fun BudgetsScreen(
    viewModel: BudgetsViewModel,
    onNavigate: (OrbitNavKey) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val posture = LocalDevicePosture.current
    val heroScrollState = rememberHeroScrollState()
    val isTwoPane = posture.supportsTwoPane
    val isDetailOpen = isTwoPane && (state.inspectingItem != null || state.showEditorSheet)

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            floatingActionButton = {
                if (!state.isLoading) {
                    OrbitFloatingActionButton(
                        visible = heroScrollState.isFabVisible,
                        onClick = { viewModel.openAddBudget() },
                        contentDescription = "Add Budget"
                    )
                }
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .heroScrollHost(heroScrollState)
            ) {
                var monthMenuExpanded by remember { mutableStateOf(false) }

                MorphingPageHero(
                    kicker = "BUDGET PLANNING",
                    title = "Budgets",
                    subtitle = "${state.monthLabel} · ${state.daysRemaining} days left",
                    scrollState = heroScrollState,
                    canopyBar = { _, isCompact, barHeight ->
                        val shortMonth = if (state.monthLabel.length > 8) {
                            state.monthLabel.take(3) + " " + state.selectedMonth.take(4)
                        } else {
                            state.monthLabel
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            PeriodNavigatorPill(
                                label = state.monthLabel,
                                compactLabel = shortMonth,
                                isCompact = isCompact,
                                onPrevious = { viewModel.onPreviousMonth() },
                                onNext = { viewModel.onNextMonth() },
                                canGoNext = state.canGoNextMonth,
                                onClickLabel = { monthMenuExpanded = true },
                                modifier = Modifier.fillMaxSize()
                            )

                            if (monthMenuExpanded) {
                                DropdownMenu(
                                    expanded = true,
                                    onDismissRequest = { monthMenuExpanded = false }
                                ) {
                                    state.activeMonths.forEach { m ->
                                        val isSelected = m == state.selectedMonth
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = LocalDateUtils.formatMonthLabel(m),
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                )
                                            },
                                            trailingIcon = if (isSelected) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                viewModel.jumpToMonth(m)
                                                monthMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        val sortOptions = listOf(
                            CategorySortOption.OVER_BUDGET_FIRST to "Over Budget First",
                            CategorySortOption.LEAST_ROOM_LEFT to "Least Room Left",
                            CategorySortOption.MOST_SPENT to "Most Spent",
                            CategorySortOption.NAME_A_TO_Z to "Name A-Z"
                        )
                        CanopyMoreMenuButton(
                            buttonSize = barHeight,
                            icon = OrbitIcons.Filter,
                            contentDescription = "Filter & Sort Budgets",
                            isActive = state.sortOption != CategorySortOption.OVER_BUDGET_FIRST,
                            actions = sortOptions.map { (option, label) ->
                                CanopyMenuAction(
                                    label = label,
                                    isChecked = state.sortOption == option,
                                    onClick = { viewModel.setSortOption(option) }
                                )
                            }
                        )

                        CanopySettingsButton(
                            buttonSize = barHeight,
                            onClick = { onNavigate(OrbitNavKey.Settings()) }
                        )
                    }
                )

                AnimatedContent(
                    targetState = state.isLoading,
                    transitionSpec = { orbitFadeContentTransform() },
                    modifier = Modifier.fillMaxSize(),
                    label = "budgetsLoadingState"
                ) { isLoading ->
                    if (isLoading) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        val startPad = if (isTwoPane) 20.dp else 16.dp
                        val endPad = if (isTwoPane) 0.dp else 16.dp

                        val listState = rememberOrbitLazyListState()
                        val coroutineScope = rememberCoroutineScope()

                        val openCategoryTransactions: (Long) -> Unit = { categoryId ->
                            val (y, m) = LocalDateUtils.parseYearMonth(state.selectedMonth) ?: Pair(2026, 1)
                            val days = LocalDateUtils.daysInMonth(y, m)
                            val start = "${state.selectedMonth}-01"
                            val end = "${state.selectedMonth}-${days.toString().padStart(2, '0')}"
                            if (categoryId <= 0L) {
                                onNavigate(OrbitNavKey.Transactions(uncategorizedOnly = true, startDate = start, endDate = end))
                            } else {
                                onNavigate(OrbitNavKey.Transactions(categoryId = categoryId, startDate = start, endDate = end))
                            }
                        }

                        val masterList: @Composable () -> Unit = {
                            val allActive = remember(state.budgetedItems, state.unbudgetedItems) {
                                (state.budgetedItems + state.unbudgetedItems).filter { it.spentCents > 0L }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = startPad, end = endPad, top = 12.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                item(key = "budget_summary_hero", contentType = "summary_hero") {
                                    BudgetSummaryHeroCard(
                                        overview = state.overview,
                                        monthLabel = state.monthLabel,
                                        daysRemaining = state.daysRemaining,
                                        monthProgressFraction = state.monthProgressFraction,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    )
                                }

                                budgetCategoryGroupItems(
                                    budgeted = state.budgetedItems,
                                    unbudgeted = state.unbudgetedItems,
                                    inactive = state.inactiveItems,
                                    expandedCategoryId = state.expandedCategoryId,
                                    categoryTransactions = state.categoryTransactions,
                                    showUnbudgeted = state.showUnbudgeted,
                                    showInactive = state.showInactive,
                                    onToggleUnbudgeted = { viewModel.toggleShowUnbudgeted() },
                                    onToggleInactive = { viewModel.toggleShowInactive() },
                                    onToggleExpand = { viewModel.toggleExpandCategory(it) },
                                    onEditBudget = { viewModel.openBudgetEditor(it) },
                                    onDeleteBudget = { viewModel.deleteBudget(it) },
                                    onViewTransactions = openCategoryTransactions,
                                    monthProgressFraction = state.monthProgressFraction,
                                    isWideScreen = isTwoPane
                                )

                                if (allActive.isNotEmpty()) {
                                    item(key = "budget_spending_mix", contentType = "spending_mix") {
                                        SpendingMixPanel(
                                            items = allActive,
                                            merchants = state.topMerchants,
                                            mode = state.spendingMixMode,
                                            selectedKey = state.selectedSpendingMixKey,
                                            onSelectMode = { viewModel.setSpendingMixMode(it) },
                                            onToggleSlice = { viewModel.toggleSpendingMixKey(it) },
                                            onClearSelection = { viewModel.clearSpendingMixSelection() },
                                            onInspectCategory = { categoryId ->
                                                viewModel.inspectCategoryFromMix(categoryId)
                                                if (!isTwoPane) {
                                                    val isBudgeted = state.budgetedItems.any { it.category.id == categoryId }
                                                    val targetIndex = when {
                                                        isBudgeted -> 1
                                                        state.budgetedItems.isNotEmpty() -> 2
                                                        else -> 1
                                                    }
                                                    coroutineScope.launch {
                                                        listState.animateScrollToItem(targetIndex)
                                                    }
                                                }
                                            },
                                            onEditBudget = { viewModel.openBudgetEditor(it) },
                                            onViewTransactions = openCategoryTransactions,
                                            modifier = Modifier
                                                .padding(top = 4.dp)
                                                .animateItem(
                                                    fadeInSpec = OrbitSprings.FloatEffectsDefault,
                                                    placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                                                    fadeOutSpec = OrbitSprings.FloatEffectsFast
                                                )
                                        )
                                    }
                                }
                            }
                        }

                        if (isTwoPane) {
                            OrbitMorphingSplitLayout(
                                isDetailOpen = isDetailOpen,
                                onDismissDetail = { viewModel.dismissInspectorPane() },
                                masterContent = masterList,
                                detailContent = {
                                    BudgetDetailInspectorPane(
                                        state = state,
                                        viewModel = viewModel,
                                        onNavigate = onNavigate,
                                        onClosePane = { viewModel.dismissInspectorPane() }
                                    )
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            masterList()
                        }
                    }
                }
            }
        }

        // Compact Phone Modal Editor Sheet
        val editingItem = state.editingItem
        if (!isTwoPane && state.showEditorSheet && editingItem != null) {
            val avgSpend = viewModel.calculate3MonthAverageSpend(editingItem.category.id)
            BudgetAmountEditorSheet(
                item = editingItem,
                threeMonthAvgCents = avgSpend,
                onSave = { categoryId, amountCents, rollover ->
                    viewModel.saveBudget(categoryId, amountCents, rollover)
                },
                onDelete = { budgetId ->
                    viewModel.deleteBudget(budgetId)
                },
                onDismiss = { viewModel.closeBudgetEditor() }
            )
        }

        // Add Category Budget Modal Sheet
        if (state.showAddCategorySheet) {
            val availableCategories = (state.unbudgetedItems + state.inactiveItems)
                .map { it.category }
                .filter { it.id > 0L }
            AddBudgetCategorySheet(
                availableCategories = availableCategories,
                initialCategoryId = state.initialAddCategoryId,
                threeMonthAvgProvider = { viewModel.calculate3MonthAverageSpend(it) },
                onSave = { categoryId, amountCents, rollover ->
                    viewModel.saveBudget(categoryId, amountCents, rollover)
                },
                onDismiss = { viewModel.closeAddBudgetPicker() }
            )
        }
    }
}
