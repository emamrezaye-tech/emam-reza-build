package ir.emamreza.records.export

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class ExportDocumentTest {
    private val sample = listOf(
        ExportManager.Sheet(
            "اشخاص و پیوست‌ها",
            listOf("نام", "یادداشت"),
            listOf(listOf("علی و رضا", "متن <آزمایشی> & نقل‌قول \""))
        )
    )

    @Test
    fun xlsxContainsRequiredPartsAndWellFormedXml() {
        val output = ByteArrayOutputStream()
        ExportManager.writeXlsx(output, sample)
        val entries = unzip(output.toByteArray())

        assertTrue(entries.keys.containsAll(listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "xl/workbook.xml",
            "xl/_rels/workbook.xml.rels",
            "xl/worksheets/sheet1.xml"
        )))
        entries.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }
            .forEach { (_, xml) -> parseXml(xml) }
        assertTrue(entries.getValue("xl/worksheets/sheet1.xml").contains("&lt;آزمایشی&gt;"))
    }

    @Test
    fun docxContainsRequiredPartsAndWellFormedXml() {
        val output = ByteArrayOutputStream()
        ExportManager.writeDocx(output, sample)
        val entries = unzip(output.toByteArray())

        assertTrue(entries.keys.containsAll(listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "word/document.xml"
        )))
        entries.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }
            .forEach { (_, xml) -> parseXml(xml) }
        assertTrue(entries.getValue("word/document.xml").contains("&lt;آزمایشی&gt;"))
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                result[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        return result
    }

    private fun parseXml(xml: String) {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }
}
