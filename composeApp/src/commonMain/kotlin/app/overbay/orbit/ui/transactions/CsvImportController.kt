package app.overbay.orbit.ui.transactions

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.CsvColumnMapping
import app.overbay.orbit.domain.CsvImportEngine
import app.overbay.orbit.domain.CsvImportFormat
import app.overbay.orbit.domain.CsvImportPreview
import app.overbay.orbit.domain.CsvInspectionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CsvImportDraftState(
    val csvText: String = "",
    val fileName: String = "import.csv",
    val selectedAccountId: Long? = null,
    val inspection: CsvInspectionResult? = null,
    val activeMapping: CsvColumnMapping? = null,
    val mapperExpanded: Boolean = false,
    val previewResult: CsvImportPreview? = null,
    val errorMessage: String? = null,
    val includeRules: Boolean = true
)

class CsvImportController {
    private val _state = MutableStateFlow(CsvImportDraftState())
    val state: StateFlow<CsvImportDraftState> = _state.asStateFlow()

    fun ensureDefaultAccount(accounts: List<Account>) {
        if (_state.value.selectedAccountId == null && accounts.isNotEmpty()) {
            _state.update { it.copy(selectedAccountId = accounts.first().id) }
        }
    }

    fun setCsvFile(fileName: String, csvText: String) {
        _state.update {
            it.copy(
                fileName = fileName,
                csvText = csvText,
                previewResult = null,
                inspection = null,
                activeMapping = null,
                errorMessage = null
            )
        }
    }

    fun setCsvText(text: String) {
        _state.update {
            it.copy(
                csvText = text,
                previewResult = null,
                inspection = null,
                activeMapping = null,
                errorMessage = null
            )
        }
    }

    fun selectAccount(accountId: Long?) {
        _state.update { it.copy(selectedAccountId = accountId) }
    }

    fun setMapperExpanded(expanded: Boolean) {
        _state.update { it.copy(mapperExpanded = expanded) }
    }

    fun setIncludeRules(include: Boolean) {
        _state.update { it.copy(includeRules = include) }
    }

    fun updateMapping(mapping: CsvColumnMapping) {
        _state.update { it.copy(activeMapping = mapping) }
    }

    fun parseCsv(
        categories: List<Category>,
        existingTransactions: List<Transaction>,
        overrideMap: CsvColumnMapping? = null
    ): Boolean {
        val current = _state.value
        if (current.csvText.isBlank()) {
            _state.update {
                it.copy(
                    errorMessage = "Please choose a CSV file or paste CSV data.",
                    previewResult = null,
                    inspection = null
                )
            }
            return false
        }
        return try {
            val inspected = CsvImportEngine.inspectCsv(current.csvText)
            val chosenMapping = overrideMap ?: inspected.suggestedMapping
            val existingExtIds = existingTransactions.mapNotNull { it.externalId }.toSet()
            val catMap = categories.associateBy { it.name.lowercase() }
            val preview = CsvImportEngine.buildPreview(current.csvText, existingExtIds, catMap, chosenMapping)
            _state.update {
                it.copy(
                    inspection = inspected,
                    activeMapping = chosenMapping,
                    mapperExpanded = if (overrideMap == null) inspected.detectedFormat == CsvImportFormat.GENERIC else it.mapperExpanded,
                    previewResult = preview,
                    errorMessage = null
                )
            }
            true
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    errorMessage = e.message ?: "Failed to parse CSV",
                    previewResult = null
                )
            }
            false
        }
    }

    fun reset() {
        _state.value = CsvImportDraftState()
    }
}
