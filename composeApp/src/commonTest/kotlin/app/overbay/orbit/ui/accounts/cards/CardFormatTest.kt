package app.overbay.orbit.ui.accounts.cards

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.data.model.CreditCardStrategy
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.RewardCategory
import app.overbay.orbit.domain.CreditCardStrategyEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardFormatTest {

    @Test
    fun testFormatCardDate() {
        assertEquals("Not Set", CardFormat.formatCardDate(null))
        assertEquals("Not Set", CardFormat.formatCardDate(""))
        assertEquals("Not Set", CardFormat.formatCardDate("   "))
        assertEquals("Not Set", CardFormat.formatCardDate("invalid-date"))
        val currentYear = app.overbay.orbit.domain.LocalDateUtils.todayLocalDate().year
        assertEquals("Nov 10", CardFormat.formatCardDate("$currentYear-11-10"))
        assertEquals("Jan 1, 2025", CardFormat.formatCardDate("2025-01-01"))
        assertEquals("Jun 30, 2027", CardFormat.formatCardDate("2027-06-30"))
    }

    @Test
    fun testFormatMilestoneDateMonthYearAccountAgeAndResetWindow() {
        assertEquals("Not Set", CardFormat.formatMilestoneDate(null))
        assertEquals("Mar 14, 2026", CardFormat.formatMilestoneDate("2026-03-14"))
        assertEquals("Mar 2026", CardFormat.formatMonthYear("2026-03-14"))
        assertEquals(null, CardFormat.formatMonthYear("bad"))

        val asOf = kotlinx.datetime.LocalDate(2026, 12, 7)
        assertEquals("< 1 mo", CardFormat.formatAccountAge("2026-11-20", asOf))
        assertEquals("8 mo", CardFormat.formatAccountAge("2026-03-14", asOf))
        assertEquals("2y 8m", CardFormat.formatAccountAge("2024-03-14", asOf))
        assertEquals("2y", CardFormat.formatAccountAge("2024-12-01", asOf))
        assertEquals("1y 1m", CardFormat.formatAccountAge("2024-01-01", asOf, closedIso = "2025-02-15"))

        assertEquals("Resets today", CardFormat.formatResetWindow(0))
        assertEquals("Resets tomorrow", CardFormat.formatResetWindow(1))
        assertEquals("Resets in 24 days", CardFormat.formatResetWindow(24))
        assertEquals("Resets in ~3 yrs", CardFormat.formatResetWindow(1120))
    }

    @Test
    fun testFormatDaysUntil() {
        assertEquals("Today", CardFormat.formatDaysUntil(0))
        assertEquals("Tomorrow", CardFormat.formatDaysUntil(1))
        assertEquals("in 2 days", CardFormat.formatDaysUntil(2))
        assertEquals("in 15 days", CardFormat.formatDaysUntil(15))
        assertEquals("Yesterday", CardFormat.formatDaysUntil(-1))
        assertEquals("2 days ago", CardFormat.formatDaysUntil(-2))
        assertEquals("10 days ago", CardFormat.formatDaysUntil(-10))
    }

    @Test
    fun testFormatEarnRate() {
        val wholePoints = RewardCategory(category = "Dining", multiplier = 4.0, rateType = "points")
        assertEquals("4\u00D7 points", CardFormat.formatEarnRate(wholePoints))

        val fracPoints = RewardCategory(category = "Travel", multiplier = 1.5, rateType = "points")
        assertEquals("1.5\u00D7 points", CardFormat.formatEarnRate(fracPoints))

        val wholeCash = RewardCategory(category = "Groceries", multiplier = 3.0, rateType = "percent")
        assertEquals("3% cash", CardFormat.formatEarnRate(wholeCash))

        val fracCash = RewardCategory(category = "Everything", multiplier = 1.5, rateType = "percent")
        assertEquals("1.5% cash", CardFormat.formatEarnRate(fracCash))
    }

    @Test
    fun testFormatBps() {
        assertEquals("—", CardFormat.formatBps(null))
        assertEquals("N/A", CardFormat.formatBps(null, fallback = "N/A"))
        assertEquals("0%", CardFormat.formatBps(0))
        assertEquals("24%", CardFormat.formatBps(2400))
        assertEquals("24.9%", CardFormat.formatBps(2490))
        assertEquals("24.99%", CardFormat.formatBps(2499))
        assertEquals("0.5%", CardFormat.formatBps(50))
        assertEquals("0.05%", CardFormat.formatBps(5))
        assertEquals("100%", CardFormat.formatBps(10000))
        assertEquals("-0.5%", CardFormat.formatBps(-50))
        assertEquals("-0.01%", CardFormat.formatBps(-1))
        assertEquals("-0.99%", CardFormat.formatBps(-99))
        assertEquals("-1%", CardFormat.formatBps(-100))
        assertEquals("-1.5%", CardFormat.formatBps(-150))
        assertEquals("-24.99%", CardFormat.formatBps(-2499))
    }

    @Test
    fun testResolveCardholderAndAuthorizedUsers() {
        val members = listOf(
            HouseholdMember(id = 1L, name = "Alex"),
            HouseholdMember(id = 2L, name = "Sam"),
            HouseholdMember(id = 3L, name = "Taylor")
        )
        val profile = CreditCardProfile(
            accountId = 99L,
            authorizedUsers = listOf("sam", "Jordan", "Alex", "  "),
            strategy = CreditCardStrategy(
                cardholderMemberId = 1L,
                cardholder = "Old Label",
                authorizedUserMemberIds = listOf(1L, 2L, 3L)
            )
        )

        assertEquals("Alex", CardFormat.resolveCardholderName(profile, members))
        assertEquals(listOf("Sam", "Taylor", "Jordan"), CardFormat.resolveAuthorizedUsers(profile, members))
    }

    @Test
    fun testMatchesSelectedPlayerIncludesAuthorizedUsers() {
        val members = listOf(
            HouseholdMember(id = 1L, name = "Alex"),
            HouseholdMember(id = 2L, name = "Sam")
        )
        val account = Account(
            id = 50L,
            name = "Sapphire Preferred",
            type = AccountType.CREDIT,
            creditCardProfile = CreditCardProfile(
                accountId = 50L,
                strategy = CreditCardStrategy(
                    cardholderMemberId = 1L,
                    cardholder = "Alex",
                    authorizedUserMemberIds = listOf(2L)
                )
            )
        )

        assertTrue(CardFormat.matchesSelectedPlayer(account, CreditCardStrategyEngine.ALL_PLAYERS, members))
        assertTrue(CardFormat.matchesSelectedPlayer(account, "m:1", members))
        assertTrue(CardFormat.matchesSelectedPlayer(account, "m:2", members))
        assertFalse(CardFormat.matchesSelectedPlayer(account, "m:99", members))
    }
}
