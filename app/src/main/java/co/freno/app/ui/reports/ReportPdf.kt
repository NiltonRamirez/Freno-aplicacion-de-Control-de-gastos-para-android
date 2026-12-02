package co.freno.app.ui.reports

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import co.freno.core.MonthlyReport
import co.freno.core.ReportBuilder
import java.io.File

/** Genera el PDF del reporte y abre el menú de compartir de Android. */
object ReportPdf {
    private const val PAGE_W = 595 // A4 en puntos
    private const val PAGE_H = 842
    private const val MARGIN = 48f

    fun share(context: Context, report: MonthlyReport) {
        val file = write(context, report)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Freno · Reporte de ${ReportBuilder.monthName(report.month)}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Compartir reporte").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun write(context: Context, report: MonthlyReport): File {
        val doc = PdfDocument()
        val title = Paint().apply { textSize = 20f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val heading = Paint().apply { textSize = 14f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val body = Paint().apply { textSize = 11f; isAntiAlias = true }
        val right = Paint(body).apply { textAlign = Paint.Align.RIGHT; typeface = Typeface.DEFAULT_BOLD }

        var pageNumber = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create())
        var y = MARGIN
        fun ensure(space: Float) {
            if (y + space > PAGE_H - MARGIN) {
                doc.finishPage(page)
                pageNumber++
                page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create())
                y = MARGIN
            }
        }
        fun text(t: String, p: Paint, lineHeight: Float) {
            // Corta líneas largas para que quepan en el ancho de la página.
            val maxWidth = PAGE_W - 2 * MARGIN
            var rest = t
            while (rest.isNotEmpty()) {
                val n = p.breakText(rest, true, maxWidth, null).coerceAtLeast(1)
                val cut = if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > 0 } ?: n else n
                ensure(lineHeight)
                y += lineHeight
                page.canvas.drawText(rest.substring(0, cut).trim(), MARGIN, y, p)
                rest = rest.substring(cut).trimStart()
            }
        }

        text("Freno · Reporte de ${ReportBuilder.monthName(report.month)}" + if (report.partial) " (parcial)" else "", title, 26f)
        y += 8f
        ReportBuilder.highlights(report).forEach { text("• $it", body, 16f) }
        ReportBuilder.sections(report).forEach { section ->
            y += 12f
            text(section.title, heading, 20f)
            section.rows.forEach { (label, value) ->
                ensure(16f)
                y += 16f
                page.canvas.drawText(label, MARGIN, y, body)
                page.canvas.drawText(value, PAGE_W - MARGIN, y, right)
            }
        }
        y += 16f
        text("Saldos al momento de generar el reporte. Intereses aproximados con las tasas registradas.", body, 14f)
        doc.finishPage(page)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "freno-reporte-${report.month}.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }
}
