package com.example.guideddebloat.data

import android.content.Context
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Traduttore interno EN -> IT basato su ML Kit.
 * Il modello linguistico viene scaricato una sola volta; dopo il download
 * le traduzioni avvengono sul dispositivo e vengono salvate in cache locale.
 */
class DescriptionTranslator(ctx: Context) {
    private val cacheFile = File(ctx.filesDir, "description_translations_it.json")
    private val cache: MutableMap<String, String> = runCatching {
        val json = JSONObject(if (cacheFile.exists()) cacheFile.readText() else "{}")
        json.keys().asSequence().associateWith { json.optString(it) }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private val translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ITALIAN)
            .build()
    )
    private var modelReady = false

    fun cached(text: String): String? = cache[text]

    suspend fun translate(text: String): String {
        val clean = text.trim()
        if (clean.isBlank() || looksItalian(clean)) return text
        cache[clean]?.let { return it }
        ensureModel()
        val translated = suspendCancellableCoroutine<String> { cont ->
            translator.translate(clean)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        cache[clean] = translated
        saveCache()
        return translated
    }

    private suspend fun ensureModel() {
        if (modelReady) return
        suspendCancellableCoroutine<Unit> { cont ->
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener { cont.resume(Unit) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        modelReady = true
    }

    private fun saveCache() {
        runCatching { cacheFile.writeText(JSONObject(cache as Map<*, *>).toString()) }
    }

    private fun looksItalian(text: String): Boolean {
        val t = " ${text.lowercase()} "
        val markers = listOf(" il ", " lo ", " la ", " di ", " che ", " per ", " con ", " delle ", " degli ", " viene ", " permette ")
        return markers.count { it in t } >= 2
    }
}
