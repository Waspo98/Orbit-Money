package app.overbay.orbit.data.model

import app.overbay.orbit.domain.Cents
import kotlinx.serialization.Serializable

@Serializable
enum class LoanInterestMode(
    val storageKey: String,
    val displayName: String,
    val shortDescription: String
) {
    STANDARD_MONTHLY(
        storageKey = "standard_monthly",
        displayName = "Standard Monthly",
        shortDescription = "Interest recalculated every payment from remaining balance"
    ),
    ANNUAL_RESET(
        storageKey = "annual_reset",
        displayName = "Annual Balance Reset",
        shortDescription = "Monthly interest locked once per year from your balance in the reset month"
    ),
    ZERO_INTEREST(
        storageKey = "zero_interest",
        displayName = "0% / Principal Only",
        shortDescription = "No interest charged; 100% of each payment lowers principal"
    ),
    DAILY_SIMPLE(
        storageKey = "daily_simple",
        displayName = "Daily Simple",
        shortDescription = "Interest accrues daily between payment dates (APR / 365)"
    ),
    FIXED_MANUAL(
        storageKey = "fixed_manual",
        displayName = "Fixed / Manual Split",
        shortDescription = "Enter or override principal and interest splits per payment"
    );

    companion object {
        fun fromStorage(raw: String?): LoanInterestMode {
            if (raw.isNullOrBlank()) return STANDARD_MONTHLY
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: STANDARD_MONTHLY
        }
    }
}

@Serializable
enum class LoanPaymentKind(val storageKey: String, val displayName: String) {
    REGULAR("regular", "Regular Payment"),
    EXTRA_PRINCIPAL("extra_principal", "Extra Principal");

    companion object {
        fun fromStorage(raw: String?): LoanPaymentKind {
            if (raw.isNullOrBlank()) return REGULAR
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: REGULAR
        }
    }
}

@Serializable
enum class LoanEntryStatus(val storageKey: String) {
    APPLIED("applied"),
    UNLINKED("unlinked");

    companion object {
        fun fromStorage(raw: String?): LoanEntryStatus {
            if (raw.isNullOrBlank()) return APPLIED
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: APPLIED
        }
    }
}

@Serializable
data class LoanAnnualResetOverride(
    val resetBalanceCents: Cents? = null,
    val aprBps: Int? = null,
    val monthlyInterestCents: Cents? = null,
    val notes: String? = null
)

@Serializable
data class LoanAutoMatchConfig(
    val enabled: Boolean = false,
    val fundingAccountId: Long? = null,
    val merchantContains: String = "",
    val minAmountCents: Cents? = null,
    val maxAmountCents: Cents? = null,
    val paymentKind: LoanPaymentKind = LoanPaymentKind.REGULAR
)

@Serializable
data class LoanPaymentEntry(
    val id: Long = 0L,
    val householdId: Long = 1L,
    val loanAccountId: Long,
    val sourceTransactionId: Long? = null,
    val status: LoanEntryStatus = LoanEntryStatus.APPLIED,
    val paymentKind: LoanPaymentKind = LoanPaymentKind.REGULAR,
    val matchSource: String = "user",
    val paymentDate: String, // YYYY-MM-DD
    val totalPaidCents: Cents = 0L,
    val principalCents: Cents = 0L,
    val interestCents: Cents = 0L,
    val escrowCents: Cents = 0L,
    val balanceAfterCents: Cents = 0L,
    val isUserOverride: Boolean = false,
    val notes: String? = null,
    val createdAt: String = "",
    val updatedAt: String = ""
) {
    val isRuleMatched: Boolean get() = matchSource.startsWith("rule:")
    val isApplied: Boolean get() = status == LoanEntryStatus.APPLIED
}

@Serializable
data class LoanProfile(
    val id: Long = 0L,
    val householdId: Long = 1L,
    val accountId: Long,
    val interestMode: LoanInterestMode = LoanInterestMode.STANDARD_MONTHLY,
    val openingBalanceCents: Cents = 0L,
    val startDate: String = "", // YYYY-MM-DD
    val aprBps: Int = 0, // Basis points (400 = 4.00%)
    val resetMonth: Int = 1, // 1..12 (January = 1)
    val scheduledPaymentCents: Cents = 0L,
    val paymentDayOfMonth: Int? = null,
    val escrowPortionCents: Cents = 0L,
    val lenderName: String? = null,
    val termMonths: Int? = null,
    val autoApplyPending: Boolean = false,
    val managedRuleId: Long? = null,
    val annualResetOverrides: Map<String, LoanAnnualResetOverride> = emptyMap(),
    val linkedHousingUpcomingIds: List<Long> = emptyList(),
    val notes: String? = null,
    val entries: List<LoanPaymentEntry> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = ""
)

data class LoanResetLockInfo(
    val periodYear: Int,
    val resetBalanceCents: Cents,
    val aprBps: Int,
    val lockedMonthlyInterestCents: Cents,
    val isOverridden: Boolean
)

data class LoanNextResetPreview(
    val periodYear: Int,
    val resetMonth: Int,
    val projectedResetBalanceCents: Cents,
    val projectedMonthlyInterestCents: Cents,
    val projectedMonthlyPrincipalCents: Cents
)

data class LoanReplayResult(
    val entries: List<LoanPaymentEntry>,
    val currentBalanceCents: Cents,
    val totalPrincipalPaidCents: Cents,
    val totalInterestPaidCents: Cents,
    val totalEscrowPaidCents: Cents,
    val ytdPrincipalPaidCents: Cents,
    val ytdInterestPaidCents: Cents,
    val activeResetLock: LoanResetLockInfo? = null,
    val nextResetPreview: LoanNextResetPreview? = null,
    val lastPaymentDate: String? = null,
    val pendingMatchedTransactions: List<Transaction> = emptyList()
) {
    val payoffProgressFraction: Float
        get() {
            val total = totalPrincipalPaidCents + currentBalanceCents
            if (total <= 0L) return if (currentBalanceCents == 0L) 1f else 0f
            return (totalPrincipalPaidCents.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}

data class LoanScheduleMonth(
    val monthIndex: Int,
    val paymentDate: String,
    val resetPeriodYear: Int,
    val startingBalanceCents: Cents,
    val paymentCents: Cents,
    val principalCents: Cents,
    val interestCents: Cents,
    val escrowCents: Cents,
    val endingBalanceCents: Cents,
    val lockedMonthlyInterestCents: Cents? = null
)

data class LoanScheduleYear(
    val year: Int,
    val startingBalanceCents: Cents,
    val endingBalanceCents: Cents,
    val totalPaidCents: Cents,
    val principalCents: Cents,
    val interestCents: Cents,
    val escrowCents: Cents,
    val lockedMonthlyInterestCents: Cents? = null,
    val paymentCount: Int
)

data class LoanAmortizationSchedule(
    val months: List<LoanScheduleMonth>,
    val years: List<LoanScheduleYear>,
    val payoffDate: String?,
    val totalRemainingInterestCents: Cents,
    val totalRemainingPaymentsCents: Cents,
    val monthsRemaining: Int,
    val negativeAmortization: Boolean
)

data class LoanWhatIfResult(
    val baselinePayoffDate: String?,
    val acceleratedPayoffDate: String?,
    val baselineMonthsRemaining: Int,
    val acceleratedMonthsRemaining: Int,
    val monthsSaved: Int,
    val baselineInterestCents: Cents,
    val acceleratedInterestCents: Cents,
    val interestSavedCents: Cents,
    val schedule: LoanAmortizationSchedule
)
