package com.example.guideddebloat

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.DateFormat
import java.util.Date

/** Registra gli arresti anomali e li segnala alla riapertura successiva. */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.log")

    fun install(ctx: Context) {
        val appCtx = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter(); throwable.printStackTrace(PrintWriter(sw))
                file(appCtx).writeText(
                    "Data: ${DateFormat.getDateTimeInstance().format(Date())}\n" +
                    "Thread: ${thread.name}\n" +
                    "Versione app: ${versionLabel(appCtx)}\n" +
                    "Dispositivo: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n\n" +
                    sw.toString()
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun versionLabel(ctx: Context): String = runCatching {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        "${info.versionName} ($code)"
    }.getOrDefault("sconosciuta")

    fun pending(ctx: Context): String? = runCatching {
        file(ctx).takeIf { it.exists() && it.length() > 0 }?.readText()
    }.getOrNull()

    fun clear(ctx: Context) { runCatching { file(ctx).delete() } }
}
