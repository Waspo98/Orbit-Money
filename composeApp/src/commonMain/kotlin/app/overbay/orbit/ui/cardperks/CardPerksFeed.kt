package app.overbay.orbit.ui.cardperks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.domain.CreditCardStrategyEngine
import app.overbay.orbit.domain.SubProgressSummary
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.ui.accounts.AccountsUiState
import app.overbay.orbit.ui.components.EmptyStateCard
import app.overbay.orbit.ui.components.LocalFloatingBottomDockInset
import app.overbay.orbit.ui.dashboard.dialogs.OrbitBentoCustomizeItem
import app.overbay.orbit.ui.dashboard.dialogs.OrbitBentoCustomizeSheet
import app.overbay.orbit.util.LocalDevicePosture

internal data class CardPerksFeedLayoutState(
    val isTwoPane: Boolean,
    val isDetailOpen: Boolean,
    val useTwoColBento: Boolean,
    val hasCreditAccounts: Boolean,
    val hasMultiplePlayers: Boolean,
    val showRewardsDiscovery: Boolean,
    val activeSubs: List<SubProgressSummary>,
    val visibleItems: List<OrbitBentoCustomizeItem<CardPerksCardType>>
)

@Composable
internal fun CardPerksMasterContent(
    uiState: AccountsUiState,
    actions: CardPerksActions,
    layoutState: CardPerksFeedLayoutState,
    gridState: LazyStaggeredGridState,
    onNavigate: (OrbitNavKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val posture = LocalDevicePosture.current
    val hPad = if (layoutState.isTwoPane) 20.dp else 16.dp
    val dockInset = LocalFloatingBottomDockInset.current

    when {
        uiState.isLoading && !layoutState.hasCreditAccounts -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        !layoutState.hasCreditAccounts -> {
            Box(modifier = modifier.fillMaxSize().padding(horizontal = hPad, vertical = 24.dp)) {
                EmptyStateCard(
                    title = "No Credit Cards Yet",
                    description = "Add a credit card account in Accounts to track monthly statement credits, annual fee ROI, multipliers, and 5/24 slots.",
                    actionButtonText = "Go to Accounts",
                    onActionClick = { onNavigate(OrbitNavKey.Accounts()) }
                )
            }
        }
        layoutState.visibleItems.isEmpty() -> {
            Box(modifier = modifier.fillMaxSize().padding(horizontal = hPad, vertical = 24.dp)) {
                EmptyStateCard(
                    title = "All Sections Hidden",
                    description = "Enable at least one Bento section to view your cards, perks, or rewards strategy.",
                    actionButtonText = "Customize Sections",
                    onActionClick = actions.onOpenCustomize
                )
            }
        }
        else -> {
            val useTwoColumns = layoutState.useTwoColBento && !layoutState.isDetailOpen
            val colSpacing = if (useTwoColumns && posture.hasVerticalHinge) {
                posture.verticalHingeGutterDp.dp
            } else {
                14.dp
            }
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(if (useTwoColumns) 2 else 1),
                    state = gridState,
                    modifier = Modifier.widthIn(max = 1440.dp).fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = hPad,
                        end = if (layoutState.isDetailOpen) 0.dp else hPad,
                        top = 14.dp,
                        bottom = 16.dp + dockInset
                    ),
                    horizontalArrangement = Arrangement.spacedBy(colSpacing),
                    verticalItemSpacing = 14.dp
                ) {
                    if (layoutState.hasMultiplePlayers) {
                        item(key = "player_filter_strip", span = StaggeredGridItemSpan.FullLine) {
                            CardholderFilterStrip(
                                availablePlayers = uiState.cardPortfolioSummary.availablePlayers,
                                selectedPlayer = uiState.cardPortfolioSummary.selectedPlayer,
                                allPlayersKey = CreditCardStrategyEngine.ALL_PLAYERS,
                                onSelectPlayer = actions.onSelectPlayer
                            )
                        }
                    }

                    item(key = "portfolio_roi_strip", span = StaggeredGridItemSpan.FullLine) {
                        PortfolioRoiSummaryStrip(uiState = uiState)
                    }

                    if (layoutState.activeSubs.isNotEmpty()) {
                        item(key = "active_sub_spotlight", span = StaggeredGridItemSpan.FullLine) {
                            val accountsById = remember(uiState.accounts) {
                                uiState.accounts.associateBy { it.id }
                            }
                            ActiveSubSpotlightCard(
                                activeSubs = layoutState.activeSubs,
                                accountsById = accountsById,
                                onInspectAccount = actions.bento.onInspectAccount,
                                onDismissSubCelebration = actions.bento.onDismissSubCelebration,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = OrbitSprings.FloatEffectsDefault,
                                    placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                                    fadeOutSpec = OrbitSprings.FloatEffectsFast
                                )
                            )
                        }
                    }

                    items(
                        items = layoutState.visibleItems,
                        key = { it.key.name },
                        span = { item ->
                            if (item.wideSpan == 2) StaggeredGridItemSpan.FullLine
                            else StaggeredGridItemSpan.SingleLane
                        }
                    ) { item ->
                        CardPerksBentoItem(
                            cardType = item.key,
                            uiState = uiState,
                            actions = actions.bento,
                            modifier = Modifier.animateItem(
                                fadeInSpec = OrbitSprings.FloatEffectsDefault,
                                placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                                fadeOutSpec = OrbitSprings.FloatEffectsFast
                            )
                        )
                    }

                    if (layoutState.showRewardsDiscovery) {
                        item(key = "rewards_tools_discovery", span = StaggeredGridItemSpan.FullLine) {
                            RewardsToolsDiscoveryBanner(
                                onEnable = { actions.onSetRewardsToolsEnabled(true) },
                                onDismiss = { actions.onSetRewardsToolsEnabled(false) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CardPerksCustomizeModal(
    allItems: List<OrbitBentoCustomizeItem<CardPerksCardType>>,
    rewardsToolsEnabled: Boolean,
    actions: CardPerksActions
) {
    OrbitBentoCustomizeSheet(
        title = "Customize Credit Card Tracker",
        items = allItems,
        headerContent = {
            CustomizeRewardsToolsToggleRow(
                enabled = rewardsToolsEnabled,
                onToggle = { enabled -> actions.onSetRewardsToolsEnabled(enabled) }
            )
        },
        onToggleVisibility = { targetType ->
            actions.onUpdateWidgets { existing -> toggleCardPerksWidgetVisibility(existing, targetType) }
        },
        onSetWideSpan = { targetType, span ->
            actions.onUpdateWidgets { existing -> setCardPerksWidgetWideSpan(existing, targetType, span) }
        },
        onMoveItem = { fromIndex, toIndex ->
            actions.onUpdateWidgets { existing ->
                moveVisibleCardPerksWidget(existing, rewardsToolsEnabled, fromIndex, toIndex)
            }
        },
        onCommitOrder = { orderedKeys ->
            actions.onUpdateWidgets { existing ->
                reorderVisibleCardPerksWidgets(existing, rewardsToolsEnabled, orderedKeys)
            }
        },
        onReset = {
            actions.onUpdateWidgets { OrbitPreferences.defaultCardPerksWidgets() }
        },
        onDismiss = actions.onDismissCustomize
    )
}
