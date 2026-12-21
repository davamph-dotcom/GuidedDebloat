package com.example.guideddebloat.transfer

import android.content.Context
import com.example.guideddebloat.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/**
 * Invio a TV Box / altro dispositivo SENZA l'app installata.
 *
 * Il telefono fa da server HTTP locale temporaneo: sul TV Box basta aprire
 * l'indirizzo breve nel browser (o inquadrare il QR se ha una fotocamera) e
 * toccare il grande pulsante di download. Funziona sulla stessa Wi-Fi e,
 * collegando il TV Box all'hotspot temporaneo o al gruppo Wi-Fi Direct del
 * telefono, anche senza modem: in quel caso l'indirizzo è quello gateway
 * dell'interfaccia hotspot/p2p, ricalcolato da [refreshUrl].
 *
 * Sicurezza: codice casuale nell'indirizzo, scadenza 30 minuti, stop manuale.
 * Download singoli e ZIP completo con Range (ripresa). Se il TV Box non ha
 * un browser serve un file manager che apra indirizzi HTTP/rete locale, o
 * installare prima browser/file manager da store o chiavetta USB: senza
 * nessuno strumento che parli HTTP non c'è modo di ricevere il file.
 */
object TvBoxServer {
    val active = MutableStateFlow(false)
    val url = MutableStateFlow<String?>(null)
    val status = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow(0f)
    val progressLabel = MutableStateFlow<String?>(null)

    private const val EXPIRY_MS = 30 * 60 * 1000L
    @Volatile private var server: ServerSocket? = null
    @Volatile private var generation = 0
    @Volatile private var token = ""
    @Volatile private var port = 0
    @Volatile private var expiresAt = 0L
    @Volatile private var files: List<SharedFile> = emptyList()
    @Volatile private var appName = "GuidedDebloat"
    @Volatile private var totalBytes = 0L
    @Volatile private var servedBytes = 0L
    @Volatile private var downloadsDone = 0
    @Volatile private var zipFile: File? = null
    private val zipLock = Any()
    private lateinit var appCtx: Context

    /** Avvia il server sulla selezione. Ritorna l'indirizzo breve o null. */
    @Synchronized
    fun start(ctx: Context, selected: List<SharedFile>, appLabel: String): String? {
        if (selected.isEmpty()) {
            status.value = "Scegli almeno un file da inviare al TV Box"
            return null
        }
        stopInternal("nuovo avvio TV Box")
        appCtx = ctx.applicationContext
        appName = appLabel
        files = selected
        totalBytes = selected.sumOf { it.size.coerceAtLeast(0) }
        servedBytes = 0; downloadsDone = 0; zipFile = null
        progress.value = 0f
        progressLabel.value = "In attesa che il TV Box apra la pagina…"
        token = (100000 + SecureRandom().nextInt(900000)).toString()
        val socket = listOf(8080, 8081, 8888, 0).firstNotNullOfOrNull { candidate ->
            runCatching { ServerSocket(candidate) }.getOrNull()
        } ?: run {
            status.value = "Impossibile aprire il server locale per il TV Box"
            return null
        }
        server = socket
        port = socket.localPort
        expiresAt = System.currentTimeMillis() + EXPIRY_MS
        val gen = ++generation
        active.value = true
        refreshUrl()
        status.value = "Pagina TV Box attiva per 30 minuti: apri l'indirizzo nel browser del TV Box"
        AppLog.info("TV Box senza app",
            "Server avviato · ${selected.size} file · ${LocalTransfer.formatSize(totalBytes)} · porta $port")
        thread(isDaemon = true, name = "tvbox-server") {
            socket.soTimeout = 1000
            while (gen == generation && active.value) {
                if (System.currentTimeMillis() > expiresAt) {
                    stopInternal("scadenza 30 minuti")
                    status.value = "Pagina TV Box scaduta dopo 30 minuti: riavviala per un nuovo codice"
                    break
                }
                val client = try { socket.accept() } catch (_: SocketTimeoutException) { continue }
                    catch (_: Exception) { break }
                thread(isDaemon = true, name = "tvbox-client") { handle(client, gen) }
            }
        }
        return url.value
    }

