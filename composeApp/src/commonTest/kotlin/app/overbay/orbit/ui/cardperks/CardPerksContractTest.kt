package app.overbay.orbit.ui.cardperks

import app.overbay.orbit.data.model.DashboardWidgetConfig
import app.overbay.orbit.data.model.OrbitPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardPerksContractTest {

    @Test
    fun resolveCardPerksItems_hidesStrategyToolsWhenDisabled() {
        val defaults = OrbitPreferences.defaultCardPerksWidgets()

        val withTools = resolveCardPerksItems(defaults, rewardsToolsEnabled = true)
        assertEquals(CardPerksCardType.entries.size, withTools.size)
        assertEquals(7, withTools.size)
        assertTrue(withTools.any { it.key == CardPerksCardType.WHICH_CARD_WHERE })
        assertTrue(withTools.any { it.key == CardPerksCardType.CHASE_524 })

        val withoutTools = resolveCardPerksItems(defaults, rewardsToolsEnabled = false)
        assertEquals(5, withoutTools.size)
        assertTrue(withoutTools.any { it.key == CardPerksCardType.CARD_HISTORY })
        assertFalse(withoutTools.any { it.key.isStrategyTool })
    }

    @Test
    fun resolveCardPerksItems_ignoresLegacyWelcomeBonusesWidgetSafely() {
        val legacySaved = listOf(
            DashboardWidgetConfig("card_wallet_roi", "Card Wallet", true, 0, 2),
            DashboardWidgetConfig("welcome_bonuses", "Welcome Bonuses", true, 1, 2),
            DashboardWidgetConfig("perks_this_period", "Perks This Period", true, 2, 2),
            DashboardWidgetConfig("card_history", "Account & SUB History", true, 3, 2)
        )
        val resolved = resolveCardPerksItems(legacySaved, rewardsToolsEnabled = true)
        assertEquals(7, resolved.size)
        assertEquals(CardPerksCardType.CARD_WALLET_ROI, resolved[0].key)
        assertEquals(CardPerksCardType.PERKS_THIS_PERIOD, resolved[1].key)
        assertEquals(CardPerksCardType.CARD_HISTORY, resolved[2].key)
    }

    @Test
    fun customizingWhileStrategyToolsDisabledPreservesHiddenStrategyConfigs() {
        val customInitial = listOf(
            DashboardWidgetConfig("card_wallet_roi", "Card Wallet", true, 0, 2),
            DashboardWidgetConfig("card_history", "Account & SUB History", true, 1, 2),
            DashboardWidgetConfig("which_card_where", "Which Card Where", false, 2, 2),
            DashboardWidgetConfig("perks_this_period", "Perks This Period", true, 3, 2),
            DashboardWidgetConfig("chase_524", "Chase 5/24 Status", false, 4, 1),
            DashboardWidgetConfig("annual_fees_ahead", "Annual Fees Ahead", true, 5, 1),
            DashboardWidgetConfig("payments_due", "Billing & Payments Due", true, 6, 1)
        )

        // Toggle Annual Fees Ahead visibility while rewards tools are disabled
        val afterVisibility = toggleCardPerksWidgetVisibility(customInitial, CardPerksCardType.ANNUAL_FEES_AHEAD)
        // Change Payments Due wide span while rewards tools are disabled
        val afterSpan = setCardPerksWidgetWideSpan(afterVisibility, CardPerksCardType.PAYMENTS_DUE, 2)
        // Reorder visible non-strategy item Payments Due (visible idx 4) to top (visible idx 0)
        val afterMove = moveVisibleCardPerksWidget(
            savedWidgets = afterSpan,
            rewardsToolsEnabled = false,
            fromVisibleIndex = 4,
            toVisibleIndex = 0
        )

        // Turning Strategy Tools back on must still find both strategy widgets with original config intact
        val restored = resolveCardPerksItems(afterMove, rewardsToolsEnabled = true)
        assertEquals(7, restored.size)
        val whichCard = restored.first { it.key == CardPerksCardType.WHICH_CARD_WHERE }
        val chase524 = restored.first { it.key == CardPerksCardType.CHASE_524 }
        assertFalse(whichCard.isVisible)
        assertEquals(2, whichCard.wideSpan)
        assertFalse(chase524.isVisible)
        assertEquals(1, chase524.wideSpan)

        // Visible non-strategy order updated cleanly (PAYMENTS_DUE moved to first visible position)
        val restoredVisibleOrder = restored.filter { !it.key.isStrategyTool }.map { it.key }
        assertEquals(
            listOf(
                CardPerksCardType.PAYMENTS_DUE,
                CardPerksCardType.CARD_WALLET_ROI,
                CardPerksCardType.CARD_HISTORY,
                CardPerksCardType.PERKS_THIS_PERIOD,
                CardPerksCardType.ANNUAL_FEES_AHEAD
            ),
            restoredVisibleOrder
        )
        assertFalse(restored.first { it.key == CardPerksCardType.ANNUAL_FEES_AHEAD }.isVisible)
        assertEquals(2, restored.first { it.key == CardPerksCardType.PAYMENTS_DUE }.wideSpan)
    }

    @Test
    fun buildCardPerksGridRows_packsWideAndHalfSpanCardsCorrectly() {
        val visible = resolveCardPerksItems(OrbitPreferences.defaultCardPerksWidgets(), rewardsToolsEnabled = true)
            .map {
                when (it.key) {
                    CardPerksCardType.CARD_WALLET_ROI -> it.copy(wideSpan = 2)
                    CardPerksCardType.CARD_HISTORY -> it.copy(wideSpan = 2)
                    CardPerksCardType.PERKS_THIS_PERIOD -> it.copy(wideSpan = 1)
                    CardPerksCardType.WHICH_CARD_WHERE -> it.copy(wideSpan = 1)
                    CardPerksCardType.CHASE_524 -> it.copy(wideSpan = 2)
                    else -> it
                }
            }
        val rows = buildCardPerksGridRows(visible)
        assertTrue(rows[0].isFullSpan)
        assertEquals(CardPerksCardType.CARD_WALLET_ROI, rows[0].leftCard)
        assertTrue(rows[1].isFullSpan)
        assertEquals(CardPerksCardType.CARD_HISTORY, rows[1].leftCard)
        assertFalse(rows[2].isFullSpan)
        assertEquals(CardPerksCardType.PERKS_THIS_PERIOD, rows[2].leftCard)
        assertEquals(CardPerksCardType.WHICH_CARD_WHERE, rows[2].rightCard)
        assertTrue(rows[3].isFullSpan)
        assertEquals(CardPerksCardType.CHASE_524, rows[3].leftCard)
    }

    @Test
    fun reorderVisibleCardPerksWidgets_preservesHiddenStrategyCardsAtomically() {
        val initial = listOf(
            DashboardWidgetConfig("card_wallet_roi", "Card Wallet", true, 0, 2),
            DashboardWidgetConfig("card_history", "Account & SUB History", true, 1, 2),
            DashboardWidgetConfig("which_card_where", "Which Card Where", false, 2, 2),
            DashboardWidgetConfig("perks_this_period", "Perks This Period", true, 3, 2),
            DashboardWidgetConfig("chase_524", "Chase 5/24 Status", false, 4, 1),
            DashboardWidgetConfig("annual_fees_ahead", "Annual Fees Ahead", true, 5, 1),
            DashboardWidgetConfig("payments_due", "Billing & Payments Due", true, 6, 1)
        )
        val newVisibleOrder = listOf(
            CardPerksCardType.PAYMENTS_DUE,
            CardPerksCardType.ANNUAL_FEES_AHEAD,
            CardPerksCardType.CARD_HISTORY,
            CardPerksCardType.CARD_WALLET_ROI,
            CardPerksCardType.PERKS_THIS_PERIOD
        )
        val reordered = reorderVisibleCardPerksWidgets(
            savedWidgets = initial,
            rewardsToolsEnabled = false,
            orderedVisibleKeys = newVisibleOrder
        )
        val restored = resolveCardPerksItems(reordered, rewardsToolsEnabled = true)
        assertEquals(newVisibleOrder, restored.filter { !it.key.isStrategyTool }.map { it.key })
        assertEquals(2, restored.indexOfFirst { it.key == CardPerksCardType.WHICH_CARD_WHERE })
        assertEquals(4, restored.indexOfFirst { it.key == CardPerksCardType.CHASE_524 })
    }
}
