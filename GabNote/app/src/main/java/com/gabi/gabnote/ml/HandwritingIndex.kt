package com.gabi.gabnote.ml

import android.content.Context
import android.graphics.RectF
import android.os.BatteryManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.canvas.InkItem
import com.gabi.gabnote.canvas.PageItem
import com.gabi.gabnote.canvas.TextItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.PageTextEntity
import com.gabi.gabnote.data.repository.NoteRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Una línea reconocida y su caja en la hoja (Etapa 25b). */
@Serializable
data class TextSegment(val t: String, val l: Float, val tp: Float, val r: Float, val b: Float)

/**
 * Índice de lo escrito a mano (Etapa 25b): cada hoja se lee con ML Kit Digital Ink (español) y
 * el texto queda en la tabla FTS4 page_text para buscar desde la biblioteca.
 *
 * Para no trabar la escritura en el Helio G88, solo se lee con la app en segundo plano o con la
 * tablet cargando, una hoja a la vez, y se para en cuanto la app vuelve a la vista sin cargador.
 * Solo se leen las hojas nuevas o cuyo updatedAt cambió.
 */
object HandwritingIndex {

    const val TAG = "GabNoteIndex"
    private const val WORK_BACKGROUND = "index-handwriting"
    private const val WORK_CHARGING = "index-handwriting-charging"

    private val json = Json { ignoreUnknownKeys = true }
    private val segmentsSerializer = ListSerializer(TextSegment.serializer())

    /** La app está a la vista (lo actualiza GabNoteApp). */
    @Volatile
    var appVisible = false

    fun isCharging(context: Context): Boolean =
        context.getSystemService(BatteryManager::class.java)?.isCharging == true

    /** Último toque del usuario en el lienzo (reloj uptime). */
    @Volatile
    private var lastActivity = 0L

    /** El lienzo avisa en cada toque nuevo (dedo o lápiz). Barato: solo guarda la hora. */
    fun noteUserActivity() {
        lastActivity = android.os.SystemClock.uptimeMillis()
    }

    /**
     * ¿Se puede leer ahora sin molestar a la escritura?
     *
     * Arreglo (congelamientos): antes, con la tablet cargando (por ejemplo, conectada por USB) el
     * índice leía hojas con ML Kit MIENTRAS se escribía, y el Helio G88 se trababa. Ahora, con la
     * app a la vista, además de cargar hace falta que nadie haya tocado el lienzo en
     * [IDLE_BEFORE_INDEX_MS].
     */
    fun canRun(context: Context): Boolean {
        if (!appVisible) return true
        if (!isCharging(context)) return false
        return android.os.SystemClock.uptimeMillis() - lastActivity > IDLE_BEFORE_INDEX_MS
    }

    /** Tiempo sin tocar el lienzo antes de leer hojas con la app a la vista. */
    const val IDLE_BEFORE_INDEX_MS = 20_000L