    /** Ricalcola l'indirizzo con l'IP giusto: stessa Wi-Fi, hotspot o p2p. */
    fun refreshUrl() {
        if (!active.value || port == 0) return
        val ip = LocalTransfer.localIp() ?: return
        val address = "http://$ip:$port/$token"
        if (address != url.value) {
            url.value = address
            AppLog.info("TV Box senza app", "Indirizzo TV Box aggiornato: $ip:$port (codice nascosto nel log)")
        }
    }

    fun stop() {
        stopInternal("stop manuale")
        status.value = "Pagina TV Box fermata"
    }

    @Synchronized
    private fun stopInternal(reason: String) {
        if (server == null && !active.value) return
        generation++
        active.value = false
        url.value = null
        runCatching { server?.close() }
        server = null
        synchronized(zipLock) {
            runCatching { zipFile?.delete() }
            zipFile = null
        }
        AppLog.info("TV Box senza app", "Server fermato: $reason · download completati $downloadsDone")
    }

    private fun handle(client: Socket, gen: Int) {
        runCatching {
            client.use { socket ->
                socket.soTimeout = 120_000
                runCatching { socket.tcpNoDelay = true; socket.sendBufferSize = 1024 * 1024 }
                val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
                val output = java.io.BufferedOutputStream(socket.getOutputStream(), 1024 * 1024)
                val header = readHeader(input) ?: return
                val lines = header.split("\r\n")
                val request = lines.firstOrNull().orEmpty().split(" ")
                val method = request.getOrNull(0).orEmpty()
                val rawPath = request.getOrNull(1).orEmpty().substringBefore('?')
                if (gen != generation || System.currentTimeMillis() > expiresAt) {
                    respondText(output, 410, "Pagina scaduta: riavvia l'invio dal telefono.")
                    return
                }
                val range = lines.firstOrNull { it.startsWith("Range:", true) }
                    ?.substringAfter(':')?.trim()
                when {
                    method != "GET" && method != "HEAD" ->
                        respondText(output, 405, "Metodo non supportato")
                    rawPath == "/$token" || rawPath == "/$token/" ->
                        respondBytes(output, 200, "text/html; charset=utf-8",
                            page().toByteArray(), headOnly = method == "HEAD")
                    rawPath == "/$token/all.zip" -> serveZip(output, range, method == "HEAD")
                    rawPath.startsWith("/$token/file/") -> {
                        val index = rawPath.removePrefix("/$token/file/").toIntOrNull()
                        val file = index?.let { files.getOrNull(it) }
                        if (file == null) respondText(output, 404, "File non trovato")
                        else serveStream(output, file.name.substringAfterLast('/'), file.size,
                            range, method == "HEAD") {
                            appCtx.contentResolver.openInputStream(file.uri)
                        }
                    }
                    else -> respondText(output, 403,
                        "Codice non valido o scaduto: controlla l'indirizzo mostrato sul telefono.")
                }
                runCatching { output.flush() }
            }
        }.onFailure {
            AppLog.error("TV Box senza app", "Connessione interrotta: ${it.message}")
            status.value = "Download TV Box interrotto (${it.message}): la pagina resta attiva, riprova dal TV Box"
        }
    }

