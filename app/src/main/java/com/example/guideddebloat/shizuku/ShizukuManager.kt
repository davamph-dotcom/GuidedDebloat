package com.example.guideddebloat.shizuku

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.lang.reflect.InvocationTargetException

data class ExecResult(val code: Int, val out: String, val err: String) {
    val text: String get() = err.ifBlank { out }.trim()
}

object ShizukuManager {
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQ_CODE = 4242

    enum class State { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

    private val _state = MutableStateFlow(State.NOT_RUNNING)
    val state: StateFlow<State> = _state.asStateFlow()

    private var appCtx: Context? = null
    private var inited = false

    private val onBinder = Shizuku.OnBinderReceivedListener { refresh() }
    private val onDead = Shizuku.OnBinderDeadListener { refresh() }
    private val onPerm = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (!inited) {
            inited = true
            Shizuku.addBinderReceivedListenerSticky(onBinder)
            Shizuku.addBinderDeadListener(onDead)
            Shizuku.addRequestPermissionResultListener(onPerm)
        }
        refresh()
    }

    fun release() {
        if (inited) {
            inited = false
            Shizuku.removeBinderReceivedListener(onBinder)
            Shizuku.removeBinderDeadListener(onDead)
            Shizuku.removeRequestPermissionResultListener(onPerm)
        }
    }

    private fun shizukuInstalled(): Boolean = try {
        appCtx?.packageManager?.getPackageInfo(SHIZUKU_PKG, 0) != null
    } catch (e: Exception) { false }

    /** Verifica lo stato in tempo reale. Non lancia mai eccezioni. */
    fun refresh(): State {
        val s = try {
            if (!Shizuku.pingBinder()) {
                if (shizukuInstalled()) State.NOT_RUNNING else State.NOT_INSTALLED
            } else if (Shizuku.isPreV11()) State.NOT_RUNNING
            else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) State.READY
            else State.NO_PERMISSION
        } catch (t: Throwable) { State.NOT_RUNNING }
        _state.value = s
        return s
    }

    /** Richiede il permesso runtime Shizuku. Risultato → listener → refresh(). */
    fun requestPermission(): Boolean = try {
        if (Shizuku.shouldShowRequestPermissionRationale()) false // negato "per sempre": riattivarlo dall'app Shizuku
        else { Shizuku.requestPermission(REQ_CODE); true }
    } catch (t: Throwable) { false }

    /**
     * Esegue un comando shell con privilegi shell (uid 2000) tramite Shizuku.
     * Shizuku.newProcess è privato dalla 13.x: usiamo reflection.
     * Ogni errore (SecurityException incluse) diventa un ExecResult, mai un crash.
     */
    suspend fun exec(cmd: String): ExecResult = withContext(Dispatchers.IO) {
        if (_state.value != State.READY) return@withContext ExecResult(-1, "", "Shizuku non pronto")
        try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            ).apply { isAccessible = true }
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null)
            // Shizuku 13.x returns a RemoteProcess, not java.lang.Process: use its
            // public stream/waitFor API reflectively and drain both streams in parallel.
            val cls = p.javaClass
            fun stream(name: String) = cls.getMethod(name).invoke(p) as java.io.InputStream
            var out = ""; var err = ""
            val tOut = Thread { out = stream("getInputStream").bufferedReader().readText() }
            val tErr = Thread { err = stream("getErrorStream").bufferedReader().readText() }
            tOut.start(); tErr.start()
            val code = cls.getMethod("waitFor").invoke(p) as Int
            tOut.join(); tErr.join()
            ExecResult(code, out, err)
        } catch (e: InvocationTargetException) {
            val c = e.cause
            if (c is SecurityException) refresh()
            ExecResult(-2, "", "${c?.javaClass?.simpleName}: ${c?.message}")
        } catch (e: SecurityException) {
            refresh(); ExecResult(-2, "", "SecurityException: ${e.message}")
        } catch (t: Throwable) {
            ExecResult(-3, "", "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /** Come exec(), ma invia il contenuto di un file sullo stdin del processo:
     *  serve per `pm install -S <dimensione>`, così l'APK non deve stare in una
     *  cartella leggibile dalla shell. */
    suspend fun execWithInput(cmd: String, input: java.io.File): ExecResult = withContext(Dispatchers.IO) {
        if (_state.value != State.READY) return@withContext ExecResult(-1, "", "Shizuku non pronto")
        try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            ).apply { isAccessible = true }
            val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null)
            val cls = p.javaClass
            fun stream(name: String) = cls.getMethod(name).invoke(p) as java.io.InputStream
            var out = ""; var err = ""
            val tOut = Thread { out = stream("getInputStream").bufferedReader().readText() }
            val tErr = Thread { err = stream("getErrorStream").bufferedReader().readText() }
            val tIn = Thread {
                runCatching {
                    val stdin = cls.getMethod("getOutputStream").invoke(p) as java.io.OutputStream
                    input.inputStream().use { it.copyTo(stdin) }
                    stdin.flush(); stdin.close()
                }
            }
            tOut.start(); tErr.start(); tIn.start()
            val code = cls.getMethod("waitFor").invoke(p) as Int
            tIn.join(); tOut.join(); tErr.join()
            ExecResult(code, out, err)
        } catch (e: InvocationTargetException) {
            val c = e.cause
            if (c is SecurityException) refresh()
            ExecResult(-2, "", "${c?.javaClass?.simpleName}: ${c?.message}")
        } catch (e: SecurityException) {
            refresh(); ExecResult(-2, "", "SecurityException: ${e.message}")
        } catch (t: Throwable) {
            ExecResult(-3, "", "${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
