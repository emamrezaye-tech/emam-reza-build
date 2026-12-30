package ir.emamreza.records.export

import android.content.Context
import android.net.Uri
import androidx.room.RoomDatabase
import ir.emamreza.records.backup.BackupScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ExportManager {
    internal data class Sheet(val name:String, val headers:List<String>, val rows:List<List<String>>)

    suspend fun export(context:Context, database:RoomDatabase, scope:BackupScope, format:String, destination:Uri):Int =
        withContext(Dispatchers.IO) {
            val exportTables = scope.tables + "attachments"
            val sheets = exportTables.map { table ->
                val headers = mutableListOf<String>()
                val rows = mutableListOf<List<String>>()
                val query = if (table == "attachments" && scope.ownerType != null) {
                    database.openHelper.readableDatabase.query(
                        "SELECT * FROM attachments WHERE ownerType = ? ORDER BY id",
                        arrayOf(scope.ownerType)
                    )
                } else {
                    database.openHelper.readableDatabase.query("SELECT * FROM " + table + " ORDER BY id")
                }
                query.use { c ->
                    for (i in 0 until c.columnCount) headers.add(label(c.getColumnName(i)))
                    if (scope == BackupScope.ALL) headers.add("بخش")
                    while (c.moveToNext()) {
                        val values = (0 until c.columnCount).map { i ->
                            val column = c.getColumnName(i)
                            val raw = if (c.getType(i) == android.database.Cursor.FIELD_TYPE_NULL) "" else if (c.getType(i) == android.database.Cursor.FIELD_TYPE_BLOB) "[داده باینری]" else c.getString(i) ?: ""
                            when {
                                column == "createdAt" -> raw.toLongOrNull()?.let { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: raw
                                column.endsWith("Uri") || column == "mediaUris" -> if (raw.isBlank()) "" else "پیوست دارد"
                                else -> raw
                            }
                        }
                        if (scope == BackupScope.ALL) {
                            val section = if (table == "attachments") {
                                when (runCatching { c.getString(c.getColumnIndexOrThrow("ownerType")) }.getOrDefault("")) {
                                    "person" -> "اشخاص"
                                    "foreign" -> "اتباع"
                                    "watch" -> "دیده‌بان"
                                    "virtual_space" -> "فضای مجازی"
                                    else -> "نامشخص"
                                }
                            } else title(table)
                            rows.add(values + section)
                        } else rows.add(values)
                    }
                }
                Sheet(title(table), headers, rows)
            }
            val out = context.contentResolver.openOutputStream(destination, "w") ?: error("امکان ایجاد فایل خروجی وجود ندارد.")
            out.use {
                when(format.lowercase()) {
                    "csv" -> writeCsv(it, sheets)
                    "xlsx" -> writeXlsx(it, sheets)
                    "docx" -> writeDocx(it, sheets)
                    "pdf" -> writePdf(it, sheets)
                    else -> error("قالب خروجی پشتیبانی نمی‌شود.")
                }
            }
            sheets.sumOf { it.rows.size }
        }

    private fun title(t:String)=when(t) {
        "case_records"->"اشخاص"; "foreign_records"->"اتباع"; "observations"->"دیده‌بان"; "attachments"->"فهرست پیوست‌ها"; else->"فضای مجازی"
    }
    internal fun label(k:String):String = when(k) {
        "id" -> "شناسه پرونده"
        "createdAt" -> "تاریخ و ساعت ثبت"
        // اشخاص
        "fullName" -> "نام و نام خانوادگی"
        "fatherName" -> "نام پدر"
        "nationalId" -> "کد ملی"
        "birthDate" -> "تاریخ تولد"
        "mobile" -> "شماره همراه"
        "relativesPhones" -> "تلفن بستگان"
        "homePhone" -> "تلفن منزل"
        "homeAddress" -> "نشانی منزل"
        "occupation" -> "شغل"
        "workAddress" -> "نشانی محل کار"
        "education" -> "تحصیلات"
        "arrestDate" -> "تاریخ دستگیری"
        "arrestTime" -> "ساعت رویداد"
        "arrestReason" -> "شرح رویداد"
        "arrestLocation" -> "محل رویداد"
        "evidence" -> "کشفیات"
        "vehicle" -> "وسیله نقلیه"
        "capturingUnit" -> "رده اقدام کننده"
        "facePhotoUri" -> "عکس چهره (فقط پیوست؛ بدون تشخیص هویت)"
        "notes" -> "توضیحات و یادداشت‌ها"
        "gender" -> "جنسیت"
        "receivingOfficer" -> "تحویل‌گیرنده"
        "vehicleKind" -> "نوع خودرو"
        "vehicleColor" -> "رنگ خودرو"
        "carPlateTwoDigits" -> "دو رقم پلاک"
        "carPlateThreeDigits" -> "سه رقم پلاک"
        "carPlateLetter" -> "حرف پلاک"
        "carPlateIranCode" -> "کد ایران پلاک"
        "motorcycleKind" -> "نوع موتورسیکلت"
        "motorcycleColor" -> "رنگ موتورسیکلت"
        "motorcyclePlateIranCode" -> "کد ایران پلاک موتورسیکلت"
        "motorcyclePlateNumber" -> "شماره پلاک موتورسیکلت"
        "arrestTopics" -> "موضوع رویداد"
        // اتباع
        "uniqueId" -> "شناسه یکتا"
        "foreignerNumber" -> "شماره اتباع"
        "relativesMobile" -> "همراه بستگان"
        "phoneSerial1" -> "شناسه دستگاه اول"
        "phoneSerial2" -> "شناسه دستگاه دوم"
        "residenceAddress" -> "نشانی سکونت"
        "maritalStatus" -> "وضعیت تأهل"
        "childrenCount" -> "تعداد فرزندان"
        "legalStatus" -> "وضعیت اقامت"
        "passportNumber" -> "شماره گذرنامه"
        "serviceStatus" -> "وضعیت خدمت"
        "amayeshCardNumber" -> "شماره کارت آمایش"
        "amayeshType" -> "نوع کارت آمایش"
        "familyStatus" -> "وضعیت خانوادگی"
        "bankCards" -> "یادداشت اطلاعات بانکی ارائه‌شده"
        "usedPhoneNumbers" -> "شماره‌های تماس اعلام‌شده"
        "hostFullName" -> "نام میزبان"
        "hostFatherName" -> "نام پدر میزبان"
        "hostNationalId" -> "کد ملی میزبان"
        "hostAddress" -> "نشانی میزبان"
        // دیده‌بان
        "shape" -> "عنوان مشاهده"
        "estimatedAltitude" -> "ارتفاع تقریبی (در صورت اطلاع)"
        "lightDescription" -> "شرح نور و رنگ"
        "observedPath" -> "مسیر مشاهده‌شده"
        "observationPlace" -> "محل مشاهده"
        "soundDescription" -> "شرح صدا"
        "latitude" -> "عرض جغرافیایی"
        "longitude" -> "طول جغرافیایی"
        "mediaUris" -> "رسانه‌های پیوست‌شده"
        // فضای مجازی
        "publishingPlatform" -> "بستر نشر"
        "userId" -> "شناسه کاربری"
        "topic" -> "موضوع"
        "description" -> "توضیحات"
        // فهرست پیوست‌ها
        "ownerType" -> "بخش مربوط"
        "ownerId" -> "شناسه پرونده مرتبط"
        "displayName" -> "نام فایل"
        "mimeType" -> "نوع فایل"
        "contentUri" -> "وضعیت پیوست"
        else -> "سایر اطلاعات ثبت‌شده"
    }
    private fun xmlSafe(s:String):String = s.filter { ch -> ch == '\t' || ch == '\n' || ch == '\r' || ch.code in 0x20..0xD7FF || ch.code in 0xE000..0xFFFD }
    private fun esc(s:String)=xmlSafe(s).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    internal fun csvCell(value:String):String {
        val normalized=value.replace("\r"," ").replace("\n"," ")
        val first=normalized.trimStart().firstOrNull()
        val safe=if(first=='=' || first=='+' || first=='-' || first=='@') "'" + normalized else normalized
        return "\"" + safe.replace("\"","\"\"") + "\""
    }

    private fun writeCsv(out:java.io.OutputStream, sheets:List<Sheet>) {
        val w=OutputStreamWriter(out,Charsets.UTF_8)
        w.write("\uFEFF")
        // CSV has no worksheet concept. Export every selected table as one rectangular
        // dataset so spreadsheet and phone viewers cannot stop at the first section.
        val headers = sheets.flatMap { it.headers }.distinct()
        w.append(headers.joinToString(",") { csvCell(it) }).append("\r\n")
        sheets.forEach { sheet ->
            val positions = sheet.headers.withIndex().associate { it.value to it.index }
            sheet.rows.forEach { row ->
                val values = headers.map { header ->
                    positions[header]?.let { row.getOrNull(it).orEmpty() }.orEmpty()
                }
                w.append(values.joinToString(",") { csvCell(it) }).append("\r\n")
            }
        }
        w.flush()
    }

    internal fun writeXlsx(out:java.io.OutputStream, sheets:List<Sheet>) {
        ZipOutputStream(out).use { z ->
            fun put(n:String,s:String){z.putNextEntry(ZipEntry(n));z.write(s.toByteArray(Charsets.UTF_8));z.closeEntry()}
            val overrides=StringBuilder()
            val rels=StringBuilder()
            val names=StringBuilder()
            sheets.forEachIndexed { i, sh ->
                val num=i+1
                overrides.append("<Override PartName=\"/xl/worksheets/sheet").append(num).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
                rels.append("<Relationship Id=\"rId").append(num).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(num).append(".xml\"/>")
                names.append("<sheet name=\"").append(esc(sh.name.take(31))).append("\" sheetId=\"").append(num).append("\" r:id=\"rId").append(num).append("\"/>")
            }
            put("[Content_Types].xml","""<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>$overrides</Types>""")
            put("_rels/.rels","""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/_rels/workbook.xml.rels","""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$rels</Relationships>""")
            put("xl/workbook.xml","""<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>$names</sheets></workbook>""")
            sheets.forEachIndexed { i, sh ->
                val data=StringBuilder("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
                (listOf(sh.headers)+sh.rows).forEachIndexed { ri,row ->
                    data.append("<row r=\"").append(ri+1).append("\">")
                    row.forEachIndexed { ci,v ->
                        var n=ci+1; var col=""
                        while(n>0){val rem=(n-1)%26;col=('A'.code+rem).toChar().toString()+col;n=(n-1)/26}
                        data.append("<c r=\"").append(col).append(ri+1).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(esc(v)).append("</t></is></c>")
                    }
                    data.append("</row>")
                }
                data.append("</sheetData></worksheet>")
                put("xl/worksheets/sheet"+(i+1)+".xml",data.toString())
            }
        }
    }


    private fun writePdf(out: java.io.OutputStream, sheets: List<Sheet>) {
        val document = android.graphics.pdf.PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        val contentWidth = pageWidth - margin * 2
        val titlePaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(24, 70, 56)
            textSize = 17f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        val bodyPaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 10.5f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        }
        val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.LTGRAY
            strokeWidth = 0.7f
        }
        var pageNumber = 0
        var page: android.graphics.pdf.PdfDocument.Page? = null
        var canvas: android.graphics.Canvas? = null
        var y = margin
        fun startPage() {
            pageNumber++
            val info = android.graphics.pdf.PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            page = document.startPage(info)
            canvas = page!!.canvas
            y = margin
            canvas!!.drawColor(android.graphics.Color.WHITE)
            val footer = android.text.TextPaint(bodyPaint).apply { textSize = 8f; color = android.graphics.Color.GRAY }
            val footerLayout = android.text.StaticLayout.Builder.obtain("سامانه امام رضا (ع) — صفحه $pageNumber", 0, "سامانه امام رضا (ع) — صفحه $pageNumber".length, footer, contentWidth.toInt()).setTextDirection(android.text.TextDirectionHeuristics.RTL).build()
            canvas!!.save()
            canvas!!.translate(margin, (pageHeight - 25).toFloat())
            footerLayout.draw(canvas!!)
            canvas!!.restore()
        }
        fun finishPage() {
            val p = page ?: return
            document.finishPage(p)
            page = null
            canvas = null
        }
        fun drawBlock(text: String, paint: android.text.TextPaint, gap: Float = 5f) {
            val safe = if (text.isBlank()) "—" else text
            val layout = android.text.StaticLayout.Builder.obtain(safe, 0, safe.length, paint, contentWidth.toInt())
                .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(android.text.TextDirectionHeuristics.RTL)
                .setIncludePad(true)
                .build()
            if (page == null) startPage()
            if (y + layout.height + gap > pageHeight - 48f) {
                finishPage()
                startPage()
            }
            canvas!!.save()
            canvas!!.translate(margin, y)
            layout.draw(canvas!!)
            canvas!!.restore()
            y += layout.height + gap
        }
        try {
            startPage()
            drawBlock("گزارش اطلاعات سامانه امام رضا (ع)", titlePaint, 12f)
            sheets.forEach { sheet ->
                drawBlock(sheet.name, titlePaint, 8f)
                sheet.rows.forEachIndexed { index, row ->
                    if (y > pageHeight - 100f) {
                        finishPage()
                        startPage()
                        drawBlock(sheet.name + " — ادامه", titlePaint, 8f)
                    }
                    drawBlock("ردیف ${index + 1}", bodyPaint, 2f)
                    sheet.headers.forEachIndexed { col, header ->
                        val value = row.getOrNull(col).orEmpty()
                        if (value.isNotBlank()) drawBlock("$header: $value", bodyPaint, 2f)
                    }
                    canvas?.drawLine(margin, y, pageWidth - margin, y, linePaint)
                    y += 7f
                }
            }
            finishPage()
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    internal fun writeDocx(out:java.io.OutputStream,sheets:List<Sheet>) {
        ZipOutputStream(out).use { z ->
            fun put(n:String,s:String){z.putNextEntry(ZipEntry(n));z.write(s.toByteArray(Charsets.UTF_8));z.closeEntry()}
            put("[Content_Types].xml","""<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            put("_rels/.rels","""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            val body=StringBuilder()
            sheets.forEach { sh ->
                body.append("<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>").append(esc(sh.name)).append("</w:t></w:r></w:p><w:tbl><w:tblPr><w:tblBorders><w:insideH w:val=\"single\" w:sz=\"4\"/><w:insideV w:val=\"single\" w:sz=\"4\"/><w:top w:val=\"single\" w:sz=\"4\"/><w:left w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/><w:right w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr>")
                fun addRow(cells:List<String>){body.append("<w:tr>");cells.forEach { v->body.append("<w:tc><w:p><w:r><w:t xml:space=\"preserve\">").append(esc(v)).append("</w:t></w:r></w:p></w:tc>") };body.append("</w:tr>")}
                addRow(sh.headers);sh.rows.forEach{addRow(it)};body.append("</w:tbl>")
            }
            body.append("<w:sectPr/>")
            put("word/document.xml","""<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body</w:body></w:document>""")
        }
    }
}