    private fun page(): String {
        val total = LocalTransfer.formatSize(totalBytes)
        val zipButton = if (files.size > 1) """
            <p><a class="big zip" href="/$token/all.zip" download>⬇ SCARICA TUTTO IN UN UNICO ZIP<br>
            <span>${files.size} file · $total</span></a></p>""" else ""
        val buttons = files.mapIndexed { i, f ->
            val label = escape(f.name.substringAfterLast('/'))
            val folder = f.name.substringBeforeLast('/', "")
            val where = if (folder.isBlank()) "" else "<span>${escape(folder)}</span><br>"
            """<p><a class="big" href="/$token/file/$i" download>⬇ $label<br>
            $where<span>${LocalTransfer.formatSize(f.size)}</span></a></p>"""
        }.joinToString("\n")
        return """<!doctype html><html lang="it"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>$appName · File per il TV Box</title>
<style>
body{font-family:sans-serif;background:#101418;color:#f2f5f8;margin:0;padding:4vh 5vw}
h1{font-size:42px;margin:0 0 8px} p.sub{font-size:22px;color:#c7d0d8}
a.big{display:block;padding:28px 24px;margin:18px 0;background:#1d6fe0;color:#fff;
text-decoration:none;border-radius:18px;font-size:30px;font-weight:700;line-height:1.35;
border:4px solid transparent}
a.big span{font-size:21px;font-weight:400;color:#dceaff}
a.big:focus,a.big:hover{border-color:#ffd54d;background:#155bb8;outline:none}
a.zip{background:#0e8a4d} a.zip:focus,a.zip:hover{background:#0a6e3e}
.note{font-size:20px;color:#c7d0d8;line-height:1.5;margin-top:28px}
</style></head><body>
<h1>📺 File dal telefono</h1>
<p class="sub">Usa il telecomando per scegliere un pulsante e premi OK per scaricare.
I file arrivano nella cartella Download del TV Box.</p>
$zipButton
$buttons
<p class="note">Se scarichi un APK e il TV Box chiede il permesso, consenti
l'installazione da questa app/browser, poi apri il file scaricato.
La pagina scade dopo 30 minuti o quando viene fermata dal telefono.</p>
<script>var first=document.querySelector('a.big');if(first)first.focus();</script>
</body></html>"""
    }

    private fun serveZip(output: OutputStream, range: String?, headOnly: Boolean) {
        val zip = synchronized(zipLock) {
            zipFile?.takeIf { it.exists() && it.length() > 0 } ?: run {
                status.value = "Preparo lo ZIP con tutti i file…"
                val dir = File(appCtx.cacheDir, "tvbox").apply { mkdirs() }
                val target = File(dir, "tutti-i-file.zip")
                val tmp = File(dir, "tutti-i-file.zip.part")
                val used = mutableSetOf<String>()
                ZipOutputStream(tmp.outputStream().buffered(1024 * 1024)).use { out ->
                    files.forEach { file ->
                        var name = file.name
                        var n = 1
                        while (!used.add(name)) {
                            val base = file.name.substringBeforeLast('.', file.name)
                            val ext = file.name.substringAfterLast('.', "")
                            name = if (ext.isBlank()) "$base-$n" else "$base-$n.$ext"; n++
                        }
                        out.putNextEntry(ZipEntry(name))
                        appCtx.contentResolver.openInputStream(file.uri)?.use { input ->
                            copyCounting(input, out, Long.MAX_VALUE, "ZIP · ${file.name.substringAfterLast('/')}")
                        }
                        out.closeEntry()
                    }
                }
                tmp.renameTo(target)
                zipFile = target
                status.value = "ZIP pronto: download in corso dal TV Box"
                target
            }
        }
        serveStream(output, "tutti-i-file.zip", zip.length(), range, headOnly) { zip.inputStream() }
    }

