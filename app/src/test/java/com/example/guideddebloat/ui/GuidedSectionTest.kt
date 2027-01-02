package com.example.guideddebloat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test logica pura sezioni v7.9.0 (piano UI suite): ordine ed
 * etichette del menu "Cosa vuoi fare?", sezione principale e riga
 * di stato in testa. Nessun Android richiesto.
 */
class GuidedSectionTest {

    @Test fun sectionOrderAndLabels() {
        assertEquals(
            listOf("App", "Pubblicità / Adware", "Utility", "Trasferisci"),
            GuidedSection.entries.map { it.label },
        )
    }

    @Test fun primaryIsApp() {
        // Prima schermata = azione principale (debloat), non impostazioni.
        assertEquals(GuidedSection.APP, guidedPrimarySection())
    }

    @Test fun hintsCoverEverySection() {
        GuidedSection.entries.forEach { section ->
            val hint = guidedSectionHint(section)
            assertTrue(hint.startsWith(section.label))
            assertTrue(hint.length > section.label.length + 10)
        }
    }

    @Test fun activityLabelPriority() {
        // Debloat e scansione vincono su trasferimento e AdBlock:
        // la testa dichiara sempre il lavoro critico in corso.
        assertEquals(
            "● Debloat in corso",
            guidedActivityLabel("collegato", scanning = true, scanPercent = 40,
                running = true, transferRunning = true, adBlockRunning = true),
        )
        assertEquals(
            "Scansione app in corso… 40%",
            guidedActivityLabel("collegato", scanning = true, scanPercent = 40,
                running = false, transferRunning = true, adBlockRunning = true),
        )
        assertEquals(
            "● Trasferimento in corso",
            guidedActivityLabel("collegato", scanning = false, scanPercent = 0,
                running = false, transferRunning = true, adBlockRunning = true),
        )
        assertEquals(
            "Shizuku: collegato · AdBlock attivo",
            guidedActivityLabel("collegato", scanning = false, scanPercent = 0,
                running = false, transferRunning = false, adBlockRunning = true),
        )
        assertEquals(
            "Shizuku: non installato",
            guidedActivityLabel("non installato", scanning = false, scanPercent = 0,
                running = false, transferRunning = false, adBlockRunning = false),
        )
    }
}
