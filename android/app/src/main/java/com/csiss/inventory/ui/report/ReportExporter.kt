package com.csiss.inventory.ui.report

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.csiss.inventory.data.GeneratedReportData
import com.csiss.inventory.data.ReportFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ExportedReportFile(
    val fileName: String,
    val format: ReportFormat,
    val uri: Uri?,
    val locationLabel: String,
    val rowCount: Int,
    val truncationNotice: String? = null,
    val historySaveWarning: String? = null
)

class ReportExportStorageException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

object ReportExporter {

    private val malaysiaZone = ZoneId.of("Asia/Kuala_Lumpur")
    private val fileStampFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    private val safeNegativeNumberRegex =
        Regex("^\\s*-\\d+(\\.\\d+)?(\\s*(°C|C|%|kg|g|L|Liter|pcs|tub|box|pack))?\\s*$", RegexOption.IGNORE_CASE)

    // Permit cold-storage temperature ranges ("-20.0 to -18.0°C", "-19.5°C / -17.2°C")
    // without allowing bare arithmetic formulas like "-10/2" or "-10-2".
    private val safeNegativeRangeRegex =
        Regex(
            "^\\s*-\\d+(\\.\\d+)?((\\s*°?C)?\\s+to\\s+-?\\d+(\\.\\d+)?(\\s*°?C)?|\\s*°C\\s*/\\s*-?\\d+(\\.\\d+)?\\s*°C)\\s*$",
            RegexOption.IGNORE_CASE
        )

    private val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    suspend fun export(
        context: Context,
        data: GeneratedReportData,
        format: ReportFormat
    ): ExportedReportFile = withContext(Dispatchers.IO) {
        val safeType = data.type.dbValue.lowercase(Locale.US)
        val stamp = ZonedDateTime.now(malaysiaZone).format(fileStampFormatter)
        val fileName = "CSISS_${safeType}_${stamp}.${format.extension}"

        val writeContent: (OutputStream) -> Unit = { out ->
            when (format) {
                ReportFormat.CSV -> writeCsv(out, data)
                ReportFormat.PDF -> writePdf(out, data)
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, format.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/CSISS")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw ReportExportStorageException("Unable to create report file in Downloads.")

                try {
                    resolver.openOutputStream(uri)?.use(writeContent)
                        ?: throw ReportExportStorageException("Unable to open Downloads output stream.")

                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }

                ExportedReportFile(
                    fileName = fileName,
                    format = format,
                    uri = uri,
                    locationLabel = "Downloads/CSISS/$fileName",
                    rowCount = data.rows.size,
                    truncationNotice = data.truncationNotice
                )
            } else {
                val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: throw ReportExportStorageException("Device storage is currently unavailable.")
                val dir = File(baseDir, "CSISS").apply { mkdirs() }
                val file = File(dir, fileName)
                FileOutputStream(file).use(writeContent)

                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )

                ExportedReportFile(
                    fileName = fileName,
                    format = format,
                    uri = contentUri,
                    locationLabel = "App Downloads/CSISS/$fileName",
                    rowCount = data.rows.size,
                    truncationNotice = data.truncationNotice
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReportExportStorageException) {
            throw e
        } catch (e: Exception) {
            throw ReportExportStorageException(
                "Unable to save report file to device storage. Check available space and try again.",
                e
            )
        }
    }

    private fun writeCsv(out: OutputStream, data: GeneratedReportData) {
        val sb = StringBuilder()
        sb.appendLine("Report,${csvEscape(data.reportName)}")
        sb.appendLine("Type,${csvEscape(data.type.label)}")
        sb.appendLine("Date Range,${csvEscape(data.dateRangeLabel)}")
        sb.appendLine("Generated At,${csvEscape(data.generatedAtLabel)}")
        data.truncationNotice?.let { note ->
            sb.appendLine("Note,${csvEscape(note)}")
        }
        sb.appendLine()
        data.summaryMetrics.forEach { (label, value) ->
            sb.appendLine("${csvEscape(label)},${csvEscape(value)}")
        }
        sb.appendLine()
        sb.appendLine(data.headers.joinToString(",") { csvEscape(it) })
        data.rows.forEach { row ->
            sb.appendLine(row.joinToString(",") { csvEscape(it) })
        }
        // Prepend UTF-8 BOM so Microsoft Excel displays °C, –, and — accurately.
        out.write(utf8Bom)
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    private fun csvEscape(value: String): String {
        val trimmedLeading = value.trimStart()
        val dangerousLead = trimmedLeading.firstOrNull()?.let { ch ->
            when {
                ch == '=' || ch == '+' || ch == '@' || ch == '\t' || ch == '\r' -> true
                ch == '-' && !safeNegativeNumberRegex.matches(value) && !safeNegativeRangeRegex.matches(value) -> true
                else -> false
            }
        } ?: false

        val safeValue = if (dangerousLead) "'$value" else value
        val needsQuotes =
            safeValue.contains(',') ||
                safeValue.contains('"') ||
                safeValue.contains('\n') ||
                safeValue.contains('\r')
        return if (needsQuotes) {
            "\"${safeValue.replace("\"", "\"\"")}\""
        } else {
            safeValue
        }
    }

