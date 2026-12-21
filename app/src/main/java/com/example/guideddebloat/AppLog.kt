package com.example.guideddebloat

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Registro errori non fatali, consultabile e copiabile dall'app. */
object AppLog {
    val entries = MutableStateFlow<List<String>>(emptyList())
    private var appCtx: Context? = null
    private fun file() = appCtx?.let { File(it.filesDir, "app_errors.log") }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        entries.value = runCatching { file()?.readLines().orEmpty() }.getOrDefault(emptyList()).takeLast(100)
    }
    fun error(area: String, message: String) = append(area, message)
    fun info(area: String, message: String) = append(area, message)
    private fun append(area: String, message: String) {
        val line = "${DateFormat.getDateTimeInstance().format(Date())} · [$area] $message"
        entries.value = (entries.value + line).takeLast(100)
        runCatching { file()?.appendText(line + "\n") }
    }
    fun clear() { entries.value = emptyList(); runCatching { file()?.delete() } }
    fun text() = entries.value.joinToString("\n")
}
