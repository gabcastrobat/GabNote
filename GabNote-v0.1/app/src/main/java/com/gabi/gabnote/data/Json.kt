package com.gabi.gabnote.data

import com.gabi.gabnote.model.Notebook
import com.gabi.gabnote.model.Page
import com.gabi.gabnote.model.Stroke
import com.gabi.gabnote.model.Template
import com.gabi.gabnote.model.Tool
import org.json.JSONArray
import org.json.JSONObject

/** Conversión a/desde JSON con org.json (viene con Android, cero dependencias). */
object Json {

    private const val VERSION = 1

    // ---------- Cuadernos ----------

    fun notebooksToJson(list: List<Notebook>): String {
        val arr = JSONArray()
        for (nb in list) {
            val pages = JSONArray()
            nb.pageIds.forEach { pages.put(it) }
            arr.put(
                JSONObject()
                    .put("id", nb.id)
                    .put("title", nb.title)
                    .put("color", nb.color)
                    .put("template", nb.template.name)
                    .put("pages", pages)
                    .put("created", nb.createdAt)
                    .put("updated", nb.updatedAt)
            )
        }
        return JSONObject().put("v", VERSION).put("notebooks", arr).toString()
    }

    fun notebooksFromJson(text: String): List<Notebook> {
        val root = JSONObject(text)
        val arr = root.getJSONArray("notebooks")
        val out = ArrayList<Notebook>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pagesArr = o.getJSONArray("pages")
            val pages = List(pagesArr.length()) { pagesArr.getString(it) }
            out.add(
                Notebook(
                    id = o.getString("id"),
                    title = o.optString("title", "Sin título"),
                    color = o.optInt("color", 0xFF3949AB.toInt()),
                    template = templateOf(o.optString("template")),
                    pageIds = pages,
                    createdAt = o.optLong("created", 0L),
                    updatedAt = o.optLong("updated", 0L),
                )
            )
        }
        return out
    }

    // ---------- Páginas ----------

    fun pageToJson(page: Page): String {
        val strokes = JSONArray()
        for (s in page.strokes) {
            strokes.put(
                JSONObject()
                    .put("t", s.tool.name)
                    .put("c", s.color)
                    .put("w", s.width.toDouble())
                    .put("x", floats(s.xs, 10.0))
                    .put("y", floats(s.ys, 10.0))
                    .put("p", floats(s.ps, 100.0))
            )
        }
        return JSONObject()
            .put("v", VERSION)
            .put("id", page.id)
            .put("template", page.template.name)
            .put("strokes", strokes)
            .toString()
    }

    fun pageFromJson(text: String): Page {
        val o = JSONObject(text)
        val arr = o.optJSONArray("strokes") ?: JSONArray()
        val strokes = ArrayList<Stroke>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            val tool = runCatching { Tool.valueOf(s.getString("t")) }.getOrNull() ?: continue
            if (tool == Tool.ERASER) continue
            val xs = toFloats(s.getJSONArray("x"))
            val ys = toFloats(s.getJSONArray("y"))
            val ps = toFloats(s.getJSONArray("p"))
            if (xs.isEmpty() || xs.size != ys.size || xs.size != ps.size) continue
            strokes.add(Stroke(tool, s.getInt("c"), s.getDouble("w").toFloat(), xs, ys, ps))
        }
        return Page(
            id = o.getString("id"),
            template = templateOf(o.optString("template")),
            strokes = strokes,
        )
    }

    private fun templateOf(name: String?): Template =
        Template.entries.firstOrNull { it.name == name } ?: Template.BLANK

    /** Redondea para que los archivos no pesen de más (0.1 unidades es invisible a ojo). */
    private fun floats(a: FloatArray, factor: Double): JSONArray {
        val arr = JSONArray()
        for (v in a) arr.put(Math.round(v * factor) / factor)
        return arr
    }

    private fun toFloats(arr: JSONArray): FloatArray =
        FloatArray(arr.length()) { arr.getDouble(it).toFloat() }
}