    private data class WrappedPdfRow(
        val originalIndex: Int,
        val cells: List<List<String>>,
        val height: Float
    )

    private fun writePdf(out: OutputStream, data: GeneratedReportData) {
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        val contentWidth = pageWidth - margin * 2f
        val bottomLimit = pageHeight - 48f

        val navyColor = Color.parseColor("#132945")
        val inkColor = Color.parseColor("#182B48")
        val mutedColor = Color.parseColor("#506583")
        val frostBg = Color.parseColor("#F1F6FB")
        val altRowBg = Color.parseColor("#F8FAFC")
        val borderColor = Color.parseColor("#E0E6EF")
        val noticeBgColor = Color.parseColor("#FEF3C7")
        val noticeTextColor = Color.parseColor("#92400E")

        val headerBgPaint = Paint().apply { color = navyColor; style = Paint.Style.FILL }
        val cardBgPaint = Paint().apply { color = frostBg; style = Paint.Style.FILL }
        val noticeBgPaint = Paint().apply { color = noticeBgColor; style = Paint.Style.FILL }
        val altRowPaint = Paint().apply { color = altRowBg; style = Paint.Style.FILL }
        val borderPaint = Paint().apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 10f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D2E2F2")
            textSize = 9.5f
        }
        val metricLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedColor
            textSize = 8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val metricValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = navyColor
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val noticePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = noticeTextColor
            textSize = 8.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val tableHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 8.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            textSize = 8.2f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedColor
            textSize = 8.5f
        }

        val totalWeight = data.columnWeights.sum().coerceAtLeast(1f)
        val colWidths = data.columnWeights.map { (it / totalWeight) * contentWidth }

        // Pre-wrap every row (up to 2 lines per cell) and pre-paginate so every footer prints "Page X of Y".
        val singleLineHeight = 20f
        val twoLineHeight = 30f
        val wrappedRows = data.rows.mapIndexed { idx, row ->
            val wrappedCells = row.mapIndexed { colIdx, cell ->
                val width = (colWidths.getOrElse(colIdx) { 60f } - 8f).coerceAtLeast(12f)
                wrapText(cell, cellPaint, width, maxLines = 2)
            }
            val maxLines = wrappedCells.maxOfOrNull { it.size } ?: 1
            WrappedPdfRow(
                originalIndex = idx,
                cells = wrappedCells,
                height = if (maxLines > 1) twoLineHeight else singleLineHeight
            )
        }

        var firstPageStartY = margin + 86f
        if (data.summaryMetrics.isNotEmpty()) firstPageStartY += 60f
        if (!data.truncationNotice.isNullOrBlank()) firstPageStartY += 30f
        firstPageStartY += 24f

        val continuationStartY = margin + 24f

        val pages = mutableListOf<List<WrappedPdfRow>>()
        if (wrappedRows.isEmpty()) {
            pages.add(emptyList())
        } else {
            var currentPage = mutableListOf<WrappedPdfRow>()
            var simY = firstPageStartY
            for (row in wrappedRows) {
                if (simY + row.height > bottomLimit && currentPage.isNotEmpty()) {
                    pages.add(currentPage)
                    currentPage = mutableListOf()
                    simY = continuationStartY
                }
                currentPage.add(row)
                simY += row.height
            }
            if (currentPage.isNotEmpty()) {
                pages.add(currentPage)
            }
        }

        val totalPages = pages.size
        val document = PdfDocument()
        try {
            pages.forEachIndexed { pageIdx, pageRows ->
                val pageNumber = pageIdx + 1
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                )
                val canvas = page.canvas
                var y = margin

                if (pageNumber == 1) {
                    val bannerRect = RectF(margin, y, pageWidth - margin, y + 72f)
                    canvas.drawRoundRect(bannerRect, 10f, 10f, headerBgPaint)
                    canvas.drawText(
                        "CSISS · COLD STORAGE INVENTORY SUPPLY SYSTEM",
                        margin + 14f,
                        y + 20f,
                        brandPaint
                    )
                    canvas.drawText(
                        fitText(data.reportName, titlePaint, contentWidth - 28f),
                        margin + 14f,
                        y + 42f,
                        titlePaint
                    )
                    canvas.drawText(
                        fitText(
                            "Range: ${data.dateRangeLabel}  |  Generated: ${data.generatedAtLabel}",
                            subtitlePaint,
                            contentWidth - 28f
                        ),
                        margin + 14f,
                        y + 59f,
                        subtitlePaint
                    )
                    y += 86f

                    if (data.summaryMetrics.isNotEmpty()) {
                        val gap = 10f
                        val boxWidth =
                            (contentWidth - gap * (data.summaryMetrics.size - 1)) / data.summaryMetrics.size
                        data.summaryMetrics.forEachIndexed { idx, (label, value) ->
                            val left = margin + idx * (boxWidth + gap)
                            val rect = RectF(left, y, left + boxWidth, y + 46f)
                            canvas.drawRoundRect(rect, 8f, 8f, cardBgPaint)
                            canvas.drawRoundRect(rect, 8f, 8f, borderPaint)
                            canvas.drawText(
                                fitText(label.uppercase(Locale.ENGLISH), metricLabelPaint, boxWidth - 16f),
                                left + 10f,
                                y + 17f,
                                metricLabelPaint
                            )
                            canvas.drawText(
                                fitText(value, metricValPaint, boxWidth - 16f),
                                left + 10f,
                                y + 36f,
                                metricValPaint
                            )
                        }
                        y += 60f
                    }

                    if (!data.truncationNotice.isNullOrBlank()) {
                        val noticeRect = RectF(margin, y, pageWidth - margin, y + 22f)
                        canvas.drawRoundRect(noticeRect, 6f, 6f, noticeBgPaint)
                        canvas.drawText(
                            fitText(data.truncationNotice, noticePaint, contentWidth - 16f),
                            margin + 8f,
                            y + 14f,
                            noticePaint
                        )
                        y += 30f
                    }
                }

                val headerRect = RectF(margin, y, pageWidth - margin, y + 24f)
                canvas.drawRect(headerRect, headerBgPaint)
                var headerX = margin
                data.headers.forEachIndexed { idx, header ->
                    val width = colWidths.getOrElse(idx) { 60f }
                    canvas.drawText(
                        fitText(header, tableHeaderPaint, width - 8f),
                        headerX + 4f,
                        y + 15.5f,
                        tableHeaderPaint
                    )
                    headerX += width
                }
                y += 24f

                if (pageRows.isEmpty()) {
                    canvas.drawText(
                        "No records found for the selected criteria.",
                        margin + 6f,
                        y + 18f,
                        footerPaint
                    )
                } else {
                    pageRows.forEach { row ->
                        if (row.originalIndex % 2 == 1) {
                            canvas.drawRect(margin, y, pageWidth - margin, y + row.height, altRowPaint)
                        }
                        canvas.drawLine(margin, y + row.height, pageWidth - margin, y + row.height, borderPaint)

                        var x = margin
                        row.cells.forEachIndexed { colIdx, lines ->
                            val width = colWidths.getOrElse(colIdx) { 60f }
                            if (lines.size <= 1) {
                                val textY = if (row.height > singleLineHeight) y + 18f else y + 13.5f
                                canvas.drawText(lines.firstOrNull().orEmpty(), x + 4f, textY, cellPaint)
                            } else {
                                canvas.drawText(lines[0], x + 4f, y + 12f, cellPaint)
                                canvas.drawText(lines[1], x + 4f, y + 23.5f, cellPaint)
                            }
                            x += width
                        }
                        y += row.height
                    }
                }

                canvas.drawLine(margin, pageHeight - 36f, pageWidth - margin, pageHeight - 36f, borderPaint)
                canvas.drawText("CSISS Report Export", margin, pageHeight - 22f, footerPaint)
                val pageLabel = "Page $pageNumber of $totalPages"
                val labelWidth = footerPaint.measureText(pageLabel)
                canvas.drawText(pageLabel, pageWidth - margin - labelWidth, pageHeight - 22f, footerPaint)

                document.finishPage(page)
            }
            document.writeTo(out)
        } finally {
            document.close()
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val clean = text.replace('\n', ' ').replace('\r', ' ').trim()
        if (clean.isEmpty()) return listOf("")
        if (paint.measureText(clean) <= maxWidth || maxLines <= 1) {
            return listOf(fitText(clean, paint, maxWidth))
        }

        val firstCount = paint.breakText(clean, true, maxWidth, null)
        if (firstCount <= 0 || firstCount >= clean.length) {
            return listOf(fitText(clean, paint, maxWidth))
        }

        val lastSpace = clean.lastIndexOf(' ', startIndex = firstCount)
        val splitAt = if (lastSpace > firstCount / 3) lastSpace else firstCount
        val line1 = clean.substring(0, splitAt).trimEnd()
        val remainder = clean.substring(splitAt).trimStart()
        return if (remainder.isEmpty()) {
            listOf(line1)
        } else {
            listOf(line1, fitText(remainder, paint, maxWidth))
        }
    }

    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (maxWidth <= 0f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        val ellipsisWidth = paint.measureText(ellipsis)
        val count = paint.breakText(text, true, (maxWidth - ellipsisWidth).coerceAtLeast(0f), null)
        return if (count <= 0) ellipsis else text.substring(0, count).trimEnd() + ellipsis
    }
}
