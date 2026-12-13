package app.overbay.orbit.data.engine

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.CategoryBudget
import app.overbay.orbit.data.model.CategorySortOption
import app.overbay.orbit.data.model.DashboardWidgetConfig
import app.overbay.orbit.data.model.Goal
import app.overbay.orbit.data.model.HouseholdInfo
import app.overbay.orbit.data.model.MhaTaxProfile
import app.overbay.orbit.data.model.NotificationPreferencesConfig
import app.overbay.orbit.data.model.OrbitAccentColorMode
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.data.model.OrbitThemeMode
import app.overbay.orbit.data.model.OrbitThemePreset
import app.overbay.orbit.data.model.OrbitWorkspaceSnapshot
import app.overbay.orbit.theme.normalizeAccentHex
import app.overbay.orbit.data.model.StorageMode
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.network.AccountDto
import app.overbay.orbit.data.network.CategoryDto
import app.overbay.orbit.data.network.GoalDto
import app.overbay.orbit.data.network.OrbitApiClient
import app.overbay.orbit.data.network.RuleWireMapper
import app.overbay.orbit.data.network.TransactionDto
import app.overbay.orbit.data.network.UpcomingItemDto
import app.overbay.orbit.data.network.*
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.util.PlatformRuntime
import app.overbay.orbit.util.PlatformStorage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/**
 * Storage engine communicating with the self-hosted Express API endpoints.
 * Caches the complete OrbitWorkspaceSnapshot locally via PlatformStorage so cold app starts
 * take 0ms and data remains readable offline.
 */
