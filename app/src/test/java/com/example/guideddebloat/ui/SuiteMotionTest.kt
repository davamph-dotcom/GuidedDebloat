package com.example.guideddebloat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test unitari logica pura SuiteMotion (porting AppStyler v1.0.2 /
 * CasaLibera v2.0.2): taratura preset, helper elastici, parsing
 * preferenza. Nessun Android richiesto.
 */
class SuiteMotionTest {

    @Test fun defaultIsFluido() {
        assertEquals(MotionStyle.FLUIDO, MotionStyle.DEFAULT)
        assertEquals(
            listOf(MotionStyle.MORBIDO, MotionStyle.FLUIDO, MotionStyle.VIVACE),
            MotionStyle.entries,
        )
    }

    @Test fun styleFromNameTolerant() {
        assertEquals(MotionStyle.MORBIDO, SuiteMotionPrefs.styleFromName("MORBIDO"))
        assertEquals(MotionStyle.FLUIDO, SuiteMotionPrefs.styleFromName("FLUIDO"))
        assertEquals(MotionStyle.VIVACE, SuiteMotionPrefs.styleFromName("VIVACE"))
        // Installazioni esistenti / valori ignoti: Fluido, mai crash.
        assertEquals(MotionStyle.FLUIDO, SuiteMotionPrefs.styleFromName(null))
        assertEquals(MotionStyle.FLUIDO, SuiteMotionPrefs.styleFromName(""))
        assertEquals(MotionStyle.FLUIDO, SuiteMotionPrefs.styleFromName("fluido"))
        assertEquals(MotionStyle.FLUIDO, SuiteMotionPrefs.styleFromName("IGNOTO"))
    }

    @Test fun prefsKeysStable() {
        // Stesse chiavi di CasaLibera, sullo stesso file "cfg" delle
        // altre preferenze Aspetto: nessuna migrazione.
        assertEquals("cfg", SuiteMotionPrefs.PREFS_NAME)
        assertEquals("motion_enabled", SuiteMotionPrefs.KEY_ENABLED)
        assertEquals("motion_style", SuiteMotionPrefs.KEY_STYLE)
    }

    @Test fun rubberBandProgressive() {
        // Entro il bordo: nessuna resistenza.
        assertEquals(0.30f, SuiteMotion.rubberBand(0.30f, 0.45f, 0.15f), 0.0001f)
        // Oltre: avanza sempre meno, senza superare bound+maxExtra.
        val a = SuiteMotion.rubberBand(0.60f, 0.45f, 0.15f)
        val b = SuiteMotion.rubberBand(0.90f, 0.45f, 0.15f)
        val c = SuiteMotion.rubberBand(3.00f, 0.45f, 0.15f)
        assertTrue(a > 0.45f && b > a && c > b && c <= 0.60f)
        assertEquals(-a, SuiteMotion.rubberBand(-0.60f, 0.45f, 0.15f), 0.0001f)
    }

    @Test fun indicatorStretchCapped() {
        assertEquals(1f, SuiteMotion.indicatorStretch(0f, 0.34f), 0.0001f)
        assertTrue(SuiteMotion.indicatorStretch(0.5f, 0.34f) > 1f)
        assertEquals(1.34f, SuiteMotion.indicatorStretch(5f, 0.34f), 0.0001f)
        // Simmetrico: conta la distanza, non la direzione.
        assertEquals(
            SuiteMotion.indicatorStretch(0.5f, 0.34f),
            SuiteMotion.indicatorStretch(-0.5f, 0.34f),
            0.0001f,
        )
    }

    @Test fun presetOrdering() {
        val morbido = SuiteMotion.tokens(MotionStyle.MORBIDO)
        val fluido = SuiteMotion.tokens(MotionStyle.FLUIDO)
        val vivace = SuiteMotion.tokens(MotionStyle.VIVACE)
        // Pressione sempre più profonda (scala minore = più vivace).
        assertTrue(morbido.pressScale > fluido.pressScale)
        assertTrue(fluido.pressScale > vivace.pressScale)
        assertTrue(morbido.pressScaleSmall > fluido.pressScaleSmall)
        assertTrue(fluido.pressScaleSmall > vivace.pressScaleSmall)
        // Elementi piccoli sempre più marcati dei grandi.
        listOf(morbido, fluido, vivace).forEach {
            assertTrue(it.pressScaleSmall < it.pressScale)
            assertTrue(it.pressScale < 1f)
        }
        // Stretch indicatore, rimbalzo icona e gomma sempre più marcati.
        assertTrue(morbido.indicatorStretch < fluido.indicatorStretch)
        assertTrue(fluido.indicatorStretch < vivace.indicatorStretch)
        assertTrue(morbido.tabIconScale < fluido.tabIconScale)
        assertTrue(fluido.tabIconScale < vivace.tabIconScale)
        assertTrue(morbido.rubberMaxExtra < fluido.rubberMaxExtra)
        assertTrue(fluido.rubberMaxExtra < vivace.rubberMaxExtra)
        // Ingresso schermata sempre più evidente (scala iniziale minore,
        // slide più ampia = denominatore minore).
        assertTrue(morbido.enterScale > fluido.enterScale)
        assertTrue(fluido.enterScale > vivace.enterScale)
        assertTrue(morbido.slideFraction > fluido.slideFraction)
        assertTrue(fluido.slideFraction > vivace.slideFraction)
        // Rilascio sempre più elastico: damping minore = più overshoot.
        assertTrue(
            morbido.releaseSpring.dampingRatio > fluido.releaseSpring.dampingRatio
        )
        assertTrue(
            fluido.releaseSpring.dampingRatio > vivace.releaseSpring.dampingRatio
        )
        // Pressione Fluido/Vivace molto più reattiva di Morbido.
        assertTrue(fluido.pressInSpring.stiffness > morbido.pressInSpring.stiffness)
        assertTrue(vivace.pressInSpring.stiffness > fluido.pressInSpring.stiffness)
    }

    @Test fun fluidoCalibrationMatchesApproved() {
        // Valori approvati sul vivo (AppStyler v1.0.2 / CasaLibera
        // v2.0.2): se cambiano, è una ritaratura da riapprovare.
        val fluido = SuiteMotion.tokens(MotionStyle.FLUIDO)
        assertEquals(0.94f, fluido.pressScale, 0.0001f)
        assertEquals(0.90f, fluido.pressScaleSmall, 0.0001f)
        assertEquals(1.10f, fluido.tabIconScale, 0.0001f)
        assertEquals(0.34f, fluido.indicatorStretch, 0.0001f)
        assertEquals(0.88f, fluido.pressInSpring.dampingRatio, 0.0001f)
        assertEquals(2600f, fluido.pressInSpring.stiffness, 0.0001f)
        assertEquals(0.44f, fluido.releaseSpring.dampingRatio, 0.0001f)
        assertEquals(620f, fluido.releaseSpring.stiffness, 0.0001f)
    }

    @Test fun initialScreenProgressSettled() {
        // Prima schermata assestata: nessuna traslazione/taglio.
        assertEquals(0f, SuiteMotion.INITIAL_SCREEN_PROGRESS, 0.0001f)
    }

    @Test fun tokensCachedAndWarmUpIdempotent() {
        SuiteMotion.warmUp()
        SuiteMotion.warmUp()
        MotionStyle.entries.forEach { style ->
            assertSame(SuiteMotion.tokens(style), SuiteMotion.tokens(style))
        }
    }
}