    /** Al pasar la app a segundo plano. */
    fun scheduleBackground(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_BACKGROUND, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HandwritingIndexWorker>().setInitialDelay(5, TimeUnit.SECONDS).build(),
        )
    }

    /** Espera al cargador (aunque la app esté a la vista). */
    fun scheduleCharging(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_CHARGING, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HandwritingIndexWorker>()
                .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
                .setInitialDelay(5, TimeUnit.SECONDS)
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 60, TimeUnit.SECONDS)
                .build(),
        )
    }

    /**
     * Lee todas las hojas pendientes mientras [canContinue] lo permita. Devuelve cuántas leyó.
     * No hace nada si el modelo de español no está descargado.
     */
    suspend fun runPending(
        db: GabNoteDatabase,
        repository: NoteRepository,
        canContinue: () -> Boolean,
        onPage: (Int) -> Unit = {},
    ): Int {
        if (!Handwriting.isModelReady()) return 0
        val dao = db.pageTextDao()
        dao.deleteOrphans()
        var done = 0
        val failed = HashSet<Long>()
        while (true) {
            val ids = dao.pendingPageIds(20).filter { it !in failed }
            if (ids.isEmpty()) return done
            for (id in ids) {
                if (!canContinue()) return done
                try {
                    indexPage(db, repository, id)
                } catch (e: Exception) {
                    // El modelo falló con esta hoja: se intenta otra vez la próxima vez.
                    Log.w(TAG, "No se pudo leer la hoja $id", e)
                    failed += id
                }
                done++
                onPage(done)
            }
        }
    }

    /** Lee una hoja y guarda su texto. */
    suspend fun indexPage(db: GabNoteDatabase, repository: NoteRepository, pageId: Long) {
        val dao = db.pageTextDao()
        val updatedAt = dao.pageUpdatedAt(pageId) ?: return
        val segments = recognize(repository.itemsForPage(pageId))
        dao.put(
            PageTextEntity(
                pageId = pageId,
                text = segments.joinToString("\n") { it.t },
                updatedAt = updatedAt,
                segments = json.encodeToString(segmentsSerializer, segments),
            )
        )
    }

    /** Las líneas de la hoja, reconocidas, de arriba abajo. Los textos escritos con teclado van tal cual. */
    suspend fun recognize(items: List<PageItem>): List<TextSegment> {
        val out = ArrayList<TextSegment>()
        var previous = ""
        for (group in groupLines(items.filterIsInstance<InkItem>().filter { !it.pen.isHighlighter && !it.shape })) {
            val area = RectF(group.first().bounds!!.let { RectF(it.xMin, it.yMin, it.xMax, it.yMax) })
            for (s in group) s.bounds?.let { area.union(it.xMin, it.yMin, it.xMax, it.yMax) }
            val text = Handwriting.recognize(group, area, max = 1, preContext = previous.takeLast(20)).firstOrNull()
            if (!text.isNullOrBlank()) {
                out += TextSegment(text, area.left, area.top, area.right, area.bottom)
                previous = text
            }
        }
        for (t in items.filterIsInstance<TextItem>()) {
            if (t.text.isBlank()) continue
            val r = t.boundsRect()
            out += TextSegment(t.text, r.left, r.top, r.right, r.bottom)
        }
        return out.sortedWith(compareBy({ it.tp }, { it.l }))
    }

    /**
     * Agrupa los trazos en renglones (por la altura de su centro) y cada renglón en pedazos
     * separados por un hueco grande (por ejemplo, las dos columnas de una hoja Cornell).
     */
    fun groupLines(inks: List<InkItem>): List<List<InkItem>> {
        val withBounds = inks.filter { it.bounds != null }
        if (withBounds.isEmpty()) return emptyList()
        val heights = withBounds.map { it.bounds!!.let { b -> b.yMax - b.yMin } }.sorted()
        // Alto típico de una letra: la mediana, sin contar los puntos y rayitas.
        val h = (heights.filter { it > 3f }.let { if (it.isEmpty()) heights else it }).let { it[it.size / 2] }.coerceAtLeast(8f)
        fun cy(i: InkItem) = i.bounds!!.let { (it.yMin + it.yMax) / 2 }
        fun cx(i: InkItem) = i.bounds!!.let { (it.xMin + it.xMax) / 2 }

        val lines = ArrayList<MutableList<InkItem>>()
        val centers = ArrayList<Float>()
        for (item in withBounds.sortedBy { cy(it) }) {
            val c = cy(item)
            val last = lines.lastIndex
            if (last >= 0 && abs(c - centers[last]) < h * 0.75f) {
                lines[last] += item
                centers[last] = lines[last].map { cy(it) }.average().toFloat()
            } else {
                lines += mutableListOf(item)
                centers += c
            }
        }
        val out = ArrayList<List<InkItem>>()
        for (line in lines) {
            var current = ArrayList<InkItem>()
            var right = Float.NEGATIVE_INFINITY
            for (item in line.sortedBy { cx(it) }) {
                val b = item.bounds!!
                if (current.isNotEmpty() && b.xMin - right > h * 2.5f) {
                    out += current
                    current = ArrayList()
                    right = Float.NEGATIVE_INFINITY
                }
                current += item
                right = maxOf(right, b.xMax)
            }
            if (current.isNotEmpty()) out += current
        }
        return out
    }

    fun segmentsOf(text: String): List<TextSegment> =
        runCatching { json.decodeFromString(segmentsSerializer, text) }.getOrDefault(emptyList())

    /**
     * Zona de la hoja donde está la primera palabra buscada: la línea que la tiene, recortada
     * más o menos a la palabra (según su posición dentro del texto de la línea).
     */
    fun zoneOf(segments: List<TextSegment>, words: List<String>, normalize: (String) -> String): RectF? {
        val word = words.firstOrNull() ?: return null
        for (s in segments) {
            val text = normalize(s.t)
            val at = text.indexOf(word)
            if (at < 0) continue
            // Hasta el final de la palabra que empieza con lo buscado.
            var end = at + word.length
            while (end < text.length && !text[end].isWhitespace()) end++
            val n = text.length.coerceAtLeast(1)
            val w = s.r - s.l
            val pad = (s.b - s.tp) * 0.2f
            return RectF(s.l + w * at / n - pad, s.tp - pad, s.l + w * end / n + pad, s.b + pad)
        }
        return segments.firstOrNull()?.let { RectF(it.l, it.tp, it.r, it.b) }
    }
}

/** Lee las hojas pendientes; para en cuanto la app vuelve a la vista sin cargador. */
class HandwritingIndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as GabNoteApp
        if (!HandwritingIndex.canRun(app)) {
            // Con cargador pero en plena escritura: se reintenta más tarde en vez de perder el turno.
            return if (HandwritingIndex.appVisible && HandwritingIndex.isCharging(app)) Result.retry() else Result.success()
        }
        val start = System.currentTimeMillis()
        val n = HandwritingIndex.runPending(app.database, app.repository, canContinue = { HandwritingIndex.canRun(app) && !isStopped })
        if (n > 0) {
            Log.i(HandwritingIndex.TAG, "Leídas $n hojas en ${System.currentTimeMillis() - start} ms")
            // Etapa 39: el texto nuevo sube a la nube con la próxima sincronización (para SyntaxStudy).
            com.gabi.gabnote.sync.SyncPrefs(app).pageTextDirty = true
            app.sync.requestSync(delaySeconds = 30)
        }
        // Se paró porque volviste a escribir: lo que falta se lee más tarde (WorkManager reintenta).
        if (!isStopped && HandwritingIndex.appVisible && HandwritingIndex.isCharging(app) &&
            !HandwritingIndex.canRun(app)
        ) return Result.retry()
        return Result.success()
    }
}
