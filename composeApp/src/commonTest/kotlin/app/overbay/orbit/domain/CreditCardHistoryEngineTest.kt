package app.overbay.orbit.domain

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.data.model.CreditCardStrategy
import app.overbay.orbit.data.model.HouseholdMember
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CreditCardHistoryEngineTest {

    private val today = LocalDate(2026, 12, 7)

    @Test
    fun summarize_surfacesOldEarnedSubsWithoutSpendTargetAndIncludesClosedCards() {
        val members = listOf(
            HouseholdMember(id = 1L, name = "Alex"),
            HouseholdMember(id = 2L, name = "Sam")
        )
        val accounts = listOf(
            // Active card with earned SUB > 90 days ago and NO targetSpendCents
            Account(
                id = 1L,
                name = "Sapphire Preferred",
                institution = "Chase",
                type = AccountType.CREDIT,
                creditCardProfile = CreditCardProfile(
                    accountId = 1L,
                    cardName = "Sapphire Preferred",
                    strategy = CreditCardStrategy(
                        cardholderMemberId = 1L,
                        openedDate = "2024-03-14",
                        subCompleted = true,
                        subRewardText = "75,000 UR pts",
                        subReceivedDate = "2024-06-02",
                        subCooldownMonths = 48
                    )
                )
            ),
            // Archived / closed business card
            Account(
                id = 2L,
                name = "Ink Preferred",
                institution = "Chase",
                type = AccountType.CREDIT,
                isArchived = true,
                creditCardProfile = CreditCardProfile(
                    accountId = 2L,
                    cardName = "Ink Business Preferred",
                    strategy = CreditCardStrategy(
                        cardholderMemberId = 1L,
                        openedDate = "2025-01-10",
                        closedDate = "2026-02-01",
                        isBusinessCard = true,
                        subCompleted = true,
                        subRewardText = "100,000 UR pts",
                        subReceivedDate = "2025-04-05"
                    )
                )
            ),
            // Card missing opening date
            Account(
                id = 3L,
                name = "United Explorer",
                institution = "Chase",
                type = AccountType.CREDIT,
                creditCardProfile = CreditCardProfile(
                    accountId = 3L,
                    cardName = "United Explorer",
                    strategy = CreditCardStrategy(
                        cardholderMemberId = 2L,
                        subRewardText = "60,000 miles",
                        subTargetSpendCents = 300_000L
                    )
                )
            ),
            // Checking account (must be ignored)
            Account(id = 4L, name = "Checking", type = AccountType.CHECKING)
        )

        val summary = CreditCardHistoryEngine.summarize(
            accounts = accounts,
            transactions = emptyList(),
            selectedPlayer = CreditCardStrategyEngine.ALL_PLAYERS,
            today = today,
            householdMembers = members
        )

        assertEquals(3, summary.totalCardCount)
        assertEquals(1, summary.closedCardCount)
        assertEquals(2, summary.earnedSubCount)
        assertEquals(1, summary.activeSubCount)
        assertEquals(1, summary.missingOpenedDateCount)

        // Newest opened first, undated last
        assertEquals(listOf(2L, 1L, 3L), summary.entries.map { it.accountId })

        val csp = summary.entries.first { it.accountId == 1L }
        assertEquals(CardSubHistoryStatus.EARNED, csp.subStatus)
        assertEquals("75,000 UR pts", csp.subRewardText)
        assertEquals("2024-06-02", csp.subReceivedDate)
        assertFalse(csp.isIn524Window)
        assertEquals("2026-03-14", csp.dropOff524Date)

        val ink = summary.entries.first { it.accountId == 2L }
        assertTrue(ink.isClosed)
        assertTrue(ink.isBusinessCard)
        assertFalse(ink.countsToward524)
        assertNull(ink.dropOff524Date)

        val united = summary.entries.first { it.accountId == 3L }
        assertNull(united.openedDate)
        assertEquals(CardSubHistoryStatus.IN_PROGRESS, united.subStatus)

        // Player scoping for Sam (member 2)
        val samSummary = CreditCardHistoryEngine.summarize(
            accounts = accounts,
            transactions = emptyList(),
            selectedPlayer = "m:2",
            today = today,
            householdMembers = members
        )
        assertEquals(listOf(3L), samSummary.entries.map { it.accountId })
    }
}
