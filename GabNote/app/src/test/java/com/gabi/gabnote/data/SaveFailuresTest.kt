package com.gabi.gabnote.data

import com.gabi.gabnote.data.repository.SaveFailures
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Etapa 41: el aviso de "no se pudo guardar" y cada cuánto sale. */
class SaveFailuresTest {

    @Test
    fun diskFullIsDetectedInTheCauseChain() {
        val e = RuntimeException("Error al guardar", IOException("write failed: ENOSPC (No space left on device)"))
        assertTrue(SaveFailures.isDiskFull(e))
        assertTrue("espacio" in SaveFailures.messageFor(e))
    }

    @Test
    fun otherErrorsGetTheGeneralMessage() {
        val e = IllegalStateException("constraint failed")
        assertFalse(SaveFailures.isDiskFull(e))
        assertTrue("último cambio" in SaveFailures.messageFor(e))
    }

    @Test
    fun throttleShowsAtMostOneNoticePerInterval() {
        val t = SaveFailures.Throttle(intervalMs = 30_000)
        assertTrue(t.shouldShow(1_000))
        assertFalse(t.shouldShow(5_000))
        assertFalse(t.shouldShow(30_999))
        assertTrue(t.shouldShow(31_000))
    }
}
