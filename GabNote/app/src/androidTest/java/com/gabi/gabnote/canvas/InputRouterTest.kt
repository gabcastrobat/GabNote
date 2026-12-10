package com.gabi.gabnote.canvas

import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Reglas de entrada: lápiz y dedo (CLAUDE.md) y modo dedo del celular (Etapa 19). */
@RunWith(AndroidJUnit4::class)
class InputRouterTest {

    private class Recorder : InputTarget {
        val calls = mutableListOf<String>()
        override fun onStylus(event: MotionEvent) { calls += "stylus:${name(event)}" }
        override fun onStylusCanceled(event: MotionEvent) { calls += "canceled" }
        override fun onFinger(event: MotionEvent) { calls += "finger:${name(event)}" }
        private fun name(e: MotionEvent) = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> "down"
            MotionEvent.ACTION_POINTER_DOWN -> "pdown"
            MotionEvent.ACTION_MOVE -> "move"
            MotionEvent.ACTION_POINTER_UP -> "pup"
            MotionEvent.ACTION_UP -> "up"
            MotionEvent.ACTION_CANCEL -> "cancel"
            else -> "otro"
        }
    }

    private fun event(
        action: Int, time: Long, count: Int, actionIndex: Int = 0,
        tool: Int = MotionEvent.TOOL_TYPE_FINGER,
    ): MotionEvent {
        val props = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = tool } }
        val coords = Array(count) { i -> MotionEvent.PointerCoords().apply { x = 100f + 50 * i; y = 200f; pressure = 1f } }
        return MotionEvent.obtain(
            0L, time, action or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), count, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }

    private fun Recorder.route(router: InputRouter, vararg events: MotionEvent) = events.forEach { router.onTouchEvent(it) }

    @Test
    fun tablet_el_dedo_nunca_dibuja() {
        val r = Recorder()
        val router = InputRouter(r)
        r.route(router, event(MotionEvent.ACTION_DOWN, 0, 1), event(MotionEvent.ACTION_MOVE, 16, 1), event(MotionEvent.ACTION_UP, 32, 1))
        assertEquals(listOf("finger:down", "finger:move", "finger:up"), r.calls)
    }

    @Test
    fun modo_dedo_un_dedo_dibuja() {
        val r = Recorder()
        val router = InputRouter(r).apply { fingerDraws = true }
        r.route(router, event(MotionEvent.ACTION_DOWN, 0, 1), event(MotionEvent.ACTION_MOVE, 16, 1), event(MotionEvent.ACTION_UP, 32, 1))
        assertEquals(listOf("stylus:down", "stylus:move", "stylus:up"), r.calls)
    }

    @Test
    fun modo_dedo_dos_dedos_enseguida_navegan() {
        val r = Recorder()
        val router = InputRouter(r).apply { fingerDraws = true }
        r.route(
            router,
            event(MotionEvent.ACTION_DOWN, 0, 1),
            event(MotionEvent.ACTION_POINTER_DOWN, 100, 2, actionIndex = 1),
            event(MotionEvent.ACTION_MOVE, 120, 2),
            event(MotionEvent.ACTION_POINTER_UP, 200, 2, actionIndex = 1),
            event(MotionEvent.ACTION_UP, 220, 1),
        )
        assertEquals(
            listOf("stylus:down", "canceled", "finger:down", "finger:pdown", "finger:move", "finger:pup", "finger:up"),
            r.calls,
        )
    }

    @Test
    fun modo_dedo_segundo_dedo_tarde_no_corta_el_trazo() {
        val r = Recorder()
        val router = InputRouter(r).apply { fingerDraws = true }
        r.route(
            router,
            event(MotionEvent.ACTION_DOWN, 0, 1),
            event(MotionEvent.ACTION_POINTER_DOWN, 600, 2, actionIndex = 1),
            event(MotionEvent.ACTION_MOVE, 620, 2),
        )
        assertTrue("canceled" !in r.calls)
        assertTrue(r.calls.none { it.startsWith("finger") })
    }

    @Test
    fun el_lapiz_dibuja_en_los_dos_modos() {
        for (finger in listOf(false, true)) {
            val r = Recorder()
            val router = InputRouter(r).apply { fingerDraws = finger }
            r.route(router, event(MotionEvent.ACTION_DOWN, 0, 1, tool = MotionEvent.TOOL_TYPE_STYLUS))
            assertEquals(listOf("stylus:down"), r.calls)
        }
    }

    @Test
    fun la_palma_justo_despues_del_lapiz_no_navega() {
        val r = Recorder()
        val router = InputRouter(r)
        r.route(
            router,
            event(MotionEvent.ACTION_DOWN, 0, 1, tool = MotionEvent.TOOL_TYPE_STYLUS),
            event(MotionEvent.ACTION_UP, 100, 1, tool = MotionEvent.TOOL_TYPE_STYLUS),
            // La palma se apoya enseguida y se arrastra: no debe pasar de hoja.
            event(MotionEvent.ACTION_DOWN, 200, 1),
            event(MotionEvent.ACTION_MOVE, 216, 1),
            event(MotionEvent.ACTION_UP, 232, 1),
        )
        assertEquals(listOf("stylus:down", "stylus:up"), r.calls)
    }

    @Test
    fun el_dedo_navega_cuando_el_lapiz_ya_se_fue() {
        val r = Recorder()
        val router = InputRouter(r)
        r.route(
            router,
            event(MotionEvent.ACTION_DOWN, 0, 1, tool = MotionEvent.TOOL_TYPE_STYLUS),
            event(MotionEvent.ACTION_UP, 100, 1, tool = MotionEvent.TOOL_TYPE_STYLUS),
            event(MotionEvent.ACTION_DOWN, 100 + InputRouter.PALM_GUARD_MS + 1, 1),
        )
        assertEquals(listOf("stylus:down", "stylus:up", "finger:down"), r.calls)
    }

    private fun hover(action: Int, time: Long): MotionEvent {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = 300f; y = 300f })
        return MotionEvent.obtain(0L, time, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
    }

    @Test
    fun el_lapiz_cerca_bloquea_el_dedo() {
        val r = Recorder()
        val router = InputRouter(r)
        router.onHoverEvent(hover(MotionEvent.ACTION_HOVER_ENTER, 0))
        router.onHoverEvent(hover(MotionEvent.ACTION_HOVER_MOVE, 500))
        r.route(router, event(MotionEvent.ACTION_DOWN, 1_000, 1), event(MotionEvent.ACTION_UP, 1_016, 1))
        assertEquals(emptyList<String>(), r.calls)
    }

    @Test
    fun hover_sin_salida_no_bloquea_los_dedos_para_siempre() {
        // Arreglo: el sistema no mandó HOVER_EXIT (el lápiz se fue por encima de la barra).
        val r = Recorder()
        val router = InputRouter(r)
        router.onHoverEvent(hover(MotionEvent.ACTION_HOVER_ENTER, 0))
        router.onHoverEvent(hover(MotionEvent.ACTION_HOVER_MOVE, 100))
        val later = 100 + InputRouter.HOVER_STALE_MS + 1
        r.route(router, event(MotionEvent.ACTION_DOWN, later, 1), event(MotionEvent.ACTION_UP, later + 16, 1))
        assertEquals(listOf("finger:down", "finger:up"), r.calls)
    }
}
