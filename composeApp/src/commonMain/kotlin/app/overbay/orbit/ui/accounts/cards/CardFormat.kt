package app.overbay.orbit.ui.accounts.cards

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.RewardCategory
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.CreditCardStrategyEngine
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import kotlinx.datetime.LocalDate
import kotlin.math.absoluteValue

object CardFormat {

    /**
     * Formats [cents] cleanly: omits `.00` for whole-dollar amounts while preserving exact cents
     * when fractional values exist so hero pills and perk rows stay consistent.
     */
    fun formatAdaptiveCents(cents: Cents): String =
        MoneyUtils.formatCents(cents, showCents = cents % 100L != 0L)

    fun formatCardDate(iso: String?): String {
        if (iso.isNullOrBlank()) return "Not Set"
        val parsed = LocalDateUtils.parseIsoDate(iso) ?: return "Not Set"
        return if (parsed.year != LocalDateUtils.todayLocalDate().year) {
            LocalDateUtils.formatDisplayDate(parsed)
        } else {
            LocalDateUtils.formatShortDate(parsed)
        }
    }

    /**
     * Formats historical milestones (Opened, Closed, SUB Earned) with an explicit year
     * so current-year events remain unambiguous in history timelines.
     */
    fun formatMilestoneDate(iso: String?): String {
        if (iso.isNullOrBlank()) return "Not Set"
        val parsed = LocalDateUtils.parseIsoDate(iso) ?: return "Not Set"
        return LocalDateUtils.formatDisplayDate(parsed)
    }

    /**
     * Formats a concise "Mar 2024" label for compact wallet and preview chips.
     */
    fun formatMonthYear(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        val parsed = LocalDateUtils.parseIsoDate(iso) ?: return null
        return "${LocalDateUtils.monthShortName(parsed.monthNumber)} ${parsed.year}"
    }

    /**
     * Formats elapsed card age from [openedIso] to [closedIso] (if closed) or [asOf].
     */
    fun formatAccountAge(
        openedIso: String?,
        asOf: LocalDate = LocalDateUtils.todayLocalDate(),
        closedIso: String? = null
    ): String? {
        val opened = LocalDateUtils.parseIsoDate(openedIso) ?: return null
        val end = LocalDateUtils.parseIsoDate(closedIso) ?: asOf
        if (end < opened) return null
        var totalMonths = (end.year - opened.year) * 12 + (end.monthNumber - opened.monthNumber)
        if (end.dayOfMonth < opened.dayOfMonth) totalMonths--
        if (totalMonths <= 0) return "< 1 mo"
        val years = totalMonths / 12
        val months = totalMonths % 12
        return when {
            years > 0 && months > 0 -> "${years}y ${months}m"
            years > 0 -> "${years}y"
            else -> "$months mo"
        }
    }

    /**
     * Human-readable perk reset countdown that avoids raw multi-year day counts like "1120 days".
     */
    fun formatResetWindow(daysUntilReset: Int): String = when {
        daysUntilReset <= 0 -> "Resets today"
        daysUntilReset == 1 -> "Resets tomorrow"
        daysUntilReset < 365 -> "Resets in $daysUntilReset days"
        else -> {
            val years = (daysUntilReset + 182) / 365
            if (years == 1) "Resets in ~1 yr" else "Resets in ~$years yrs"
        }
    }

    fun formatDaysUntil(n: Int): String = when {
        n == 0 -> "Today"
        n == 1 -> "Tomorrow"
        n > 1 -> "in $n days"
        n == -1 -> "Yesterday"
        n < -1 -> "${-n} days ago"
        else -> "Today"
    }

    fun formatEarnRate(r: RewardCategory): String {
        val mult = r.multiplier
        val numStr = if (mult == mult.toLong().toDouble()) {
            mult.toLong().toString()
        } else {
            val rounded = (mult * 100.0 + 0.5).toLong() / 100.0
            val s = rounded.toString()
            if (s.endsWith(".0")) s.dropLast(2) else s
        }
        return if (r.rateType.equals("percent", ignoreCase = true)) {
            "$numStr% cash"
        } else {
            "$numStr\u00D7 points"
        }
    }

    fun formatBps(bps: Int?, fallback: String = "—"): String {
        if (bps == null) return fallback
        val isNegative = bps < 0
        val absBps = bps.toLong().absoluteValue
        val whole = absBps / 100
        val frac = (absBps % 100).toInt()
        val sign = if (isNegative) "-" else ""
        return if (frac == 0) {
            "$sign$whole%"
        } else {
            val fracStr = frac.toString().padStart(2, '0')
            if (fracStr.endsWith("0")) {
                "$sign$whole.${fracStr.first()}%"
            } else {
                "$sign$whole.$fracStr%"
            }
        }
    }

    fun resolveCardholderName(
        profile: CreditCardProfile?,
        householdMembers: List<HouseholdMember>
    ): String? {
        if (profile == null) return null
        val byId = profile.strategy.cardholderMemberId?.let { id ->
            householdMembers.firstOrNull { it.id == id }?.name
        }
        return (byId ?: profile.strategy.cardholder)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun resolveAuthorizedUsers(
        profile: CreditCardProfile?,
        householdMembers: List<HouseholdMember>
    ): List<String> {
        if (profile == null) return emptyList()
        val ownerName = resolveCardholderName(profile, householdMembers)
        val ownerId = profile.strategy.cardholderMemberId
        val seenLower = mutableSetOf<String>()
        val result = mutableListOf<String>()

        for (memberId in profile.strategy.authorizedUserMemberIds) {
            if (ownerId != null && memberId == ownerId) continue
            val name = householdMembers.firstOrNull { it.id == memberId }?.name?.trim()
                ?.takeIf { it.isNotEmpty() } ?: continue
            if (ownerName != null && name.equals(ownerName, ignoreCase = true)) continue
            if (seenLower.add(name.lowercase())) result.add(name)
        }
        for (custom in profile.authorizedUsers) {
            val clean = custom.trim()
            if (clean.isEmpty()) continue
            if (ownerName != null && clean.equals(ownerName, ignoreCase = true)) continue
            if (seenLower.add(clean.lowercase())) result.add(clean)
        }
        return result
    }

    fun matchesSelectedPlayer(
        account: Account,
        selectedPlayer: String,
        householdMembers: List<HouseholdMember>
    ): Boolean = CreditCardStrategyEngine.matchesPlayer(account, selectedPlayer, householdMembers)
}
