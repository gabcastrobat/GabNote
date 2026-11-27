package com.gabi.gabnote.canvas

import com.gabi.gabnote.tools.ShapeKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Autoforma: reconoce una figura dibujada a mano (detector propio, sin red ni modelos) y da su
 * versión perfecta. Figuras: línea, flecha, círculo, elipse, cuadrado, rectángulo, triángulo,
 * rombo y estrella. Si no está seguro, devuelve null y el trazo queda tal cual.
 * Todo en coordenadas de la hoja.
 */
object AutoShape {

    sealed interface Result {
        val outline: FloatArray
    }

    /** Línea o flecha: se ajusta moviendo la punta. */
    class Open(val kind: ShapeKind, val x0: Float, val y0: Float, val x1: Float, val y1: Float) : Result {
        override val outline: FloatArray get() = Shapes.outline(kind, x0, y0, x1, y1)
    }

    /** Figura cerrada: se ajusta agrandándola o achicándola desde su centro. */
    class Closed(override val outline: FloatArray, val cx: Float, val cy: Float) : Result

    /**
     * Figura ajustada con el lápiz todavía apoyado: [holdX],[holdY] es donde estaba al
     * convertirse y [px],[py] donde está ahora.
     */
    fun adjusted(result: Result, holdX: Float, holdY: Float, px: Float, py: Float): FloatArray = when (result) {
        is Open -> Shapes.outline(result.kind, result.x0, result.y0, px, py)
        is Closed -> {
            val d0 = hypot(holdX - result.cx, holdY - result.cy).coerceAtLeast(1f)
            val k = (hypot(px - result.cx, py - result.cy) / d0).coerceIn(0.2f, 5f)
            val out = result.outline.copyOf()
            for (i in 0 until out.size / 2) {
                out[2 * i] = result.cx + (out[2 * i] - result.cx) * k
                out[2 * i + 1] = result.cy + (out[2 * i + 1] - result.cy) * k
            }
            out
        }
    }

    fun recognize(points: FloatArray): Result? {
        val n = points.size / 2
        if (n < 6) return null
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in 0 until n) {
            l = min(l, points[2 * i]); r = max(r, points[2 * i])
            t = min(t, points[2 * i + 1]); b = max(b, points[2 * i + 1])
        }
        val diag = hypot(r - l, b - t)
        if (diag < 30f) return null // demasiado chico: probablemente una letra