    private fun serveStream(
        output: OutputStream, downloadName: String, size: Long,
        rangeHeader: String?, headOnly: Boolean, open: () -> InputStream?,
    ) {
        var start = 0L
        var end = size - 1
        var partial = false
        if (rangeHeader != null && rangeHeader.startsWith("bytes=") && size > 0) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val parts = spec.split("-", limit = 2)
            val from = parts.getOrNull(0)?.toLongOrNull()
            val to = parts.getOrNull(1)?.toLongOrNull()
            when {
                from != null -> { start = from; end = minOf(to ?: end, end) }
                to != null && to > 0 -> { start = maxOf(0, size - to); end = size - 1 }
                else -> { respondText(output, 416, "Range non valido"); return }
            }
            if (start > end || start >= size) {
                output.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                return
            }
            partial = true
        }
        val length = if (size == 0L) 0 else end - start + 1
        val safeName = downloadName.replace("\"", "").replace("\r", "").replace("\n", "")
        val encoded = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
        val mime = when (safeName.substringAfterLast('.', "").lowercase()) {
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
        val header = buildString {
            append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mime\r\nAccept-Ranges: bytes\r\n")
            if (partial) append("Content-Range: bytes $start-$end/$size\r\n")
            append("Content-Disposition: attachment; filename=\"$safeName\"; filename*=UTF-8''$encoded\r\n")
            append("Content-Length: $length\r\nConnection: close\r\n\r\n")
        }
        output.write(header.toByteArray())
        if (headOnly || length == 0L) return
        status.value = "Download TV Box in corso: $safeName"
        val input = open() ?: run {
            AppLog.error("TV Box senza app", "File non leggibile: $safeName")
            return
        }
        input.use { stream ->
            var skipped = 0L
            while (skipped < start) {
                val n = stream.skip(start - skipped)
                if (n <= 0) {
                    if (stream.read() < 0) break
                    skipped++
                } else skipped += n
            }
            val sent = copyCounting(stream, output, length, safeName)
            if (start + sent >= size && size > 0) {
                downloadsDone++
                status.value = "✔ Scaricato sul TV Box: $safeName · download completati $downloadsDone"
                AppLog.info("TV Box senza app", "Download completato: $safeName (${LocalTransfer.formatSize(size)})")
            }
        }
    }

    private fun copyCounting(input: InputStream, output: OutputStream, limit: Long, label: String): Long {
        val buffer = ByteArray(1024 * 1024)
        var remaining = limit
        var sent = 0L
        var lastUi = 0L
        val started = System.currentTimeMillis()
        val servedAtStart = servedBytes
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
            sent += read
            servedBytes += read
            val now = System.currentTimeMillis()
            if (now - lastUi > 250) {
                lastUi = now
                if (totalBytes > 0) {
                    progress.value = (servedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                }
                val elapsed = (now - started).coerceAtLeast(1)
                val speed = (servedBytes - servedAtStart) * 1000 / elapsed
                progressLabel.value = "$label · ${LocalTransfer.formatSize(sent)}" +
                    if (speed > 0) " · ${LocalTransfer.formatSize(speed)}/s" else ""
            }
        }
        output.flush()
        if (totalBytes > 0) progress.value = (servedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
        progressLabel.value = "$label · ${LocalTransfer.formatSize(sent)} inviati"
        return sent
    }

    private fun readHeader(input: InputStream): String? {
        val bytes = mutableListOf<Byte>()
        var matched = 0
        val end = byteArrayOf(13, 10, 13, 10)
        while (bytes.size < 65536) {
            val b = input.read()
            if (b < 0) return null
            bytes.add(b.toByte())
            matched = if (b.toByte() == end[matched]) matched + 1
                else if (b.toByte() == end[0]) 1 else 0
            if (matched == 4) return String(bytes.toByteArray(), Charsets.UTF_8)
        }
        return null
    }

    private fun respondText(output: OutputStream, code: Int, text: String) =
        respondBytes(output, code, "text/plain; charset=utf-8", text.toByteArray())

    private fun respondBytes(
        output: OutputStream, code: Int, mime: String, body: ByteArray, headOnly: Boolean = false,
    ) {
        output.write(("HTTP/1.1 $code OK\r\nContent-Type: $mime\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
        if (!headOnly) output.write(body)
        output.flush()
    }

    private fun escape(value: String) = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")
}
