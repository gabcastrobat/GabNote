package com.gabi.gabnote.canvas

import android.graphics.RectF
import java.io.File
import java.io.RandomAccessFile

/**
 * Enlaces en el PDF exportado (Etapa 28). android.graphics.pdf.PdfDocument no sabe agregarlos,
 * así que se agregan después, con una "actualización incremental": al final del archivo se
 * escriben las páginas que tienen enlaces (copiadas, con su lista /Annots), las anotaciones /Link
 * y una tabla xref nueva que apunta a la anterior (/Prev). Lo que ya estaba escrito no se toca, así
 * que cualquier lector de PDF lo abre como antes y, además, con los enlaces.
 *
 * Solo entiende el PDF que escribe PdfDocument (Skia): tabla xref clásica, sin flujos de objetos.
 * Si encuentra otra cosa no toca el archivo (el PDF queda sin enlaces, nunca dañado).
 */
object PdfLinkWriter {

    /** Un enlace en una página del PDF. [rect] en puntos del PDF (origen abajo a la izquierda). */
    sealed interface Link {
        val page: Int
        val rect: RectF

        class Uri(override val page: Int, override val rect: RectF, val uri: String) : Link

        /** A otra página de este mismo PDF ([target], desde 0), a su borde de arriba ([targetTop], en puntos). */
        class GoTo(override val page: Int, override val rect: RectF, val target: Int, val targetTop: Float) : Link
    }

