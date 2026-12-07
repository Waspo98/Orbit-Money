package app.overbay.orbit.domain

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.CreditCardStrategy
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.Transaction
import kotlinx.datetime.LocalDate

enum class CardSubHistoryStatus {
    NONE,
    IN_PROGRESS,
    SPEND_MET,
    EARNED,
    EXPIRED
}

data class CardHistoryEntry(
    val accountId: Long,
    val cardTitle: String,
    val issuerName: String?,
    val last4: String?,
    val cardholder: String?,
    val openedDate: String?,
    val closedDate: String?,
    val isClosed: Boolean,
    val isArchived: Boolean,
    val isBusinessCard: Boolean,
    val countsToward524: Boolean,
    val productChangedFrom: String?,
    val dropOff524Date: String?,
    val isIn524Window: Boolean,
    val subStatus: CardSubHistoryStatus,
    val subRewardText: String?,
    val subEstimatedValueCents: Cents?,
    val subReceivedDate: String?,
    val subProgress: SubProgressSummary?,
    val subEligibility: SubEligibilityInfo?
)

data class CardHistorySummary(
    val entries: List<CardHistoryEntry> = emptyList(),
    val totalCardCount: Int = 0,
    val closedCardCount: Int = 0,
    val earnedSubCount: Int = 0,
    val activeSubCount: Int = 0,
    val missingOpenedDateCount: Int = 0
)

/**
 * Pure domain engine projecting complete credit card account history (opening dates,
 * closed/archived cards, product changes, and welcome bonus status/eligibility) without
 * hiding earned bonuses after 90 days or requiring a historical minimum-spend target.
 */
object CreditCardHistoryEngine {

    fun summarize(
        accounts: List<Account>,
        transactions: List<Transaction>,
        selectedPlayer: String = CreditCardStrategyEngine.ALL_PLAYERS,
        today: LocalDate = LocalDateUtils.todayLocalDate(),
        householdMembers: List<HouseholdMember> = emptyList()
    ): CardHistorySummary {
        val memberMap = householdMembers.associateBy { it.id }
        val cutoff524 = LocalDateUtils.addMonthsClamped(today, -24)

        val scopedCredits = accounts.filter { acct ->
            acct.type == AccountType.CREDIT &&
                CreditCardStrategyEngine.matchesPlayer(acct, selectedPlayer, householdMembers)
        }

        val entries = scopedCredits.map { account ->
            val profile = account.creditCardProfile
            val strat = profile?.strategy ?: CreditCardStrategy()
            val cardTitle = profile?.cardName?.takeIf { it.isNotBlank() } ?: account.name
            val issuer = account.institution?.takeIf { it.isNotBlank() }
                ?: profile?.issuerName?.takeIf { it.isNotBlank() }
            val openedIso = strat.openedDate?.trim()?.takeIf { it.isNotBlank() }
            val closedIso = strat.closedDate?.trim()?.takeIf { it.isNotBlank() }
            val parsedOpened = LocalDateUtils.parseIsoDate(openedIso)
            val isClosed = account.isArchived || closedIso != null

            val dropOff524Date = if (parsedOpened != null && strat.countsToward524) {
                LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(parsedOpened, 24))
            } else null
            val isIn524Window = parsedOpened != null &&
                strat.countsToward524 &&
                parsedOpened > cutoff524 &&
                parsedOpened <= today

            val subProgress = CreditCardStrategyEngine.computeSubProgress(
                account = account,
                transactions = transactions,
                today = today,
                householdMembers = householdMembers
            )
            val subEligibility = profile?.let {
                CreditCardStrategyEngine.computeSubEligibility(it, today)
            }
            val subReceivedIso = strat.subReceivedDate?.trim()?.takeIf { it.isNotBlank() }
            val subRewardText = strat.subRewardText?.trim()?.takeIf { it.isNotBlank() }
            val subStatus = resolveSubStatus(strat, subReceivedIso, subRewardText, subProgress)

            CardHistoryEntry(
                accountId = account.id,
                cardTitle = cardTitle,
                issuerName = issuer,
                last4 = account.accountNumberLast4?.takeIf { it.isNotBlank() },
                cardholder = CreditCardStrategyEngine.resolveCardholderName(strat, memberMap),
                openedDate = openedIso,
                closedDate = closedIso,
                isClosed = isClosed,
                isArchived = account.isArchived,
                isBusinessCard = strat.isBusinessCard,
                countsToward524 = strat.countsToward524,
                productChangedFrom = strat.productChangedFrom?.trim()?.takeIf { it.isNotBlank() },
                dropOff524Date = dropOff524Date,
                isIn524Window = isIn524Window,
                subStatus = subStatus,
                subRewardText = subRewardText,
                subEstimatedValueCents = strat.subEstimatedValueCents,
                subReceivedDate = subReceivedIso,
                subProgress = subProgress,
                subEligibility = subEligibility
            )
        }.sortedWith(
            compareBy<CardHistoryEntry> { it.openedDate == null }
                .thenByDescending { it.openedDate ?: "" }
                .thenBy { it.cardTitle.lowercase() }
        )

        return CardHistorySummary(
            entries = entries,
            totalCardCount = entries.size,
            closedCardCount = entries.count { it.isClosed },
            earnedSubCount = entries.count { it.subStatus == CardSubHistoryStatus.EARNED },
            activeSubCount = entries.count {
                it.subStatus == CardSubHistoryStatus.IN_PROGRESS || it.subStatus == CardSubHistoryStatus.SPEND_MET
            },
            missingOpenedDateCount = entries.count { !it.isClosed && it.openedDate == null }
        )
    }

    fun resolveSubStatus(
        strategy: CreditCardStrategy,
        subReceivedIso: String? = strategy.subReceivedDate?.trim()?.takeIf { it.isNotBlank() },
        subRewardText: String? = strategy.subRewardText?.trim()?.takeIf { it.isNotBlank() },
        subProgress: SubProgressSummary? = null
    ): CardSubHistoryStatus = when {
        subReceivedIso != null || strategy.subCompleted -> CardSubHistoryStatus.EARNED
        subProgress?.status == SubTrackerStatus.RECEIVED -> CardSubHistoryStatus.EARNED
        subProgress?.status == SubTrackerStatus.SPEND_MET -> CardSubHistoryStatus.SPEND_MET
        subProgress?.status == SubTrackerStatus.EXPIRED -> CardSubHistoryStatus.EXPIRED
        subProgress != null -> CardSubHistoryStatus.IN_PROGRESS
        (strategy.subTargetSpendCents ?: 0L) > 0L || subRewardText != null -> CardSubHistoryStatus.IN_PROGRESS
        else -> CardSubHistoryStatus.NONE
    }
}