class SelfHostedApiEngine(
    val apiClient: OrbitApiClient,
    private val storage: PlatformStorage,
    private val preferencesProvider: () -> OrbitPreferences = { OrbitPreferences(storageMode = StorageMode.SELF_HOSTED) }
) : OrbitStorageEngine {

    override val mode: StorageMode = StorageMode.SELF_HOSTED

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private inline fun <reified T> JsonObject.prefOr(key: String, fallback: T): T {
        val elem = this[key] ?: return fallback
        return runCatching { json.decodeFromJsonElement<T>(elem) }.getOrDefault(fallback)
    }

    override suspend fun loadSnapshot(): OrbitWorkspaceSnapshot = loadSnapshot(preFetchedMe = null)

    internal suspend fun loadSnapshot(preFetchedMe: AuthMeResponseDto?): OrbitWorkspaceSnapshot {
        // Attempt network fetch first; fall back to local offline cache preserving current preferences
        val currentPrefs = preferencesProvider().copy(storageMode = StorageMode.SELF_HOSTED)
        return try {
            fetchRemoteSnapshot(currentPrefs, preFetchedMe).also { freshSnapshot ->
                saveSnapshot(freshSnapshot)
            }
        } catch (_: Throwable) {
            loadCachedSnapshot()?.copy(preferences = currentPrefs)
                ?: OrbitWorkspaceSnapshot.empty().copy(preferences = currentPrefs)
        }
    }

    private suspend fun fetchRemoteSnapshot(
        currentPrefs: OrbitPreferences,
        preFetchedMe: AuthMeResponseDto? = null
    ): OrbitWorkspaceSnapshot = coroutineScope {
        val accountsDeferred = async { apiClient.getAccounts().getOrThrow() }
        val balanceRecordsDeferred = async { apiClient.getAllAccountBalanceRecords().getOrNull() ?: emptyList() }
        val transactionsDeferred = async { apiClient.getAllTransactions().getOrThrow() }
        val categoriesDeferred = async { apiClient.getCategories().getOrThrow() }
        val budgetsDeferred = async { apiClient.getBudgets("").getOrNull() }
        val goalsDeferred = async { apiClient.getGoals().getOrNull() ?: emptyList() }
        val rulesDeferred = async { apiClient.getRules().getOrNull() ?: emptyList() }
        val upcomingDeferred = async { apiClient.getUpcomingFull().getOrNull() }
        val householdDeferred = async { apiClient.getHousehold().getOrNull() }
        val mhaDeferred = async { apiClient.getMhaOverview().getOrNull() }
        val authMeDeferred = if (preFetchedMe != null) null else async { apiClient.getMe().getOrNull() }
        val sharingDeferred = async { apiClient.getHouseholdSharingRemote().getOrNull() }
        val remotePrefsDeferred = async { apiClient.getRemotePreferences().getOrNull() }

        val accountsDto = accountsDeferred.await()
        val txDtos = transactionsDeferred.await()
        val categoriesDto = categoriesDeferred.await()
        val budgetsDto = budgetsDeferred.await()
        val goalsDto = goalsDeferred.await()
        val rulesDto = rulesDeferred.await()
        val upcomingFull = upcomingDeferred.await()
        val householdDto = householdDeferred.await()
        val mhaDto = mhaDeferred.await()
        val authMe = preFetchedMe ?: authMeDeferred?.await()
        val sharing = sharingDeferred.await()
        val remotePrefs = remotePrefsDeferred.await()

        val accounts = accountsDto.map { it.toDomain() }
        val categories = categoriesDto.map { it.toDomain() }
        val accountsById = accounts.associateBy { it.id }
        val categoriesById = categories.associateBy { it.id }

        val transactions = txDtos.map { dto ->
            val tx = dto.toDomain()
            val cat = tx.effectiveCategoryId?.let { categoriesById[it] }
            tx.copy(
                accountName = tx.accountName.ifBlank { accountsById[tx.accountId]?.name ?: "" },
                categoryName = tx.categoryName ?: cat?.name,
                categoryColor = tx.categoryColor ?: cat?.color,
                categoryIcon = tx.categoryIcon ?: cat?.icon
            )
        }

        val members = householdDto?.members?.map { it.toDomain() } ?: emptyList()
        val memberRetirementLinks = members.flatMap { it.retirementAccounts }

        val upcomingItems = upcomingFull?.items?.map { it.toDomain() }
            ?: apiClient.getUpcoming().getOrNull()?.map { it.toDomain() }
            ?: emptyList()
        val upcomingOccurrences = upcomingFull?.occurrences?.map { it.toDomain() } ?: emptyList()
        val upcomingSuggestions = upcomingFull?.suggestions?.map { it.toDomain() } ?: emptyList()

        val creditCardProfiles = accounts.mapNotNull { it.creditCardProfile }
        val loanProfiles = accounts.mapNotNull { it.loanProfile }
        val loanPaymentEntries = loanProfiles.flatMap { it.entries }
        val incomeRecords = runCatching { householdDto?.records?.map { it.toDomain() } }.getOrNull() ?: emptyList()
        val retirementAccountLinks = runCatching { householdDto?.retirementAccounts?.map { it.toDomain(it.memberId) } }
            .getOrNull()?.ifEmpty { null } ?: memberRetirementLinks

        val remoteHandledIds = remotePrefs?.prefOr<List<Long>?>("handledReviewTransactionIds", null)
        val mergedHandledIds = if (remotePrefs != null) {
            (remoteHandledIds.orEmpty() + currentPrefs.handledReviewTransactionIds).distinct()
        } else {
            currentPrefs.handledReviewTransactionIds
        }
        if (remotePrefs != null && mergedHandledIds.size > remoteHandledIds.orEmpty().distinct().size) {
            runCatching {
                apiClient.putRemotePreferences(
                    mapOf("handledReviewTransactionIds" to json.encodeToJsonElement(mergedHandledIds))
                )
            }
        }

        val resolvedPrefs = currentPrefs.copy(
            mhaTrackerEnabled = mhaDto?.enabled ?: currentPrefs.mhaTrackerEnabled,
            cardRewardsToolsEnabled = remotePrefs?.prefOr<Boolean?>("cardRewardsToolsEnabled", currentPrefs.cardRewardsToolsEnabled) ?: currentPrefs.cardRewardsToolsEnabled,
            themePreset = remotePrefs?.prefOr<String?>("themePreset", null)?.let { name ->
                OrbitThemePreset.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            } ?: currentPrefs.themePreset,
            themeMode = remotePrefs?.prefOr<String?>("themeMode", null)?.let { name ->
                OrbitThemeMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            } ?: currentPrefs.themeMode,
            amoledDarkMode = remotePrefs?.prefOr("amoledDarkMode", currentPrefs.amoledDarkMode) ?: currentPrefs.amoledDarkMode,
            useCustomTheme = remotePrefs?.prefOr("useCustomTheme", currentPrefs.useCustomTheme) ?: currentPrefs.useCustomTheme,
            customAccentHex = if (remotePrefs != null && "customAccentHex" in remotePrefs) {
                normalizeAccentHex(remotePrefs.prefOr<String?>("customAccentHex", null))
            } else {
                currentPrefs.customAccentHex
            },
            accentColorMode = remotePrefs?.prefOr<String?>("accentColorMode", null)?.let { name ->
                OrbitAccentColorMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            } ?: currentPrefs.accentColorMode,
            hiddenRouteNames = remotePrefs?.prefOr("hiddenRouteNames", currentPrefs.hiddenRouteNames) ?: currentPrefs.hiddenRouteNames,
            moreRouteOrder = remotePrefs?.prefOr("moreRouteOrder", currentPrefs.moreRouteOrder) ?: currentPrefs.moreRouteOrder,
            budgetSortOption = remotePrefs?.prefOr<String?>("budgetSortOption", null)?.let { name ->
                CategorySortOption.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            } ?: currentPrefs.budgetSortOption,
            dashboardWidgets = remotePrefs?.prefOr("dashboardWidgets", currentPrefs.dashboardWidgets) ?: currentPrefs.dashboardWidgets,
            cardPerksWidgets = remotePrefs?.prefOr("cardPerksWidgets", currentPrefs.cardPerksWidgets) ?: currentPrefs.cardPerksWidgets,
            handledReviewTransactionIds = mergedHandledIds,
            dismissedEmptyWorkspaceCard = remotePrefs?.prefOr("dismissedEmptyWorkspaceCard", currentPrefs.dismissedEmptyWorkspaceCard) ?: currentPrefs.dismissedEmptyWorkspaceCard,
            dashboardHiddenBiggestIds = remotePrefs?.prefOr("dashboardHiddenBiggestIds", currentPrefs.dashboardHiddenBiggestIds) ?: currentPrefs.dashboardHiddenBiggestIds,
            dashboardFocusedGoalId = remotePrefs?.prefOr("dashboardFocusedGoalId", currentPrefs.dashboardFocusedGoalId),
            dashboardRetirementAge = remotePrefs?.prefOr("dashboardRetirementAge", currentPrefs.dashboardRetirementAge) ?: currentPrefs.dashboardRetirementAge,
            dashboardRetirementPreset = remotePrefs?.prefOr("dashboardRetirementPreset", currentPrefs.dashboardRetirementPreset) ?: currentPrefs.dashboardRetirementPreset,
            accountGroupWideSpans = remotePrefs?.prefOr("accountGroupWideSpans", currentPrefs.accountGroupWideSpans) ?: currentPrefs.accountGroupWideSpans,
            dismissedRecurringKeys = remotePrefs?.prefOr("dismissedRecurringKeys", currentPrefs.dismissedRecurringKeys) ?: currentPrefs.dismissedRecurringKeys,
            mutedSimpleFinAccounts = remotePrefs?.prefOr("mutedSimpleFinAccounts", currentPrefs.mutedSimpleFinAccounts) ?: currentPrefs.mutedSimpleFinAccounts,
            dismissedClosurePrompts = remotePrefs?.prefOr("dismissedClosurePrompts", currentPrefs.dismissedClosurePrompts) ?: currentPrefs.dismissedClosurePrompts,
            accountInstitutionLogoOverrides = remotePrefs?.prefOr("accountInstitutionLogoOverrides", currentPrefs.accountInstitutionLogoOverrides) ?: currentPrefs.accountInstitutionLogoOverrides,
            includeHsaInRetirementRate = remotePrefs?.prefOr("includeHsaInRetirementRate", currentPrefs.includeHsaInRetirementRate) ?: currentPrefs.includeHsaInRetirementRate,
            retirementIncludedAccountIds = if (remotePrefs != null) {
                remotePrefs.prefOr<List<Long>?>("retirementIncludedAccountIds", currentPrefs.retirementIncludedAccountIds)
            } else currentPrefs.retirementIncludedAccountIds,
            notificationPreferences = remotePrefs?.prefOr("notificationPreferences", currentPrefs.notificationPreferences) ?: currentPrefs.notificationPreferences,
            transactionPinnedActions = remotePrefs?.prefOr("transactionPinnedActions", currentPrefs.transactionPinnedActions) ?: currentPrefs.transactionPinnedActions,
            transactionActionOrder = remotePrefs?.prefOr("transactionActionOrder", currentPrefs.transactionActionOrder) ?: currentPrefs.transactionActionOrder,
            isSharedNonOwnerSession = sharing != null && sharing.currentUserRole != "owner",
            isReadOnlySession = sharing != null && sharing.currentUserAccessLevel == "read",
            sharedSessionCachedAtEpochMs = Clock.System.now().toEpochMilliseconds()
        )

        val logoOverrides = resolvedPrefs.accountInstitutionLogoOverrides
        val mergedAccounts = if (logoOverrides.isEmpty()) accounts else accounts.map { acct ->
            val currentLogo = acct.institutionLogo
            if (currentLogo != null && (currentLogo.status == "manual" || currentLogo.status == "hidden")) {
                acct
            } else {
                val override = logoOverrides[acct.resolvedInstitutionLogoKey]
                    ?: logoOverrides["inst:acct-${acct.id}"]
                if (override != null) acct.copy(institutionLogo = override) else acct
            }
        }

        OrbitWorkspaceSnapshot(
            schemaVersion = OrbitWorkspaceSnapshot.CURRENT_SCHEMA_VERSION,
            exportedAt = "",
            household = HouseholdInfo(
                id = authMe?.household?.id ?: 1L,
                name = authMe?.household?.name ?: "My Household"
            ),
            members = members,
            shares = sharing?.shares ?: emptyList(),
            accounts = mergedAccounts,
            creditCardProfiles = creditCardProfiles,
            loanProfiles = loanProfiles,
            loanPaymentEntries = loanPaymentEntries,
            balanceRecords = balanceRecordsDeferred.await(),
            categories = categories,
            transactions = transactions,
            budgets = budgetsDto?.toDomainList() ?: emptyList(),
            goals = goalsDto.map { it.toDomain() },
            rules = rulesDto.map { it.toDomain() },
            upcomingItems = upcomingItems,
            upcomingOccurrences = upcomingOccurrences,
            upcomingSuggestions = upcomingSuggestions,
            incomeRecords = incomeRecords,
            retirementAccountLinks = retirementAccountLinks,
            importBatches = emptyList(),
            preferences = resolvedPrefs,
            mhaTaxProfile = mhaDto?.taxProfile?.toDomain() ?: MhaTaxProfile()
        )
    }

    internal fun loadCachedSnapshot(): OrbitWorkspaceSnapshot? {
        if (PlatformRuntime.isWeb) return null
        val raw = storage.loadString(CACHE_SNAPSHOT_KEY) ?: return null
        return runCatching {
            json.decodeFromString(OrbitWorkspaceSnapshot.serializer(), raw)
        }.getOrNull()
    }

    override suspend fun saveSnapshot(snapshot: OrbitWorkspaceSnapshot) {
        if (PlatformRuntime.isWeb) {
            // Avoid synchronous multi-MB localStorage JSON freezes on the single Wasm UI thread;
            // self-hosted Web reads directly from the same-origin Express backend.
            if (storage.exists(CACHE_SNAPSHOT_KEY)) {
                storage.delete(CACHE_SNAPSHOT_KEY)
            }
            return
        }
        // Saves locally for offline resilience and fast cold-start on native devices
        val encoded = json.encodeToString(OrbitWorkspaceSnapshot.serializer(), snapshot)
        storage.saveString(CACHE_SNAPSHOT_KEY, encoded)
    }

    private var lastSyncedSnapshot: OrbitWorkspaceSnapshot? = null

    internal fun consumeLastSyncedSnapshot(): OrbitWorkspaceSnapshot? =
        lastSyncedSnapshot.also { lastSyncedSnapshot = null }

    override suspend fun sync(force: Boolean): SyncResult {
        return try {
            val simpleFinRes = apiClient.triggerSimpleFinSync().getOrNull()
            val fresh = fetchRemoteSnapshot(preferencesProvider().copy(storageMode = StorageMode.SELF_HOSTED))
            saveSnapshot(fresh)
            lastSyncedSnapshot = fresh
            val suffix = if (simpleFinRes != null && simpleFinRes.transactionsInserted > 0) {
                " (${simpleFinRes.transactionsInserted} new SimpleFIN transactions)"
            } else {
                ""
            }
            SyncResult.Success(
                message = "Synced ${fresh.accounts.size} accounts and ${fresh.transactions.size} transactions$suffix",
                newTransactionsCount = simpleFinRes?.transactionsInserted ?: 0,
                newAccountsCount = simpleFinRes?.accountsCreated ?: 0
            )
        } catch (e: Throwable) {
            SyncResult.Error("Remote sync failed: ${e.message}", e)
        }
    }

    override suspend fun clear() {
        storage.delete(CACHE_SNAPSHOT_KEY)
    }

    override suspend fun pushTransaction(transaction: Transaction): Result<Transaction> {
        val dto = TransactionDto(
            id = transaction.id,
            accountId = transaction.accountId,
            date = transaction.effectiveDate,
            amount = MoneyUtils.centsToDollars(transaction.effectiveAmountCents),
            merchant = transaction.effectiveMerchant,
            categoryId = transaction.effectiveCategoryId,
            isTransfer = transaction.effectiveIsTransfer,
            isIgnored = transaction.effectiveIsIgnored,
            originalMerchant = transaction.originalMerchant,
            originalDescription = transaction.originalDescription,
            originalCategoryId = transaction.originalCategoryId,
            editedMerchant = transaction.editedMerchant,
            editedCategoryId = transaction.editedCategoryId,
            mhaEligible = if (transaction.editedMhaEligibleSource != null) transaction.editedMhaEligible else null,
            notes = transaction.notes
        )
        return if (transaction.id == 0L) {
            apiClient.createTransaction(dto).map { it.toDomain() }
        } else {
            apiClient.updateTransaction(transaction.id, dto).map { it.toDomain() }
        }
    }

    override suspend fun deleteTransaction(id: Long): Result<Boolean> = apiClient.deleteTransaction(id)

    override suspend fun resetTransaction(
        id: Long,
        fields: List<String>
    ): Result<Transaction> = apiClient.resetTransaction(id, fields).map { it.toDomain() }

    override suspend fun pushAccount(account: Account): Result<Account> {
        val dto = AccountDto(
            id = account.id,
            name = account.name,
            type = account.type.name.lowercase(),
            institution = account.institution,
            accountNumberLast4 = account.accountNumberLast4,
            balance = MoneyUtils.centsToDollars(account.currentBalanceCents),
            currentBalance = MoneyUtils.centsToDollars(account.currentBalanceCents),
            estimatedValue = account.estimatedValueCents?.let { MoneyUtils.centsToDollars(it) },
            isProperty = account.isProperty,
            propertyName = account.propertyName,
            linkedPropertyAccountId = account.linkedPropertyAccountId,
            closurePromptDismissedAt = account.closurePromptDismissedAt,
            isManual = account.isManual,
            isArchived = account.isArchived,
            sortOrder = account.sortOrder,
            mhaDefaultEligible = account.mhaDefaultEligible,
            simplefinAccountId = account.simplefinAccountId
        )
        return if (account.id == 0L) {
            apiClient.createAccount(dto).map { it.toDomain() }
        } else {
            apiClient.updateAccount(account.id, dto).map { it.toDomain() }
        }
    }

    override suspend fun deleteAccount(id: Long): Result<Boolean> = apiClient.deleteAccount(id)
    override suspend fun mergeAccounts(sourceId: Long, targetId: Long): Result<Boolean> = apiClient.mergeAccounts(sourceId, targetId)

    override suspend fun pushCategory(category: Category): Result<Category> {
        val dto = CategoryDto(
            id = category.id,
            name = category.name,
            color = category.color,
            icon = category.icon,
            isTransfer = category.isTransfer,
            isIncome = category.isIncome,
            sortOrder = category.sortOrder,
            mhaDefaultEligible = category.mhaDefaultEligible,
            mhaDefaultIgnored = category.mhaDefaultIgnored
        )
        return if (category.id == 0L) {
            apiClient.createCategory(dto).map { it.toDomain() }
        } else {
            apiClient.updateCategory(category.id, dto).map { it.toDomain() }
        }
    }

    override suspend fun deleteCategory(id: Long): Result<Boolean> = apiClient.deleteCategory(id)

    override suspend fun pushBudget(budget: CategoryBudget): Result<CategoryBudget> {
        val amountDollars = MoneyUtils.centsToDollars(budget.amountCents)
        return apiClient.upsertBudget(budget.categoryId, amountDollars, budget.rollover).map { it.toDomain() }
    }

    override suspend fun deleteBudget(id: Long): Result<Boolean> = apiClient.deleteBudget(id)

    override suspend fun pushGoal(goal: Goal): Result<Goal> {
        if (goal.allocations.isNotEmpty()) {
            val allocatedResult = apiClient.saveGoalWithAllocations(goal)
            if (allocatedResult.isSuccess) return allocatedResult
        }
        val dto = GoalDto(
            id = goal.id,
            name = goal.name,
            targetAmount = MoneyUtils.centsToDollars(goal.targetAmountCents),
            currentAmount = MoneyUtils.centsToDollars(goal.currentAmountCents),
            targetDate = goal.targetDate,
            linkedAccountId = goal.linkedAccountId,
            kind = goal.kind,
            icon = goal.icon,
            sortOrder = goal.sortOrder
        )
        return if (goal.id == 0L) {
            apiClient.createGoal(dto).map { it.toDomain() }
        } else {
            apiClient.updateGoal(goal.id, dto).map { it.toDomain() }
        }
    }

    override suspend fun deleteGoal(id: Long): Result<Boolean> = apiClient.deleteGoal(id)

    override suspend fun pushRule(rule: TransactionRule): Result<TransactionRule> {
        val dto = RuleWireMapper.toDto(rule)
        return if (rule.id == 0L) {
            apiClient.createRule(dto).map { it.toDomain() }
        } else {
            apiClient.updateRule(rule.id, dto).map { it.toDomain() }
        }
    }

    override suspend fun deleteRule(id: Long): Result<Boolean> = apiClient.deleteRule(id)
    override suspend fun runRules(): Result<Int> = apiClient.runRules()

    override suspend fun pushUpcoming(item: UpcomingItem): Result<UpcomingItem> {
        val kindStr = when (item.kind) {
            UpcomingKind.BILL -> "bill"
            UpcomingKind.SUBSCRIPTION -> "subscription"
            UpcomingKind.GIVING -> "giving"
            UpcomingKind.INCOME -> "income"
        }
        val isQuarterly = item.frequencyType == app.overbay.orbit.data.model.RecurrenceFrequency.QUARTERLY
        val dto = UpcomingItemDto(
            id = item.id,
            name = item.name,
            amount = MoneyUtils.centsToDollars(item.amountCents),
            direction = item.direction,
            frequencyType = if (isQuarterly) "quarterly" else item.frequencyType.name.lowercase(),
            nextDate = item.nextDate,
            categoryId = item.categoryId,
            accountId = item.accountId,
            status = item.status.name.lowercase(),
            merchant = item.merchant,
            kind = kindStr,
            frequencyInterval = if (isQuarterly) 3 else item.frequencyInterval,
            frequencyUnit = if (isQuarterly) "months" else item.frequencyUnit,
            recurrenceRule = item.recurrenceRule?.toWireJson(),
            amountStrategy = item.amountStrategy.name.lowercase(),
            amountLookbackMonths = item.amountLookbackMonths,
            source = item.source.name.lowercase(),
            sourceTransactionId = item.sourceTransactionId,
            notes = item.notes
        )
        return if (item.id == 0L) {
            apiClient.createUpcoming(dto).map { it.toDomain() }
        } else {
            apiClient.updateUpcoming(item.id, dto).map { it.toDomain() }
        }
    }

    override suspend fun deleteUpcoming(id: Long): Result<Boolean> = apiClient.deleteUpcoming(id)

    override suspend fun pushPreferences(preferences: OrbitPreferences): Result<OrbitPreferences> {
        runCatching {
            val map = mutableMapOf<String, JsonElement>()
            map["cardRewardsToolsEnabled"] = preferences.cardRewardsToolsEnabled?.let { JsonPrimitive(it) } ?: JsonNull
            map["themePreset"] = JsonPrimitive(preferences.themePreset.name)
            map["themeMode"] = JsonPrimitive(preferences.themeMode.name)
            map["amoledDarkMode"] = JsonPrimitive(preferences.amoledDarkMode)
            map["useCustomTheme"] = JsonPrimitive(preferences.useCustomTheme)
            map["customAccentHex"] = normalizeAccentHex(preferences.customAccentHex)?.let { JsonPrimitive(it) } ?: JsonNull
            map["accentColorMode"] = JsonPrimitive(preferences.accentColorMode.name)
            map["dismissedEmptyWorkspaceCard"] = JsonPrimitive(preferences.dismissedEmptyWorkspaceCard)
            map["budgetSortOption"] = JsonPrimitive(preferences.budgetSortOption.name)
            map["dashboardRetirementAge"] = JsonPrimitive(preferences.dashboardRetirementAge)
            map["dashboardRetirementPreset"] = JsonPrimitive(preferences.dashboardRetirementPreset)
            map["includeHsaInRetirementRate"] = JsonPrimitive(preferences.includeHsaInRetirementRate)
            map["retirementIncludedAccountIds"] = preferences.retirementIncludedAccountIds?.let {
                json.encodeToJsonElement(it)
            } ?: JsonNull
            preferences.dashboardFocusedGoalId?.let { map["dashboardFocusedGoalId"] = JsonPrimitive(it) }
            preferences.simpleFinCutoverDate?.let { map["simpleFinCutoverDate"] = JsonPrimitive(it) }
            map["hiddenRouteNames"] = json.encodeToJsonElement(preferences.hiddenRouteNames)
            map["moreRouteOrder"] = json.encodeToJsonElement(preferences.moreRouteOrder)
            map["dashboardHiddenBiggestIds"] = json.encodeToJsonElement(preferences.dashboardHiddenBiggestIds)
            map["dismissedRecurringKeys"] = json.encodeToJsonElement(preferences.dismissedRecurringKeys)
            map["mutedSimpleFinAccounts"] = json.encodeToJsonElement(preferences.mutedSimpleFinAccounts)
            map["dismissedClosurePrompts"] = json.encodeToJsonElement(preferences.dismissedClosurePrompts)
            map["accountInstitutionLogoOverrides"] = json.encodeToJsonElement(preferences.accountInstitutionLogoOverrides)
            map["dashboardWidgets"] = json.encodeToJsonElement(preferences.dashboardWidgets)
            map["cardPerksWidgets"] = json.encodeToJsonElement(preferences.cardPerksWidgets)
            map["handledReviewTransactionIds"] = json.encodeToJsonElement(preferences.handledReviewTransactionIds)
            map["notificationPreferences"] = json.encodeToJsonElement(preferences.notificationPreferences)
            map["transactionPinnedActions"] = json.encodeToJsonElement(preferences.transactionPinnedActions)
            map["transactionActionOrder"] = json.encodeToJsonElement(preferences.transactionActionOrder)
            map["accountGroupWideSpans"] = json.encodeToJsonElement(preferences.accountGroupWideSpans)
            apiClient.putRemotePreferences(map)
        }
        return Result.success(preferences)
    }

    companion object {
        const val CACHE_SNAPSHOT_KEY = "orbit_remote_cache_snapshot.json"
    }
}
