package com.gabi.gabnote.render

import android.graphics.pdf.PdfDocument
import com.gabi.gabnote.model.PAGE_W
import com.gabi.gabnote.model.Page
import java.io.OutputStream

/** Exporta páginas a un PDF tamaño A4 (vectorial: los trazos no se pixelan). */
object PdfExporter {
    private const val A4_W = 595 // puntos PDF
    private const val A4_H = 842

    fun export(out: OutputStream, pages: List<Page>) {
        val doc = PdfDocument()
        try {
            pages.forEachIndexed { i, page ->
                val info = PdfDocument.PageInfo.Builder(A4_W, A4_H, i + 1).create()
                val pdfPage = doc.startPage(info)
                PageRenderer.drawPage(pdfPage.canvas, page, A4_W / PAGE_W)
                doc.finishPage(pdfPage)
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }
}