    /** Agrega [links] a [file]. Devuelve false (y no cambia nada) si el PDF no es como se espera. */
    fun addLinks(file: File, links: List<Link>): Boolean {
        if (links.isEmpty()) return true
        val text = String(file.readBytes(), Charsets.ISO_8859_1) // 1 byte = 1 carácter: los offsets coinciden
        val structure = parse(text) ?: return false
        val pages = structure.pages
        if (links.any { it.page !in pages.indices || (it is Link.GoTo && it.target !in pages.indices) }) return false

        val out = StringBuilder()
        val offsets = sortedMapOf<Int, Long>()
        var next = structure.size
        var position = file.length() + 1 // se escribe "\n" primero
        out.append('\n')

        fun write(num: Int, body: String) {
            offsets[num] = position
            val obj = "$num 0 obj\n$body\nendobj\n"
            out.append(obj)
            position += obj.length
        }

        for ((pageIndex, pageLinks) in links.groupBy { it.page }) {
            val pageNum = pages[pageIndex]
            val annots = pageLinks.map { link ->
                val num = next++
                val r = link.rect
                val action = when (link) {
                    is Link.Uri -> "/A <</S /URI /URI (${escape(asciiUri(link.uri))})>>"
                    // Como acción GoTo (no /Dest suelto): así lo leen todos los lectores, también el de Android.
                    is Link.GoTo -> "/A <</S /GoTo /D [${pages[link.target]} 0 R /XYZ 0 ${f(link.targetTop)} 0]>>"
                }
                write(num, "<</Type /Annot /Subtype /Link /Rect [${f(r.left)} ${f(r.bottom)} ${f(r.right)} ${f(r.top)}] /Border [0 0 0] $action>>")
                num
            }
            val dict = structure.objectBody(pageNum) ?: return false
            val end = dict.lastIndexOf(">>")
            if (end < 0 || dict.contains("/Annots")) return false
            val refs = annots.joinToString(" ") { "$it 0 R" }
            write(pageNum, dict.substring(0, end) + "\n/Annots [$refs]" + dict.substring(end))
        }

        // Tabla xref de lo nuevo: una sección por objeto (cada entrada mide exactamente 20 bytes).
        val xrefAt = position
        out.append("xref\n")
        for ((num, at) in offsets) out.append("$num 1\n").append(String.format("%010d 00000 n\r\n", at))
        val info = structure.info?.let { " /Info $it 0 R" } ?: ""
        out.append("trailer\n<</Size $next /Root ${structure.root} 0 R$info /Prev ${structure.xref}>>\n")
        out.append("startxref\n$xrefAt\n%%EOF\n")

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(raf.length())
            raf.write(out.toString().toByteArray(Charsets.ISO_8859_1))
        }
        return true
    }

    private class Structure(
        val text: String,
        val xref: Long,
        val size: Int,
        val root: Int,
        val info: Int?,
        val offsets: Map<Int, Int>,
        val pages: List<Int>,
    ) {
        /** El diccionario de un objeto (lo que hay entre "obj" y "endobj"). */
        fun objectBody(num: Int): String? {
            val at = offsets[num] ?: return null
            val start = text.indexOf("obj", at).takeIf { it >= 0 }?.plus(3) ?: return null
            val end = text.indexOf("endobj", start).takeIf { it >= 0 } ?: return null
            return text.substring(start, end).trim()
        }
    }

    private fun parse(text: String): Structure? {
        val sx = text.lastIndexOf("startxref")
        if (sx < 0) return null
        val xref = Regex("""startxref\s+(\d+)""").find(text, sx)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        if (!text.startsWith("xref", xref.toInt())) return null // xref en flujo: no es de PdfDocument

        // Tabla xref: subsecciones "inicio cantidad" y entradas "offset gen n|f".
        val offsets = HashMap<Int, Int>()
        var i = xref.toInt() + 4
        val header = Regex("""\s*(\d+)\s+(\d+)\s*""")
        while (true) {
            val h = header.matchAt(text, i) ?: break
            val first = h.groupValues[1].toInt()
            val count = h.groupValues[2].toInt()
            i = h.range.last + 1
            for (k in 0 until count) {
                val entry = text.substring(i, minOf(i + 20, text.length))
                val m = Regex("""(\d{10}) (\d{5}) ([nf])""").find(entry) ?: return null
                if (m.groupValues[3] == "n") offsets[first + k] = m.groupValues[1].toInt()
                i += 20
            }
        }
        val trailerAt = text.indexOf("trailer", i).takeIf { it >= 0 } ?: return null
        val trailer = text.substring(trailerAt, text.indexOf("startxref", trailerAt).takeIf { it >= 0 } ?: text.length)
        val size = Regex("""/Size\s+(\d+)""").find(trailer)?.groupValues?.get(1)?.toInt() ?: return null
        val root = Regex("""/Root\s+(\d+)\s+0\s+R""").find(trailer)?.groupValues?.get(1)?.toInt() ?: return null
        val info = Regex("""/Info\s+(\d+)\s+0\s+R""").find(trailer)?.groupValues?.get(1)?.toInt()
        if (trailer.contains("/Prev") || text.contains("/ObjStm")) return null // ya tenía actualizaciones: no se arriesga

        val partial = Structure(text, xref, size, root, info, offsets, emptyList())
        val catalog = partial.objectBody(root) ?: return null
        val pagesRoot = Regex("""/Pages\s+(\d+)\s+0\s+R""").find(catalog)?.groupValues?.get(1)?.toInt() ?: return null
        val pages = ArrayList<Int>()
        fun walk(num: Int, depth: Int): Boolean {
            if (depth > 32) return false
            val body = partial.objectBody(num) ?: return false
            return if (Regex("""/Type\s*/Pages\b""").containsMatchIn(body)) {
                val kids = Regex("""/Kids\s*\[([^\]]*)]""").find(body)?.groupValues?.get(1) ?: return false
                Regex("""(\d+)\s+0\s+R""").findAll(kids).all { walk(it.groupValues[1].toInt(), depth + 1) }
            } else {
                pages += num
                true
            }
        }
        if (!walk(pagesRoot, 0)) return null
        return Structure(text, xref, size, root, info, offsets, pages)
    }

    private fun f(v: Float) = String.format(java.util.Locale.US, "%.2f", v)

    /** Cadena literal de PDF: \, ( y ) se escapan. */
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")

    /** Lo que no es ASCII imprimible va con %XX (UTF-8), como en una dirección web. */
    private fun asciiUri(uri: String): String = buildString {
        for (b in uri.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if (c in 0x21..0x7E) append(c.toChar()) else append('%').append(String.format("%02X", c))
        }
    }
}
