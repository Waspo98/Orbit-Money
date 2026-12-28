package app.overbay.orbit.ui.networth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.overbay.orbit.ui.components.heroScrollHost
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.CanopySegmentedBar
import app.overbay.orbit.ui.components.CanopySettingsButton
import app.overbay.orbit.ui.components.EmptyStateCard
import app.overbay.orbit.ui.components.LocalFloatingBottomDockInset
import app.overbay.orbit.ui.components.MorphingPageHero
import app.overbay.orbit.ui.components.OrbitTabletopSplitLayout
import app.overbay.orbit.ui.components.rememberHeroScrollState
import app.overbay.orbit.ui.components.rememberOrbitLazyListState
import app.overbay.orbit.ui.networth.components.AccountContributionsCard
import app.overbay.orbit.ui.networth.components.AssetLiabilityBreakdownCard
import app.overbay.orbit.ui.networth.components.NetWorthChartCard
import app.overbay.orbit.ui.networth.components.NetWorthSignalsCard
import app.overbay.orbit.util.DevicePosture
import app.overbay.orbit.util.LocalDevicePosture

@Composable
fun NetWorthScreen(
    viewModel: NetWorthViewModel,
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

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= 600.dp || posture.supportsTwoPane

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
                val latestMonth = state.filteredPoints.lastOrNull()?.month ?: state.allHistoryPoints.lastOrNull()?.month
                val heroSubtitle = "Assets minus liabilities" + (latestMonth?.let { ", updated through ${LocalDateUtils.formatMonthShortLabel(it)}" } ?: "")

                MorphingPageHero(
                    kicker = "BALANCE SHEET",
                    title = "Net Worth",
                    subtitle = heroSubtitle,
                    scrollState = heroScrollState,
                    canopyBar = { _, isCompact, barHeight ->
                        CanopySegmentedBar(
                            items = NetWorthHorizon.entries,
                            selectedItem = state.selectedHorizon,
                            labelProvider = { it.label },
                            onSelect = { viewModel.setHorizon(it) },
                            isCompact = isCompact,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )

                        CanopySettingsButton(
                            buttonSize = barHeight,
                            onClick = { onNavigate(OrbitNavKey.Settings()) }
                        )
                    },
                    persistentBottomBar = {
                        NetWorthHeroKpiStrip(
                            netWorthCents = state.snapshot.netWorthCents,
                            thisMonthDeltaCents = state.thisMonthDeltaCents,
                            ytdDeltaCents = state.ytdDeltaCents,
                            debtSharePercent = state.debtSharePercent
                        )
                    }
                )

                if (state.accounts.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        EmptyStateCard(
                            title = "No Accounts Tracked",
                            description = "Add your accounts to track assets, debts, and net worth over time.",
                            actionButtonText = "Add First Account",
                            onActionClick = { onNavigate(OrbitNavKey.Accounts()) }
                        )
                    }
                } else {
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
                                    NetWorthChartCard(
                                        points = state.filteredPoints,
                                        selectedPeriod = state.selectedHorizon,
                                        scrubbedPoint = state.scrubbedPoint,
                                        onSelectPeriod = { viewModel.setHorizon(it) },
                                        onPointScrubbed = { viewModel.selectScrubPoint(it) }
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
                                    item {
                                        AssetLiabilityBreakdownCard(
                                            snapshot = state.snapshot,
                                            isTwoPane = true,
                                            onAccountsClick = { onNavigate(OrbitNavKey.Accounts()) }
                                        )
                                    }
                                    item {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            NetWorthSignalsCard(
                                                largestAsset = state.largestAsset,
                                                largestLiability = state.largestLiability,
                                                trackedAccountCount = state.trackedAccountCount,
                                                positiveAccountCount = state.positiveAccountCount,
                                                negativeAccountCount = state.negativeAccountCount,
                                                modifier = Modifier.weight(1f)
                                            )
                                            AccountContributionsCard(
                                                contributions = state.topContributingAccounts,
                                                onAccountClick = { acctId -> onNavigate(OrbitNavKey.Accounts(accountId = acctId)) },
                                                onEditValuesClick = { onNavigate(OrbitNavKey.Accounts()) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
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
                            // Interactive Area Chart Card (Full Width)
                            item {
                                NetWorthChartCard(
                                    points = state.filteredPoints,
                                    selectedPeriod = state.selectedHorizon,
                                    scrubbedPoint = state.scrubbedPoint,
                                    onSelectPeriod = { viewModel.setHorizon(it) },
                                    onPointScrubbed = { viewModel.selectScrubPoint(it) }
                                )
                            }

                            // Asset & Liability Breakdown Card
                            item {
                                AssetLiabilityBreakdownCard(
                                    snapshot = state.snapshot,
                                    isTwoPane = isTwoPane,
                                    onAccountsClick = { onNavigate(OrbitNavKey.Accounts()) }
                                )
                            }

                            // Signals & Contributions Card
                            if (isTwoPane) {
                                item {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(
                                            if (posture.hasVerticalHinge) posture.verticalHingeGutterDp.dp else 16.dp
                                        ),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        NetWorthSignalsCard(
                                            largestAsset = state.largestAsset,
                                            largestLiability = state.largestLiability,
                                            trackedAccountCount = state.trackedAccountCount,
                                            positiveAccountCount = state.positiveAccountCount,
                                            negativeAccountCount = state.negativeAccountCount,
                                            modifier = Modifier.weight(1f)
                                        )

                                        AccountContributionsCard(
                                            contributions = state.topContributingAccounts,
                                            onAccountClick = { acctId ->
                                                onNavigate(OrbitNavKey.Accounts(accountId = acctId))
                                            },
                                            onEditValuesClick = { onNavigate(OrbitNavKey.Accounts()) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            } else {
                                item {
                                    NetWorthSignalsCard(
                                        largestAsset = state.largestAsset,
                                        largestLiability = state.largestLiability,
                                        trackedAccountCount = state.trackedAccountCount,
                                        positiveAccountCount = state.positiveAccountCount,
                                        negativeAccountCount = state.negativeAccountCount
                                    )
                                }

                                item {
                                    AccountContributionsCard(
                                        contributions = state.topContributingAccounts,
                                        onAccountClick = { acctId ->
                                            onNavigate(OrbitNavKey.Accounts(accountId = acctId))
                                        },
                                        onEditValuesClick = { onNavigate(OrbitNavKey.Accounts()) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetWorthHeroKpiStrip(
    netWorthCents: Cents,
    thisMonthDeltaCents: Cents,
    ytdDeltaCents: Cents,
    debtSharePercent: Double
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val themeColors = OrbitTheme.colors
            KpiItem(
                label = "Current",
                value = MoneyUtils.formatCents(netWorthCents, showCents = false),
                valueColor = if (netWorthCents >= 0L) themeColors.income else themeColors.danger
            )
            KpiItem(
                label = "This Month",
                value = (if (thisMonthDeltaCents > 0L) "+" else "") + MoneyUtils.formatCents(thisMonthDeltaCents, showCents = false),
                valueColor = if (thisMonthDeltaCents >= 0L) themeColors.income else themeColors.danger
            )
            KpiItem(
                label = "YTD",
                value = (if (ytdDeltaCents > 0L) "+" else "") + MoneyUtils.formatCents(ytdDeltaCents, showCents = false),
                valueColor = if (ytdDeltaCents >= 0L) themeColors.income else themeColors.danger
            )
            KpiItem(
                label = "Debt Share",
                value = "${debtSharePercent.toInt()}%",
                valueColor = if (debtSharePercent > 50.0) themeColors.warning else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun KpiItem(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = TabularNumStyle.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            ),
            color = valueColor
        )
    }
}
