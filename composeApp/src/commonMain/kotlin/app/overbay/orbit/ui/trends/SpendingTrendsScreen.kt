package app.overbay.orbit.ui.trends

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.overbay.orbit.ui.components.heroScrollHost
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.ui.components.CanopySegmentedBar
import app.overbay.orbit.ui.components.CanopySettingsButton
import app.overbay.orbit.ui.components.EmptyStateCard
import app.overbay.orbit.ui.components.LocalFloatingBottomDockInset
import app.overbay.orbit.ui.components.MorphingPageHero
import app.overbay.orbit.ui.components.OrbitConfirmationDialog
import app.overbay.orbit.ui.components.OrbitTabletopSplitLayout
import app.overbay.orbit.ui.components.rememberHeroScrollState
import app.overbay.orbit.ui.components.rememberOrbitLazyListState
import app.overbay.orbit.ui.trends.components.CategoryBudgetEditorModal
import app.overbay.orbit.ui.trends.components.CategoryHistoryCard
import app.overbay.orbit.ui.trends.components.TopMerchantsCard
import app.overbay.orbit.ui.trends.components.TrendsChartSection
import app.overbay.orbit.util.DevicePosture
import app.overbay.orbit.util.LocalDevicePosture

@Composable
fun SpendingTrendsScreen(
    viewModel: SpendingTrendsViewModel,
    posture: DevicePosture = LocalDevicePosture.current,
    onNavigate: (OrbitNavKey) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val heroScrollState = rememberHeroScrollState()

    if (state.isLoading) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        return
    }

    val isTwoPane = posture.supportsTwoPane

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .heroScrollHost(heroScrollState)
            ) {
                MorphingPageHero(
                    kicker = "HISTORY",
                    title = "Spending Trends",
                    subtitle = "Spending patterns and category breakdown over time",
                    scrollState = heroScrollState,
                    canopyBar = { _, isCompact, barHeight ->
                        CanopySegmentedBar(
                            items = TrendsPeriod.entries,
                            selectedItem = state.selectedPeriod,
                            labelProvider = { it.label },
                            onSelect = { viewModel.setPeriod(it) },
                            isCompact = isCompact,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )

                        CanopySettingsButton(
                            buttonSize = barHeight,
                            onClick = { onNavigate(OrbitNavKey.Settings()) }
                        )
                    }
                )

                if (!state.hasData) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        EmptyStateCard(
                            title = "No Spending Trends Yet",
                            description = "Import or add transactions to see income, expenses, and category history over time.",
                            actionButtonText = "Go to Transactions",
                            onActionClick = { onNavigate(OrbitNavKey.Transactions()) }
                        )
                    }
                    return@Column
                }

                // Scrollable Charts and Details
                val dockInset = LocalFloatingBottomDockInset.current
                val listState = rememberOrbitLazyListState()
                if (posture.isTabletop) {
                    OrbitTabletopSplitLayout(
                        posture = posture,
                        topContent = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                TrendsChartSection(
                                    state = state,
                                    onScrubBar = { idx, item -> viewModel.onScrubFlowBar(idx, item) },
                                    onInspectMonth = { month -> viewModel.openInspectMonthDialog(month) }
                                )
                            }
                        },
                        bottomContent = {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp + dockInset),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                item(key = "category_history_card", contentType = "category_card") {
                                    CategoryHistoryCard(
                                        categoryTrends = state.overview.categoryTrends,
                                        selectedTrend = state.selectedCategoryTrend,
                                        onSelectCategory = { viewModel.selectCategory(it) },
                                        onOpenBudgetModal = { viewModel.openBudgetModal() },
                                        scrubbedBarItem = state.categoryScrubItem,
                                        scrubbedIndex = state.categoryScrubIndex,
                                        onScrubBar = { idx, item -> viewModel.onScrubCategoryBar(idx, item) },
                                        onInspectMonth = { month -> viewModel.openInspectMonthDialog(month) }
                                    )
                                }
                                item(key = "top_merchants_card", contentType = "top_merchants") {
                                    TopMerchantsCard(
                                        topMerchants = state.overview.topMerchants,
                                        totalPeriodSpendingCents = state.overview.totalPeriodSpendingCents
                                    )
                                }
                            }
                        }
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp + dockInset),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // 1. Income vs Expenses Flow Card
                        item(key = "income_expenses_card", contentType = "chart_section") {
                            TrendsChartSection(
                                state = state,
                                onScrubBar = { idx, item -> viewModel.onScrubFlowBar(idx, item) },
                                onInspectMonth = { month -> viewModel.openInspectMonthDialog(month) }
                            )
                        }

                        // 2. Separate Category History Card with Dropdown and Edit Budget Action
                        item(key = "category_history_card", contentType = "category_card") {
                            CategoryHistoryCard(
                                categoryTrends = state.overview.categoryTrends,
                                selectedTrend = state.selectedCategoryTrend,
                                onSelectCategory = { viewModel.selectCategory(it) },
                                onOpenBudgetModal = { viewModel.openBudgetModal() },
                                scrubbedBarItem = state.categoryScrubItem,
                                scrubbedIndex = state.categoryScrubIndex,
                                onScrubBar = { idx, item -> viewModel.onScrubCategoryBar(idx, item) },
                                onInspectMonth = { month -> viewModel.openInspectMonthDialog(month) }
                            )
                        }

                        // 3. Top Merchants Card
                        item(key = "top_merchants_card", contentType = "top_merchants") {
                            TopMerchantsCard(
                                topMerchants = state.overview.topMerchants,
                                totalPeriodSpendingCents = state.overview.totalPeriodSpendingCents
                            )
                        }
                    }
                }
            }
        }

        // Bar Tap Month Confirmation Dialog
        if (state.isInspectMonthDialogOpen && state.pendingInspectMonth != null) {
            val month = state.pendingInspectMonth!!
            val categoryLabel = state.selectedCategoryTrend?.category?.name ?: "All"
            OrbitConfirmationDialog(
                title = "View Transactions",
                message = "View all $categoryLabel transactions in $month?",
                confirmText = "View",
                dismissText = "Cancel",
                onConfirm = {
                    viewModel.closeInspectMonthDialog()
                    val (year, monthNum) = LocalDateUtils.parseYearMonth(month) ?: Pair(2026, 1)
                    val days = LocalDateUtils.daysInMonth(year, monthNum)
                    val monthEndDate = "$month-${days.toString().padStart(2, '0')}"
                    onNavigate(
                        OrbitNavKey.Transactions(
                            categoryId = state.selectedCategoryId,
                            startDate = "$month-01",
                            endDate = monthEndDate,
                            includeTransfers = false,
                            includeIgnored = false
                        )
                    )
                },
                onDismiss = { viewModel.closeInspectMonthDialog() }
            )
        }

        // In-Place Budget Create / Edit Modal
        if (state.isBudgetModalOpen && state.selectedCategoryTrend != null) {
            val cat = state.selectedCategoryTrend!!.category
            CategoryBudgetEditorModal(
                category = cat,
                existingBudget = state.selectedCategoryBudget,
                showDeleteConfirmation = state.showDeleteBudgetConfirm,
                onShowDeleteConfirmationChange = viewModel::setShowDeleteBudgetConfirm,
                averageSpentCents = state.selectedCategoryTrend!!.averageSpentCents,
                onSave = { amountCents, rollover ->
                    viewModel.saveBudget(cat.id, amountCents, rollover)
                },
                onDelete = { budgetId ->
                    viewModel.deleteBudget(budgetId)
                },
                onDismiss = { viewModel.closeBudgetModal() }
            )
        }
    }
}
