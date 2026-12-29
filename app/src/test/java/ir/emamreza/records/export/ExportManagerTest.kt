package ir.emamreza.records.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportManagerTest {
    @Test
    fun prefixesSpreadsheetFormulaTriggers() {
        assertEquals("\"'=1+1\"", ExportManager.csvCell("=1+1"))
        assertEquals("\"'+SUM(A1:A2)\"", ExportManager.csvCell("+SUM(A1:A2)"))
        assertEquals("\"'-10\"", ExportManager.csvCell("-10"))
        assertEquals("\"'@command\"", ExportManager.csvCell("@command"))
    }

    @Test
    fun prefixesFormulaTriggersAfterLeadingWhitespace() {
        assertEquals("\"'  =1+1\"", ExportManager.csvCell("  =1+1"))
        assertEquals("\"'\t@command\"", ExportManager.csvCell("\t@command"))
    }

    @Test
    fun quotesCsvValuesAndNormalizesLineBreaks() {
        assertEquals("\"a\"\"b c d\"", ExportManager.csvCell("a\"b\nc\rd"))
    }

    @Test
    fun preservesOrdinaryPersianText() {
        assertEquals("\"سامانه امام رضا\"", ExportManager.csvCell("سامانه امام رضا"))
    }
    @Test
    fun mapsDatabaseColumnNamesToPersianLabels() {
        val columns = listOf(
            "fullName", "fatherName", "nationalId", "birthDate", "relativesPhones",
            "homePhone", "homeAddress", "occupation", "workAddress", "education",
            "arrestDate", "arrestReason", "arrestLocation", "evidence", "capturingUnit",
            "facePhotoUri", "receivingOfficer", "vehicleKind", "carPlateTwoDigits",
            "uniqueId", "foreignerNumber", "residenceAddress", "passportNumber",
            "shape", "estimatedAltitude", "lightDescription", "observedPath",
            "observationPlace", "soundDescription", "latitude", "longitude",
            "publishingPlatform", "userId", "topic", "description",
            "ownerType", "ownerId", "displayName", "mimeType", "contentUri"
        )
        columns.forEach { column ->
            val label = ExportManager.label(column)
            assertTrue(label.isNotBlank())
            assertTrue("English characters found for $column: $label", !label.any { it in 'A'..'Z' || it in 'a'..'z' })
        }
    }

}
