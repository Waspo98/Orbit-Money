package app.overbay.orbit.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.ui.transactions.TransactionSortOption
import kotlinx.datetime.LocalDate

@Composable
fun FilterSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
fun FilterSortSection(
    sortDraft: TransactionSortOption,
    onSortChange: (TransactionSortOption) -> Unit
) {
    FilterSectionTitle("SORT BY")
    OrbitOptionGrid(
        items = TransactionSortOption.entries,
        selected = sortDraft,
        onSelect = onSortChange,
        label = { it.label },
        columns = 2
    )
}

@Composable
fun FilterTypeSection(
    currentType: String,
    onTypeChange: (String) -> Unit
) {
    val options = remember {
        listOf(
            "all" to "All",
            "expense" to "Expenses",
            "income" to "Income",
            "transfer" to "Transfers"
        )
    }
    FilterSectionTitle("TRANSACTION TYPE")
    OrbitSegmentedTabRow(
        items = options,
        selected = options.firstOrNull { it.first == currentType } ?: options.first(),
        onSelect = { onTypeChange(it.first) },
        label = { it.second }
    )
}

@Composable
fun FilterEditsSection(
    currentHasEdits: String,
    onHasEditsChange: (String) -> Unit
) {
    val options = remember {
        listOf(
            "any" to "Any",
            "edited" to "Edited",
            "original" to "Original"
        )
    }
    FilterSectionTitle("HAS EDITS")
    OrbitSegmentedTabRow(
        items = options,
        selected = options.firstOrNull { it.first == currentHasEdits } ?: options.first(),
        onSelect = { onHasEditsChange(it.first) },
        label = { it.second }
    )
}

@Composable
fun FilterDateRangeSection(
    datePreset: String,
    startDate: String?,
    endDate: String?,
    onPresetChange: (String) -> Unit,
    onStartDateChange: (String?) -> Unit,
    onEndDateChange: (String?) -> Unit
) {
    val presets = remember {
        listOf(
            "all" to "All Time",
            "this_month" to "This Month",
            "last_30_days" to "Last 30d",
            "last_90_days" to "Last 90d",
            "this_year" to "This Year",
            "custom" to "Custom"
        )
    }
    FilterSectionTitle("DATE RANGE")
    OrbitOptionGrid(
        items = presets,
        selected = presets.firstOrNull { it.first == datePreset },
        onSelect = { onPresetChange(it.first) },
        label = { it.second },
        columns = 3
    )

    OrbitAccordionVisibility(visible = datePreset == "custom") {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(modifier = Modifier.height(10.dp))
            val today = remember { LocalDateUtils.todayLocalDate() }
            val parsedStart = remember(startDate) {
                startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
            }
            val parsedEnd = remember(endDate) {
                endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DateFieldButton(
                    date = parsedStart,
                    onDateSelected = { onStartDateChange(it.toString()) },
                    label = "Start Date",
                    modifier = Modifier.weight(1f)
                )
                DateFieldButton(
                    date = parsedEnd,
                    onDateSelected = { onEndDateChange(it.toString()) },
                    label = "End Date",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun FilterAmountRangeSection(
    minAmountCents: Long?,
    maxAmountCents: Long?,
    onMinAmountChange: (Long?) -> Unit,
    onMaxAmountChange: (Long?) -> Unit
) {
    FilterSectionTitle("AMOUNT RANGE")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CurrencyTextField(
            cents = minAmountCents ?: 0L,
            onCentsChange = { onMinAmountChange(if (it == 0L) null else it) },
            label = "Min Amount",
            modifier = Modifier.weight(1f)
        )
        CurrencyTextField(
            cents = maxAmountCents ?: 0L,
            onCentsChange = { onMaxAmountChange(if (it == 0L) null else it) },
            label = "Max Amount",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun FilterAccountsSection(
    selectedAccountIds: Set<Long>,
    accountNames: Map<Long, String>,
    onToggleAccount: (Long) -> Unit,
    onClearAccounts: () -> Unit
) {
    FilterSectionTitle("ACCOUNTS")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OrbitChoicePill(
            label = "All Accounts",
            selected = selectedAccountIds.isEmpty(),
            showCheckOnSelected = true,
            onClick = onClearAccounts
        )
        accountNames.forEach { (id, name) ->
            val selected = selectedAccountIds.contains(id)
            OrbitChoicePill(
                label = name,
                selected = selected,
                showCheckOnSelected = true,
                onClick = { onToggleAccount(id) }
            )
        }
    }
}

@Composable
fun FilterCategoriesSection(
    selectedCategoryIds: Set<Long>,
    uncategorizedOnly: Boolean,
    categoryNames: Map<Long, String>,
    onToggleCategory: (Long) -> Unit,
    onToggleUncategorized: () -> Unit,
    onClearCategories: () -> Unit
) {
    FilterSectionTitle("CATEGORIES")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OrbitChoicePill(
            label = "All Categories",
            selected = selectedCategoryIds.isEmpty() && !uncategorizedOnly,
            showCheckOnSelected = true,
            onClick = onClearCategories
        )
        OrbitChoicePill(
            label = "Uncategorized",
            leadingEmoji = "\u2753",
            selected = uncategorizedOnly,
            showCheckOnSelected = true,
            onClick = onToggleUncategorized
        )
        categoryNames.forEach { (id, name) ->
            val selected = selectedCategoryIds.contains(id)
            OrbitChoicePill(
                label = name,
                selected = selected,
                showCheckOnSelected = true,
                onClick = { onToggleCategory(id) }
            )
        }
    }
}

@Composable
fun FilterSwitchesSection(
    includeTransfers: Boolean,
    onIncludeTransfersChange: (Boolean) -> Unit,
    includeIgnored: Boolean,
    onIncludeIgnoredChange: (Boolean) -> Unit
) {
    FilterSectionTitle("OPTIONS")
    OrbitSwitchGroupCard {
        OrbitSwitchRow(
            title = "Include Transfers",
            subtitle = "Show internal transfers between accounts",
            checked = includeTransfers,
            onCheckedChange = onIncludeTransfersChange,
            showContainer = false
        )
        OrbitSwitchRow(
            title = "Include Ignored",
            subtitle = "Show transactions excluded from budget totals",
            checked = includeIgnored,
            onCheckedChange = onIncludeIgnoredChange,
            showContainer = false
        )
    }
}
