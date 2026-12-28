package app.overbay.orbit.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.ui.components.LocalFloatingBottomDockInset
import app.overbay.orbit.ui.dashboard.cards.EmptyWorkspaceSetupCard
import app.overbay.orbit.ui.settings.SettingsSection
import app.overbay.orbit.util.LocalDevicePosture

/**
 * Shared true-masonry feed for the Dashboard.
 *
 * Uses a single [LazyVerticalStaggeredGrid] with the same [gridState] across 1-column (compact
 * phone / side pane open) and 2-column (unfolded foldable / tablet) modes so fold/unfold
 * transitions preserve the exact top visible card with zero scroll jump.
 */
@Composable
internal fun DashboardMasonryFeed(
    visibleConfigs: List<DashboardCardConfigItem>,
    uiState: DashboardUiState,
    gridState: LazyStaggeredGridState,
    isSidePaneOpen: Boolean,
    onAction: (DashboardAction) -> Unit,
    onNavigate: (OrbitNavKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val posture = LocalDevicePosture.current
    val useTwoColumns = posture.supportsTwoPane && !isSidePaneOpen
    val horizontalPadding = if (posture.supportsTwoPane) 20.dp else 16.dp
    val endPadding = if (posture.supportsTwoPane) 0.dp else horizontalPadding
    val colSpacing = if (useTwoColumns && posture.hasVerticalHinge) {
        posture.verticalHingeGutterDp.dp
    } else {
        14.dp
    }
    val dockInset = LocalFloatingBottomDockInset.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(if (useTwoColumns) 2 else 1),
            state = gridState,
            modifier = Modifier
                .widthIn(max = 1440.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = endPadding,
                top = 14.dp,
                bottom = 16.dp + dockInset
            ),
            horizontalArrangement = Arrangement.spacedBy(colSpacing),
            verticalItemSpacing = 14.dp
        ) {
            if (uiState.isEmptyWorkspace) {
                item(
                    key = "empty_workspace_setup",
                    span = StaggeredGridItemSpan.FullLine
                ) {
                    EmptyWorkspaceSetupCard(
                        onRunSetupGuide = { onNavigate(OrbitNavKey.Onboarding(isReplay = true)) },
                        onImportCsv = { onNavigate(OrbitNavKey.Transactions()) },
                        onConnectSimpleFin = { onNavigate(OrbitNavKey.Settings(SettingsSection.BANK_FEEDS)) },
                        onAddManualAccount = { onNavigate(OrbitNavKey.Accounts()) },
                        onDismiss = { onAction(DashboardAction.DismissEmptyWorkspaceCard) },
                        modifier = Modifier.animateItem(
                            fadeInSpec = OrbitSprings.FloatEffectsDefault,
                            placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                            fadeOutSpec = OrbitSprings.FloatEffectsFast
                        )
                    )
                }
            }

            items(
                items = visibleConfigs,
                key = { config -> config.type.name },
                contentType = { config -> config.type },
                span = { config ->
                    if (config.wideSpan == 2) StaggeredGridItemSpan.FullLine
                    else StaggeredGridItemSpan.SingleLane
                }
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
