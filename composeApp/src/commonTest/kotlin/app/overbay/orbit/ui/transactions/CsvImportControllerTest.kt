package app.overbay.orbit.ui.transactions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CsvImportControllerTest {

    @Test
    fun editingOrReplacingCsvClearsStaleColumnMappingAndError() {
        val controller = CsvImportController()
        val firstCsv = "Date,Name,Amount\n2026-12-01,Netflix,-15.99"
        controller.setCsvFile("first.csv", firstCsv)
        assertTrue(controller.parseCsv(categories = emptyList(), existingTransactions = emptyList()))
        assertNotNull(controller.state.value.activeMapping)
        assertNotNull(controller.state.value.previewResult)

        // Editing CSV text to a different column layout clears stale mapping so next Preview auto-detects new headers
        controller.setCsvText(
            "Date,Merchant,Category,Account,Original Statement,Notes,Amount,Tags\n" +
                "2026-12-02,Spotify,Subscriptions,Checking,SPOTIFY USA,,-12.99,"
        )
        assertNull(controller.state.value.activeMapping)
        assertNull(controller.state.value.previewResult)
        assertNull(controller.state.value.inspection)
        assertNull(controller.state.value.errorMessage)

        // Parsing without override auto-detects the new 8-column Monarch layout (Amount at index 6)
        assertTrue(controller.parseCsv(categories = emptyList(), existingTransactions = emptyList()))
        assertNotNull(controller.state.value.activeMapping)
        assertEquals(1, controller.state.value.previewResult?.transactions?.size)
        assertEquals(-12_99L, controller.state.value.previewResult?.transactions?.first()?.originalAmountCents)

        // Replacing via file picker also clears stale mapping
        controller.setCsvFile("second.csv", firstCsv)
        assertEquals("second.csv", controller.state.value.fileName)
        assertNull(controller.state.value.activeMapping)
        assertNull(controller.state.value.previewResult)
    }
}