        val gap = hypot(points[0] - points[2 * n - 2], points[1] - points[2 * n - 1])
        val closed = gap < max(0.2f * diag, 20f)
        return if (closed) closedShape(points, l, t, r, b, diag) else arrow(points, diag) ?: line(points)
    }

    // ---- Abiertas ----------------------------------------------------------------------------

    /** Línea: ningún punto se aleja más de un 5 % del largo de la recta inicio–fin. */
    private fun line(p: FloatArray): Result? {
        val n = p.size / 2
        val x0 = p[0]; val y0 = p[1]; val x1 = p[2 * n - 2]; val y1 = p[2 * n - 1]
        val len = hypot(x1 - x0, y1 - y0)
        if (len < 40f) return null
        var dev = 0f
        for (i in 0 until n) dev = max(dev, distToLine(p[2 * i], p[2 * i + 1], x0, y0, x1, y1))
        return if (dev < 0.05f * len) Open(ShapeKind.LINE, x0, y0, x1, y1) else null
    }

    /**
     * Flecha de un trazo: un cuerpo largo y, desde la punta, una o dos rayitas que vuelven hacia
     * atrás (la cabeza). El cuerpo es el primer tramo y ocupa más de la mitad del recorrido.
     */
    private fun arrow(p: FloatArray, diag: Float): Result? {
        val v = simplifyOpen(p, 0.05f * diag)
        val m = v.size / 2
        if (m < 3) return null
        val sx = v[0]; val sy = v[1]; val tx = v[2]; val ty = v[3]
        val shaft = hypot(tx - sx, ty - sy)
        // Recorrido medido sobre la versión simplificada: el temblor del pulso no lo alarga.
        if (shaft < 60f || shaft < 0.5f * pathLength(v)) return null
        var barbs = 0
        for (k in 2 until m) {
            val bx = v[2 * k]; val by = v[2 * k + 1]
            val d = hypot(bx - tx, by - ty)
            if (d > 0.55f * shaft) return null // algo lejos de la punta: no es una cabeza
            if (d > 0.08f * shaft) {
                // La rayita tiene que volver hacia el comienzo (menos de 75° respecto del cuerpo).
                if (angleBetween(bx - tx, by - ty, sx - tx, sy - ty) > 75.0) return null
                barbs++
            }
        }
        return if (barbs >= 1) Open(ShapeKind.ARROW, sx, sy, tx, ty) else null
    }

    // ---- Cerradas ----------------------------------------------------------------------------

    private fun closedShape(p: FloatArray, l: Float, t: Float, r: Float, b: Float, diag: Float): Result? {
        val n = p.size / 2
        val cx = (l + r) / 2; val cy = (t + b) / 2
        val rx = max((r - l) / 2, 1f); val ry = max((b - t) / 2, 1f)

        // Círculo / elipse: la distancia "normalizada" al centro es casi 1 en todos los puntos.
        var err = 0f
        for (i in 0 until n) {
            val dx = (p[2 * i] - cx) / rx
            val dy = (p[2 * i + 1] - cy) / ry
            err += abs(sqrt(dx * dx + dy * dy) - 1f)
        }
        err /= n
        if (err < 0.08f) {
            val ratio = rx / ry
            return if (ratio in 0.85f..1.18f) {
                val rr = (rx + ry) / 2
                Closed(Shapes.outline(ShapeKind.CIRCLE, cx - rr, cy - rr, cx + rr, cy + rr), cx, cy)
            } else {
                Closed(Shapes.outline(ShapeKind.ELLIPSE, l, t, r, b), cx, cy)
            }
        }

        val v = simplifyClosed(p, 0.06f * diag, 0.1f * diag)
        val k = v.size / 2
        val (gx, gy) = centroid(v)
        return when (k) {
            3 -> Closed(closePath(v), gx, gy)
            4 -> quad(v, l, t, r, b, diag)
            5 -> pentagram(v, gx, gy)
            in 9..11 -> outlineStar(v, gx, gy)
            else -> null
        }
    }

    /** Cuatro vértices: rectángulo/cuadrado si los ángulos son casi rectos; rombo si los vértices caen en los puntos medios de su caja. */
    private fun quad(v: FloatArray, l: Float, t: Float, r: Float, b: Float, diag: Float): Result? {
        val angles = (0 until 4).map { interiorAngle(v, it) }
        if (angles.all { abs(it - 90.0) < 18.0 }) {
            // Rectángulo (puede estar girado): lados promediados y dirección del primer lado.
            val a = (dist(v, 0, 1) + dist(v, 3, 2)) / 2
            val c = (dist(v, 0, 3) + dist(v, 1, 2)) / 2
            var ux = (v[2] - v[0]) + (v[4] - v[6])
            var uy = (v[3] - v[1]) + (v[5] - v[7])
            val ul = hypot(ux, uy).coerceAtLeast(0.001f)
            ux /= ul; uy /= ul
            // Casi horizontal/vertical: se endereza del todo.
            val ang = Math.toDegrees(atan2(uy, ux).toDouble())
            val snap = Math.round(ang / 90.0) * 90.0
            if (abs(ang - snap) < 8.0) {
                ux = cos(Math.toRadians(snap)).toFloat(); uy = sin(Math.toRadians(snap)).toFloat()
            }
            var w = a; var h = c
            if (abs(w - h) < 0.12f * max(w, h)) { w = (w + h) / 2; h = w } // cuadrado
            val (gx, gy) = centroid(v)
            val nx = -uy; val ny = ux
            val pts = floatArrayOf(
                gx - ux * w / 2 - nx * h / 2, gy - uy * w / 2 - ny * h / 2,
                gx + ux * w / 2 - nx * h / 2, gy + uy * w / 2 - ny * h / 2,
                gx + ux * w / 2 + nx * h / 2, gy + uy * w / 2 + ny * h / 2,
                gx - ux * w / 2 + nx * h / 2, gy - uy * w / 2 + ny * h / 2,
            )
            return Closed(closePath(pts), gx, gy)
        }
        // Rombo: cada vértice cerca de un punto medio distinto de los lados de su caja.
        val mids = floatArrayOf((l + r) / 2, t, r, (t + b) / 2, (l + r) / 2, b, l, (t + b) / 2)
        val used = BooleanArray(4)
        for (i in 0 until 4) {
            var best = -1
            var bestD = Float.MAX_VALUE
            for (j in 0 until 4) {
                if (used[j]) continue
                val d = hypot(v[2 * i] - mids[2 * j], v[2 * i + 1] - mids[2 * j + 1])
                if (d < bestD) { bestD = d; best = j }
            }
            if (best < 0 || bestD > 0.18f * diag) return null
            used[best] = true
        }
        return Closed(Shapes.outline(ShapeKind.RHOMBUS, l, t, r, b), (l + r) / 2, (t + b) / 2)
    }

    /** Estrella de cinco puntas dibujada de un trazo cruzado: 5 vértices muy agudos. */
    private fun pentagram(v: FloatArray, cx: Float, cy: Float): Result? {
        if ((0 until 5).any { interiorAngle(v, it) > 60.0 }) return null
        var radius = 0f
        for (i in 0 until 5) radius += hypot(v[2 * i] - cx, v[2 * i + 1] - cy)
        radius /= 5
        val first = atan2(v[1] - cy, v[0] - cx)
        return Closed(star(cx, cy, radius, 0.4f, nearestTop(first)), cx, cy)
    }

    /** Estrella dibujada por su contorno: vértices que alternan lejos y cerca del centro. */
    private fun outlineStar(v: FloatArray, cx: Float, cy: Float): Result? {
        val k = v.size / 2
        val radii = FloatArray(k) { hypot(v[2 * it] - cx, v[2 * it + 1] - cy) }
        val sorted = radii.sorted()
        val outer = sorted.takeLast(5).average().toFloat()
        val inner = sorted.take(k - 5).average().toFloat()
        val ratio = inner / outer
        if (ratio !in 0.2f..0.7f) return null
        // Alternancia: al menos 8 cambios entre "lejos" y "cerca" en la vuelta.
        val mid = (outer + inner) / 2
        var changes = 0
        for (i in 0 until k) if ((radii[i] > mid) != (radii[(i + 1) % k] > mid)) changes++
        if (changes < 8) return null
        val tip = radii.indices.maxBy { radii[it] }
        val first = atan2(v[2 * tip + 1] - cy, v[2 * tip] - cx)
        return Closed(star(cx, cy, outer, ratio, nearestTop(first)), cx, cy)
    }

    /** Estrella regular: [angle0] es el ángulo de una punta. */
    private fun star(cx: Float, cy: Float, radius: Float, inner: Float, angle0: Float): FloatArray {
        val out = FloatArray(22)
        for (i in 0..10) {
            val a = angle0 + (PI * i / 5).toFloat()
            val rr = if (i % 2 == 0) radius else radius * inner
            out[2 * i] = cx + rr * cos(a)
            out[2 * i + 1] = cy + rr * sin(a)
        }
        return out
    }

    /** Endereza la estrella si una punta quedó casi hacia arriba (±12°). */
    private fun nearestTop(angle: Float): Float {
        val up = (-PI / 2).toFloat()
        val step = (2 * PI / 5).toFloat()
        var best = angle
        for (i in 0 until 5) {
            val a = angle + i * step
            val diff = abs(atan2(sin(a - up), cos(a - up)))
            if (diff < Math.toRadians(12.0)) best = up - i * step
        }
        return best
    }

    // ---- Geometría ---------------------------------------------------------------------------

    private fun closePath(v: FloatArray): FloatArray = v + floatArrayOf(v[0], v[1])

    private fun centroid(v: FloatArray): Pair<Float, Float> {
        var x = 0f; var y = 0f
        val k = v.size / 2
        for (i in 0 until k) { x += v[2 * i]; y += v[2 * i + 1] }
        return x / k to y / k
    }

    private fun dist(v: FloatArray, i: Int, j: Int) = hypot(v[2 * i] - v[2 * j], v[2 * i + 1] - v[2 * j + 1])

    private fun interiorAngle(v: FloatArray, i: Int): Double {
        val k = v.size / 2
        val p = (i - 1 + k) % k
        val n = (i + 1) % k
        return angleBetween(v[2 * p] - v[2 * i], v[2 * p + 1] - v[2 * i + 1], v[2 * n] - v[2 * i], v[2 * n + 1] - v[2 * i + 1])
    }

    private fun angleBetween(ax: Float, ay: Float, bx: Float, by: Float): Double {
        val la = hypot(ax, ay); val lb = hypot(bx, by)
        if (la < 1e-3f || lb < 1e-3f) return 180.0
        val c = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(c.toDouble()))
    }

    private fun pathLength(p: FloatArray): Float {
        var len = 0f
        for (i in 1 until p.size / 2) len += hypot(p[2 * i] - p[2 * i - 2], p[2 * i + 1] - p[2 * i - 1])
        return len
    }

    private fun distToLine(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0; val dy = y1 - y0
        val len = hypot(dx, dy)
        if (len < 1e-3f) return hypot(px - x0, py - y0)
        return abs((px - x0) * dy - (py - y0) * dx) / len
    }

    /** Ramer–Douglas–Peucker en un trazo abierto. */
    private fun simplifyOpen(p: FloatArray, eps: Float): FloatArray {
        val n = p.size / 2
        val keep = BooleanArray(n)
        keep[0] = true; keep[n - 1] = true
        rdp(p, 0, n - 1, eps, keep)
        val out = ArrayList<Float>()
        for (i in 0 until n) if (keep[i]) { out += p[2 * i]; out += p[2 * i + 1] }
        return out.toFloatArray()
    }

    /** Ramer–Douglas–Peucker en un contorno cerrado; une vértices muy cercanos. */
    private fun simplifyClosed(p: FloatArray, eps: Float, merge: Float): FloatArray {
        val n = p.size / 2
        var far = 0
        var best = 0f
        for (i in 1 until n) {
            val d = hypot(p[2 * i] - p[0], p[2 * i + 1] - p[1])
            if (d > best) { best = d; far = i }
        }
        val keep = BooleanArray(n)
        keep[0] = true; keep[far] = true
        rdp(p, 0, far, eps, keep)
        rdp(p, far, n - 1, eps, keep)
        val out = ArrayList<Float>()
        for (i in 0 until n) if (keep[i]) {
            val x = p[2 * i]; val y = p[2 * i + 1]
            if (out.size >= 2 && hypot(x - out[out.size - 2], y - out[out.size - 1]) < merge) continue
            out += x; out += y
        }
        if (out.size >= 4 && hypot(out[0] - out[out.size - 2], out[1] - out[out.size - 1]) < merge) {
            out.removeAt(out.size - 1); out.removeAt(out.size - 1)
        }
        // Quitar vértices casi alineados con sus vecinos (más de 155°): son temblor del pulso,
        // no esquinas de la figura.
        var v = out.toFloatArray()
        var changed = true
        while (changed && v.size / 2 > 3) {
            changed = false
            for (i in 0 until v.size / 2) {
                if (interiorAngle(v, i) > 155.0) {
                    v = v.copyOfRange(0, 2 * i) + v.copyOfRange(2 * i + 2, v.size)
                    changed = true
                    break
                }
            }
        }
        return v
    }

    private fun rdp(p: FloatArray, from: Int, to: Int, eps: Float, keep: BooleanArray) {
        if (to <= from + 1) return
        var idx = -1
        var best = 0f
        for (i in from + 1 until to) {
            val d = distToLine(p[2 * i], p[2 * i + 1], p[2 * from], p[2 * from + 1], p[2 * to], p[2 * to + 1])
            if (d > best) { best = d; idx = i }
        }
        if (best > eps && idx >= 0) {
            keep[idx] = true
            rdp(p, from, idx, eps, keep)
            rdp(p, idx, to, eps, keep)
        }
    }
}
