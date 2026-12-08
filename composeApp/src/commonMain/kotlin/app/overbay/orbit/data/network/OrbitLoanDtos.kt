package app.overbay.orbit.data.network

import app.overbay.orbit.data.model.LoanAnnualResetOverride
import app.overbay.orbit.data.model.LoanAutoMatchConfig
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.domain.Cents
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoanAnnualResetOverrideWireDto(
    @SerialName("resetBalanceCents") val resetBalanceCents: Long? = null,
    @SerialName("aprBps") val aprBps: Int? = null,
    @SerialName("monthlyInterestCents") val monthlyInterestCents: Long? = null,
    val notes: String? = null
) {
    fun toDomain(): LoanAnnualResetOverride = LoanAnnualResetOverride(
        resetBalanceCents = resetBalanceCents,
        aprBps = aprBps,
        monthlyInterestCents = monthlyInterestCents,
        notes = notes
    )
}

@Serializable
data class LoanPaymentEntryDto(
    val id: Long = 0L,
    @SerialName("loan_account_id") val loanAccountId: Long = 0L,
    @SerialName("source_transaction_id") val sourceTransactionId: Long? = null,
    val status: String = "applied",
    @SerialName("payment_kind") val paymentKind: String = "regular",
    @SerialName("match_source") val matchSource: String = "user",
    @SerialName("payment_date") val paymentDate: String = "",
    @SerialName("total_paid_cents") val totalPaidCents: Long = 0L,
    @SerialName("principal_cents") val principalCents: Long = 0L,
    @SerialName("interest_cents") val interestCents: Long = 0L,
    @SerialName("escrow_cents") val escrowCents: Long = 0L,
    @SerialName("balance_after_cents") val balanceAfterCents: Long = 0L,
    @SerialName("is_user_override") @Serializable(with = FlexibleBooleanSerializer::class) val isUserOverride: Boolean = false,
    val notes: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
) {
    fun toDomain(): LoanPaymentEntry = LoanPaymentEntry(
        id = id,
        loanAccountId = loanAccountId,
        sourceTransactionId = sourceTransactionId,
        status = LoanEntryStatus.fromStorage(status),
        paymentKind = LoanPaymentKind.fromStorage(paymentKind),
        matchSource = matchSource,
        paymentDate = paymentDate,
        totalPaidCents = totalPaidCents,
        principalCents = principalCents,
        interestCents = interestCents,
        escrowCents = escrowCents,
        balanceAfterCents = balanceAfterCents,
        isUserOverride = isUserOverride,
        notes = notes,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@Serializable
data class LoanProfileDto(
    val id: Long = 0L,
    @SerialName("account_id") val accountId: Long = 0L,
    @SerialName("interest_mode") val interestMode: String = "standard_monthly",
    @SerialName("opening_balance_cents") val openingBalanceCents: Long = 0L,
    @SerialName("start_date") val startDate: String = "",
    @SerialName("apr_bps") val aprBps: Int = 0,
    @SerialName("reset_month") val resetMonth: Int = 1,
    @SerialName("scheduled_payment_cents") val scheduledPaymentCents: Long = 0L,
    @SerialName("payment_day_of_month") val paymentDayOfMonth: Int? = null,
    @SerialName("escrow_portion_cents") val escrowPortionCents: Long = 0L,
    @SerialName("lender_name") val lenderName: String? = null,
    @SerialName("term_months") val termMonths: Int? = null,
    @SerialName("auto_apply_pending") @Serializable(with = FlexibleBooleanSerializer::class) val autoApplyPending: Boolean = false,
    @SerialName("managed_rule_id") val managedRuleId: Long? = null,
    @SerialName("annual_reset_overrides") val annualResetOverrides: Map<String, LoanAnnualResetOverrideWireDto> = emptyMap(),
    @SerialName("linked_housing_upcoming_ids") val linkedHousingUpcomingIds: List<Long> = emptyList(),
    val notes: String? = null,
    val entries: List<LoanPaymentEntryDto> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
) {
    fun toDomain(): LoanProfile = LoanProfile(
        id = id,
        accountId = accountId,
        interestMode = LoanInterestMode.fromStorage(interestMode),
        openingBalanceCents = openingBalanceCents,
        startDate = startDate,
        aprBps = aprBps,
        resetMonth = resetMonth.coerceIn(1, 12),
        scheduledPaymentCents = scheduledPaymentCents,
        paymentDayOfMonth = paymentDayOfMonth,
        escrowPortionCents = escrowPortionCents,
        lenderName = lenderName,
        termMonths = termMonths,
        autoApplyPending = autoApplyPending,
        managedRuleId = managedRuleId,
        annualResetOverrides = annualResetOverrides.mapValues { it.value.toDomain() },
        linkedHousingUpcomingIds = linkedHousingUpcomingIds,
        notes = notes,
        entries = entries.map { it.toDomain() },
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@Serializable
data class LoanAutoMatchWireDto(
    val enabled: Boolean = false,
    @SerialName("funding_account_id") val fundingAccountId: Long? = null,
    @SerialName("merchant_contains") val merchantContains: String = "",
    @SerialName("min_amount_cents") val minAmountCents: Long? = null,
    @SerialName("max_amount_cents") val maxAmountCents: Long? = null,
    @SerialName("payment_kind") val paymentKind: String = "regular"
)

@Serializable
data class LoanProfileUpsertRequestDto(
    @SerialName("interest_mode") val interestMode: String,
    @SerialName("opening_balance_cents") val openingBalanceCents: Long,
    @SerialName("start_date") val startDate: String,
    @SerialName("apr_bps") val aprBps: Int,
    @SerialName("reset_month") val resetMonth: Int,
    @SerialName("scheduled_payment_cents") val scheduledPaymentCents: Long,
    @SerialName("payment_day_of_month") val paymentDayOfMonth: Int? = null,
    @SerialName("escrow_portion_cents") val escrowPortionCents: Long = 0L,
    @SerialName("lender_name") val lenderName: String? = null,
    @SerialName("term_months") val termMonths: Int? = null,
    @SerialName("auto_apply_pending") val autoApplyPending: Boolean = false,
    @SerialName("managed_rule_id") val managedRuleId: Long? = null,
    @SerialName("annual_reset_overrides") val annualResetOverrides: Map<String, LoanAnnualResetOverrideWireDto> = emptyMap(),
    @SerialName("linked_housing_upcoming_ids") val linkedHousingUpcomingIds: List<Long> = emptyList(),
    val notes: String? = null,
    @SerialName("auto_match") val autoMatch: LoanAutoMatchWireDto? = null
)

@Serializable
data class LoanPaymentUpsertRequestDto(
    @SerialName("source_transaction_id") val sourceTransactionId: Long? = null,
    @SerialName("payment_kind") val paymentKind: String = "regular",
    @SerialName("payment_date") val paymentDate: String,
    @SerialName("total_paid_cents") val totalPaidCents: Long,
    @SerialName("principal_cents") val principalCents: Long = 0L,
    @SerialName("interest_cents") val interestCents: Long = 0L,
    @SerialName("escrow_cents") val escrowCents: Long = 0L,
    @SerialName("is_user_override") val isUserOverride: Boolean = false,
    val notes: String? = null
)

@Serializable
data class LoanProfileMutationResponseDto(
    val success: Boolean = true,
    val profile: LoanProfileDto? = null,
    val entry: LoanPaymentEntryDto? = null,
    @SerialName("current_balance_cents") val currentBalanceCents: Long? = null
)

private fun LoanProfile.toUpsertRequest(autoMatch: LoanAutoMatchConfig? = null): LoanProfileUpsertRequestDto =
    LoanProfileUpsertRequestDto(
        interestMode = interestMode.storageKey,
        openingBalanceCents = openingBalanceCents,
        startDate = startDate,
        aprBps = aprBps,
        resetMonth = resetMonth.coerceIn(1, 12),
        scheduledPaymentCents = scheduledPaymentCents,
        paymentDayOfMonth = paymentDayOfMonth,
        escrowPortionCents = escrowPortionCents,
        lenderName = lenderName,
        termMonths = termMonths,
        autoApplyPending = autoApplyPending,
        managedRuleId = managedRuleId,
        annualResetOverrides = annualResetOverrides.mapValues { (_, v) ->
            LoanAnnualResetOverrideWireDto(
                resetBalanceCents = v.resetBalanceCents,
                aprBps = v.aprBps,
                monthlyInterestCents = v.monthlyInterestCents,
                notes = v.notes
            )
        },
        linkedHousingUpcomingIds = linkedHousingUpcomingIds,
        notes = notes,
        autoMatch = autoMatch?.let { cfg ->
            LoanAutoMatchWireDto(
                enabled = cfg.enabled,
                fundingAccountId = cfg.fundingAccountId,
                merchantContains = cfg.merchantContains,
                minAmountCents = cfg.minAmountCents,
                maxAmountCents = cfg.maxAmountCents,
                paymentKind = cfg.paymentKind.storageKey
            )
        }
    )

suspend fun OrbitApiClient.saveLoanProfileRemote(
    accountId: Long,
    profile: LoanProfile,
    autoMatch: LoanAutoMatchConfig? = null
): Result<Pair<LoanProfile, Cents?>> = runCatching {
    val res = client.put(url("/api/accounts/$accountId/loan-profile")) {
        contentType(ContentType.Application.Json)
        sessionCookie?.let { header("Cookie", it) }
        setBody(profile.toUpsertRequest(autoMatch))
    }
    extractSessionCookie(res); ensureSuccess(res)
    val body = res.body<LoanProfileMutationResponseDto>()
    val saved = body.profile?.toDomain() ?: profile
    saved to body.currentBalanceCents
}

suspend fun OrbitApiClient.deleteLoanProfileRemote(accountId: Long): Result<Boolean> = runCatching {
    val res = client.delete(url("/api/accounts/$accountId/loan-profile")) {
        sessionCookie?.let { header("Cookie", it) }
    }
    extractSessionCookie(res); ensureSuccess(res)
    res.status.isSuccess()
}

suspend fun OrbitApiClient.createOrLinkLoanPaymentRemote(
    loanAccountId: Long,
    request: LoanPaymentUpsertRequestDto
): Result<Pair<LoanProfile, Cents?>> = runCatching {
    val res = client.post(url("/api/accounts/$loanAccountId/loan-payments")) {
        contentType(ContentType.Application.Json)
        sessionCookie?.let { header("Cookie", it) }
        setBody(request)
    }
    extractSessionCookie(res); ensureSuccess(res)
    val body = res.body<LoanProfileMutationResponseDto>()
    (body.profile?.toDomain() ?: error("Missing profile in response")) to body.currentBalanceCents
}

suspend fun OrbitApiClient.updateLoanPaymentRemote(
    loanAccountId: Long,
    entryId: Long,
    request: LoanPaymentUpsertRequestDto
): Result<Pair<LoanProfile, Cents?>> = runCatching {
    val res = client.put(url("/api/accounts/$loanAccountId/loan-payments/$entryId")) {
        contentType(ContentType.Application.Json)
        sessionCookie?.let { header("Cookie", it) }
        setBody(request)
    }
    extractSessionCookie(res); ensureSuccess(res)
    val body = res.body<LoanProfileMutationResponseDto>()
    (body.profile?.toDomain() ?: error("Missing profile in response")) to body.currentBalanceCents
}

suspend fun OrbitApiClient.deleteOrUnlinkLoanPaymentRemote(
    loanAccountId: Long,
    entryId: Long
): Result<Pair<LoanProfile, Cents?>> = runCatching {
    val res = client.delete(url("/api/accounts/$loanAccountId/loan-payments/$entryId")) {
        sessionCookie?.let { header("Cookie", it) }
    }
    extractSessionCookie(res); ensureSuccess(res)
    val body = res.body<LoanProfileMutationResponseDto>()
    (body.profile?.toDomain() ?: error("Missing profile in response")) to body.currentBalanceCents
}
