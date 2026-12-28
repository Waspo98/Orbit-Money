package app.overbay.orbit.ui.dashboard.dialogs

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.overbay.orbit.ui.components.OrbitModalSheet
import app.overbay.orbit.ui.dashboard.DashboardAction
import app.overbay.orbit.ui.dashboard.DashboardCardConfigItem
import app.overbay.orbit.ui.dashboard.DashboardCardType

data class OrbitBentoCustomizeItem<K : Any>(
    val key: K,
    val title: String,
    val description: String,
    val isVisible: Boolean,
    val wideSpan: Int = 1
)

/**
 * Modal Customize Dashboard sheet for compact phones. On unfolded foldables and tablets,
 * [DashboardCustomizePane] renders [OrbitBentoCustomizeContent] directly inside a live
 * right-hand split pane so layout tweaks update in place.
 */
@Composable
fun DashboardCustomizeSheet(
    cards: List<DashboardCardConfigItem>,
    onAction: (DashboardAction) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    DashboardCustomizeSheet(
        cards = cards,
        onToggleVisibility = { onAction(DashboardAction.ToggleCardVisibility(it)) },
        onSetWideSpan = { type, span -> onAction(DashboardAction.SetCardWideSpan(type, span)) },
        onMoveCard = { from, to -> onAction(DashboardAction.MoveCard(from, to)) },
        onReorderCards = { ordered -> onAction(DashboardAction.ReorderCards(ordered)) },
        onReset = { onAction(DashboardAction.ResetCardsToDefault) },
        onDismiss = onDismiss,
        modifier = modifier
    )
}

@Composable
fun DashboardCustomizeSheet(
    cards: List<DashboardCardConfigItem>,
    onToggleVisibility: (DashboardCardType) -> Unit,
    onSetWideSpan: (DashboardCardType, Int) -> Unit = { _, _ -> },
    onMoveCard: (Int, Int) -> Unit = { _, _ -> },
    onReorderCards: ((List<DashboardCardType>) -> Unit)? = null,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val items = remember(cards) {
        cards.map { OrbitBentoCustomizeItem(it.type, it.title, it.description, it.isVisible, it.wideSpan) }
    }
    OrbitBentoCustomizeSheet(
        title = "Customize Dashboard",
        items = items,
        onToggleVisibility = onToggleVisibility,
        onSetWideSpan = onSetWideSpan,
        onMoveItem = onMoveCard,
        onCommitOrder = onReorderCards,
        onReset = onReset,
        onDismiss = onDismiss,
        modifier = modifier
    )
}

@Composable
fun DashboardCustomizePane(
    cards: List<DashboardCardConfigItem>,
    onAction: (DashboardAction) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val items = remember(cards) {
        cards.map { OrbitBentoCustomizeItem(it.type, it.title, it.description, it.isVisible, it.wideSpan) }
    }
    OrbitBentoCustomizeContent(
        title = "Customize Dashboard",
        items = items,
        onToggleVisibility = { onAction(DashboardAction.ToggleCardVisibility(it)) },
        onSetWideSpan = { type, span -> onAction(DashboardAction.SetCardWideSpan(type, span)) },
        onMoveItem = { from, to -> onAction(DashboardAction.MoveCard(from, to)) },
        onCommitOrder = { ordered -> onAction(DashboardAction.ReorderCards(ordered)) },
        onReset = { onAction(DashboardAction.ResetCardsToDefault) },
        onDismiss = onDismiss,
        showFooterDoneButton = true,
        fillBody = true,
        modifier = modifier.fillMaxSize()
    )
}

@Composable
fun <K : Any> OrbitBentoCustomizeSheet(
    title: String,
    items: List<OrbitBentoCustomizeItem<K>>,
    onToggleVisibility: (K) -> Unit,
    onSetWideSpan: (K, Int) -> Unit = { _, _ -> },
    onMoveItem: (Int, Int) -> Unit = { _, _ -> },
    onCommitOrder: ((List<K>) -> Unit)? = null,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    headerContent: (@Composable () -> Unit)? = null
) {
    OrbitModalSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        OrbitBentoCustomizeContent(
            title = title,
            items = items,
            onToggleVisibility = onToggleVisibility,
            onSetWideSpan = onSetWideSpan,
            onMoveItem = onMoveItem,
            onCommitOrder = onCommitOrder,
            onReset = onReset,
            onDismiss = onDismiss,
            showFooterDoneButton = true,
            headerContent = headerContent
        )
    }
}
