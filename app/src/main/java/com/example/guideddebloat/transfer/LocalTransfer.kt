package com.example.guideddebloat.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import com.example.guideddebloat.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import kotlin.concurrent.thread

data class SharedFile(val uri: Uri, val name: String, val size: Long)

/**
 * Trasferimento locale telefono-telefono sulla stessa rete Wi-Fi (casa/negozio/hotspot).
 * Il ricevente avvia un piccolo server HTTP con token; l'altro telefono inquadra il QR
 * e carica/scarica dal browser, senza app aggiuntive e senza pubblicità.
 */
object LocalTransfer {
    val running = MutableStateFlow(false)
    val url = MutableStateFlow<String?>(null)
    val log = MutableStateFlow<List<String>>(emptyList())
    val progress = MutableStateFlow(0f)
    val progressLabel = MutableStateFlow<String?>(null)

    /** Modalità di collegamento corrente, mostrata in modo ordinato in un unico stato. */
    enum class LinkMode(val label: String) {
        NONE("Nessun collegamento"),
        SAME_WIFI("Stessa rete Wi-Fi locale"),
        DIRECT("Collegamento diretto Wi-Fi Direct"),
        HOTSPOT("Hotspot temporaneo"),
    }
    val linkStatus = MutableStateFlow<String?>(null)
    @Volatile private var currentLinkMode: LinkMode = LinkMode.NONE

    /** Aggiorna lo stato del collegamento; registra nel log solo i cambi di modalità,
     *  così i messaggi restano in ordine senza ripetizioni. */
    @Synchronized
    fun updateLinkMode(mode: LinkMode, detail: String = "") {
        val previous = currentLinkMode
        currentLinkMode = mode
        linkStatus.value = "Modalità collegamento: ${mode.label}" +
            if (detail.isBlank()) "" else " · $detail"
        if (mode != previous) {
            addLog(if (previous == LinkMode.NONE) "Modalità collegamento: ${mode.label}"
                else "Passaggio modalità: ${previous.label} → ${mode.label}")
            com.example.guideddebloat.AppLog.info("Trasferimento", linkStatus.value.orEmpty())
        }
    }
    private var totalBytes = 0L
    private var sentBytes = 0L
    private var transferStart = 0L
    private var server: ServerSocket? = null
    private var fastServer: ServerSocket? = null
    private var downloadJob: kotlinx.coroutines.Job? = null
    @Volatile private var lastSenderUrl: String? = null
    @Volatile private var lastUseWifiDirect: Boolean = true
    /** Generazione della sessione corrente: TransferService la usa in onDestroy per
     *  chiudere gruppo/hotspot solo se nel frattempo non è partita una nuova sessione. */
    @Volatile var sessionGeneration: Int = 0
        private set
    /** True finché una sessione è aperta, anche in attesa (es. collegato all'hotspot
     *  in attesa del QR 2). Cambiare schermata interna non la chiude. */
    @Volatile var sessionOpen: Boolean = false
        private set
    private val fastQueue = java.util.concurrent.ConcurrentLinkedQueue<SharedFile>()
    @Volatile private var fastTotalFiles = 0
    /** File già ricevuti e verificati sul canale veloce ("nome|dimensione"): la ripresa
     *  sul canale compatibile li salta e ripete solo quelli mancanti o interrotti. */
    @Volatile private var fastCompleted: Set<String> = emptySet()
    @Volatile private var fastStreamFailures = 0
    private const val MAX_FILE_ATTEMPTS = 6
    @Volatile private var active = false
    private var token = ""
    @Volatile private var httpPort = 0
    @Volatile private var tcpPort = 0
    private var shared: List<SharedFile> = emptyList()
    private lateinit var appCtx: Context

    fun autoInstallEnabled(ctx: Context) =
        ctx.getSharedPreferences("transfer", Context.MODE_PRIVATE).getBoolean("auto_install_apk", true)
    fun setAutoInstallEnabled(ctx: Context, enabled: Boolean) =
        ctx.getSharedPreferences("transfer", Context.MODE_PRIVATE).edit().putBoolean("auto_install_apk", enabled).apply()

    /** Checklist installazioni automatiche: una riga per APK ricevuto, con esito. */
    enum class InstallStatus { WAITING, INSTALLING, DONE, FAILED, SKIPPED }
    data class InstallCheck(val name: String, val status: InstallStatus, val detail: String)
    val installChecks = MutableStateFlow<List<InstallCheck>>(emptyList())
    val installDialogVisible = MutableStateFlow(false)
    private val installMutex = kotlinx.coroutines.sync.Mutex()

    fun showInstallDialog() { if (installChecks.value.isNotEmpty()) installDialogVisible.value = true }
    fun dismissInstallDialog() { installDialogVisible.value = false }
    fun clearInstallChecks() { installChecks.value = emptyList(); installDialogVisible.value = false }

    @Synchronized
    private fun updateInstallCheck(name: String, status: InstallStatus, detail: String) {
        val current = installChecks.value
        installChecks.value = if (current.any { it.name == name })
            current.map { if (it.name == name) InstallCheck(name, status, detail) else it }
        else current + InstallCheck(name, status, detail)
        installDialogVisible.value = true
    }

    /** Mette in coda l'installazione automatica di un APK (o degli APK in uno ZIP)
     *  appena ricevuto e verificato. Le installazioni sono sequenziali. */
    private fun queueAutoInstall(name: String, source: File) {
        val lower = name.lowercase()
        if (!lower.endsWith(".apk") && !lower.endsWith(".zip")) return
        if (!autoInstallEnabled(appCtx)) {
            updateInstallCheck(name, InstallStatus.SKIPPED,
                "Non installata: installazione automatica disattivata nelle impostazioni")
            return
        }
        updateInstallCheck(name, InstallStatus.WAITING, "Ricevuta · in attesa di installazione")
        CoroutineScope(Dispatchers.IO).launch {
            installMutex.withLock {
                runCatching {
                    if (lower.endsWith(".zip")) {
                        var found = 0
                        java.util.zip.ZipInputStream(source.inputStream()).use { zip ->
                            var entry = zip.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory && entry.name.lowercase().endsWith(".apk")) {
                                    found++
                                    val apkName = File(entry.name).name
                                    val apkFile = File(appCtx.cacheDir,
                                        "install_" + apkName.replace(Regex("[^A-Za-z0-9._-]+"), "_"))
                                    apkFile.outputStream().use { zip.copyTo(it) }
                                    saveStreamDirect(apkName, apkFile.inputStream())
                                    updateInstallCheck(apkName, InstallStatus.WAITING,
                                        "Ricevuta nello ZIP · in attesa di installazione")
                                    installApkFile(apkName, apkFile)
                                    apkFile.delete()
                                }
                                entry = zip.nextEntry
                            }
                        }
                        updateInstallCheck(name,
                            if (found > 0) InstallStatus.DONE else InstallStatus.SKIPPED,
                            if (found > 0) "ZIP elaborato: $found app" else "Nessun APK nello ZIP")
                    } else {
                        installApkFile(name, source)
                    }
                }.onFailure {
                    updateInstallCheck(name, InstallStatus.FAILED, "Non installata: ${it.message}")
                    addLog("✖ Installazione fallita $name: ${it.message}")
                }
                if (source.name.startsWith("install_")) source.delete()
            }
        }
    }

    private suspend fun installApkFile(name: String, file: File) {
        val shizukuState = ShizukuManager.refresh()
        if (shizukuState != ShizukuManager.State.READY) {
            val why = when (shizukuState) {
                ShizukuManager.State.NOT_INSTALLED -> "Shizuku non installato su questo telefono"
                ShizukuManager.State.NOT_RUNNING -> "Shizuku installato ma non avviato"
                ShizukuManager.State.NO_PERMISSION -> "permesso Shizuku non concesso a GuidedDebloat"
                ShizukuManager.State.READY -> ""
            }
            updateInstallCheck(name, InstallStatus.FAILED,
                "Non installata: $why · APK salvato in Download/GuidedDebloat")
            addLog("✖ Non installata $name: $why")
            return
        }
        updateInstallCheck(name, InstallStatus.INSTALLING, "Installazione tramite Shizuku in corso…")
        addLog("Installazione automatica: $name…")
        val result = ShizukuManager.execWithInput("pm install -r -g -S ${file.length()}", file)
        if (result.code == 0 && result.out.contains("Success")) {
            updateInstallCheck(name, InstallStatus.DONE, "Installata ✔")
            addLog("✔ Installata: $name")
        } else {
            val why = result.text.ifBlank { "codice ${result.code}" }
            updateInstallCheck(name, InstallStatus.FAILED, "Non installata: $why")
            addLog("✖ Installazione fallita $name: $why")
        }
    }

    fun localIp(): String? = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { iface -> iface.inetAddresses.toList().filterIsInstance<Inet4Address>()
                .map { iface.name.lowercase() to it.hostAddress.orEmpty() } }
            .filter { (_, ip) -> ip.isNotBlank() && !ip.startsWith("127.") }
        // Wi-Fi Direct collegato (senza hotspot): il ricevente raggiunge solo l'IP dell'interfaccia p2p.
        if (LocalHotspot.ssid == null && WifiDirect.groupFormed) {
            val p2p = candidates.firstOrNull { (name, _) -> name.contains("p2p") }?.second
                ?: candidates.firstOrNull { (_, ip) -> ip.startsWith("192.168.49.") }?.second
            if (p2p != null) return@runCatching p2p
        }
        // Con hotspot temporaneo attivo il QR deve portare l'IP dell'interfaccia AP
        // (spesso ap0/swlan0/wlan1, gateway tipo 192.168.43.1), non quello del modem:
        // il ricevente si collega all'hotspot e quell'IP del modem non lo raggiunge.
        if (LocalHotspot.ssid != null) {
            candidates.firstOrNull { (name, ip) ->
                (name.contains("ap") || name.contains("swlan") || name == "wlan1") && ip.startsWith("192.168.")
            }?.second
                ?: candidates.firstOrNull { (_, ip) -> ip.startsWith("192.168.43.") || ip.startsWith("192.168.49.") }?.second
                ?: candidates.firstOrNull { (name, ip) -> name != "wlan0" && ip.startsWith("192.168.") }?.second
                ?: candidates.firstOrNull()?.second
        } else
        // Senza hotspot preferisci la rete del modem (wlan, non 192.168.49.x del Wi-Fi Direct).
        candidates.firstOrNull { (name, ip) -> name.startsWith("wlan") && !ip.startsWith("192.168.49.") }?.second
            ?: candidates.firstOrNull { (_, ip) -> ip.startsWith("192.168.") && !ip.startsWith("192.168.49.") }?.second
            ?: candidates.firstOrNull { (_, ip) -> ip.startsWith("10.") || ip.startsWith("172.") }?.second
            ?: candidates.firstOrNull()?.second
    }.getOrNull()

    /** Diagnostica: registra nel registro dell'app indirizzo locale scelto e interfaccia attiva. */
    private fun logLocalAddress(label: String, ip: String?) {
        val iface = ip?.let { chosen ->
            runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .firstOrNull { it.isUp && !it.isLoopback &&
                        it.inetAddresses.toList().any { addr -> addr.hostAddress == chosen } }?.name
            }.getOrNull()
        }
        com.example.guideddebloat.AppLog.info("Trasferimento",
            "$label · indirizzo locale scelto: ${ip ?: "nessuno"} · interfaccia attiva: ${iface ?: "sconosciuta"}")
    }

    fun startReceive(ctx: Context): String? = start(ctx, emptyList())
    fun startSend(ctx: Context, files: List<SharedFile>): String? = start(ctx, files)

    private fun start(ctx: Context, files: List<SharedFile>): String? {
        // Solo i server della sessione precedente: hotspot/gruppo già creati vanno riusati.
        closeServers(); sessionGeneration++
        appCtx = ctx.applicationContext; shared = files
        totalBytes = files.sumOf { it.size }; sentBytes = 0L; progress.value = 0f
        progressLabel.value = if (files.isEmpty()) null else "0 / ${formatSize(totalBytes)}"
        transferStart = System.currentTimeMillis()
        val ip = localIp() ?: run {
            logLocalAddress("Avvio trasferimento non riuscito", null)
            TransferService.stop(appCtx) // rilascia wake/Wi-Fi lock di un'eventuale sessione precedente
            return null
        }
        logLocalAddress(if (files.isEmpty()) "Ricezione pronta" else "Invio pronto", ip)
        token = UUID.randomUUID().toString().take(8)
        val socket = ServerSocket(0); server = socket; active = true; httpPort = socket.localPort; tcpPort = 0
        var address = "http://$ip:${socket.localPort}/?t=$token"
        val ssid = LocalHotspot.ssid ?: WifiDirect.groupSsid; val pass = LocalHotspot.passphrase ?: WifiDirect.groupPassphrase
        if (!ssid.isNullOrBlank() && !pass.isNullOrBlank()) {
            address += "&ssid=${java.net.URLEncoder.encode(ssid, "UTF-8")}&pass=${java.net.URLEncoder.encode(pass, "UTF-8")}&sec=${if (LocalHotspot.ssid != null) LocalHotspot.security else "wpa2"}"
        }
        if (files.isNotEmpty()) {
            fastQueue.clear(); fastQueue.addAll(files); fastTotalFiles = files.size; fastStreamFailures = 0
            val fast = ServerSocket(0); fastServer = fast
            tcpPort = fast.localPort; address += "&tcp=${fast.localPort}"
            thread(isDaemon = true, name = "fast-transfer") {
                while (active) {
                    val client = runCatching { fast.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { handleFast(client) }
                }
            }
        }
        url.value = address; running.value = true; sessionOpen = true; TransferService.start(ctx)
        LanDiscovery.announce(android.os.Build.MODEL, address)
        log.value = listOf(if (files.isEmpty()) "Pronto a ricevere" else "Pronto a inviare ${files.size} file")
        updateLinkMode(when {
            LocalHotspot.ssid != null -> LinkMode.HOTSPOT
            WifiDirect.groupFormed -> LinkMode.DIRECT
            else -> LinkMode.SAME_WIFI
        }, "pronto · $ip")
        thread(isDaemon = true, name = "local-transfer") {
            while (active) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { handle(client) }
            }
        }
        return address
    }

    /** L'hotspot parte in modo asincrono: quando e' pronto, rigenera il QR con
     *  nome/password hotspot e IP dell'interfaccia AP, stessi token e porte. */
    fun refreshAddressForHotspot() {
        if (!active || httpPort == 0) return
        val ip = localIp() ?: return
        var address = "http://$ip:$httpPort/?t=$token"
        val ssid = LocalHotspot.ssid ?: WifiDirect.groupSsid; val pass = LocalHotspot.passphrase ?: WifiDirect.groupPassphrase
        if (!ssid.isNullOrBlank() && !pass.isNullOrBlank()) {
            address += "&ssid=${java.net.URLEncoder.encode(ssid, "UTF-8")}&pass=${java.net.URLEncoder.encode(pass, "UTF-8")}&sec=${if (LocalHotspot.ssid != null) LocalHotspot.security else "wpa2"}"
        }
        if (tcpPort != 0) address += "&tcp=$tcpPort"
        if (address != url.value) {
            url.value = address
            LanDiscovery.announce(android.os.Build.MODEL, address)
            logLocalAddress("QR aggiornato", ip)
            updateLinkMode(when {
                LocalHotspot.ssid != null -> LinkMode.HOTSPOT
                WifiDirect.groupFormed -> LinkMode.DIRECT
                else -> LinkMode.SAME_WIFI
            }, "QR aggiornato · $ip")
            addLog("QR aggiornato: $ssid · $ip")
        }
    }

    private fun handleFast(client: Socket) {
        runCatching {
            client.tcpNoDelay = true; client.sendBufferSize = 4 * 1024 * 1024
            val input = java.io.DataInputStream(java.io.BufferedInputStream(client.getInputStream()))
            val receivedToken = input.readUTF()
            if (receivedToken != token) { client.close(); return }
            val output = java.io.DataOutputStream(java.io.BufferedOutputStream(client.getOutputStream(), 4 * 1024 * 1024))
            if (sentBytes == 0L) {
                totalBytes = shared.sumOf { it.size }; progress.value = 0f
                transferStart = System.currentTimeMillis(); running.value = true
                addLog("Ricevente collegato da ${client.inetAddress.hostAddress} · 4 flussi TCP")
            }
            output.writeInt(fastTotalFiles); output.writeLong(shared.sumOf { it.size }); output.flush()
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val file = fastQueue.poll() ?: break
                output.writeUTF(file.name); output.writeLong(file.size)
                appCtx.contentResolver.openInputStream(file.uri)?.use { stream ->
                    while (true) { val read = stream.read(buffer); if (read < 0) break
                        output.write(buffer, 0, read); addDownloaded(read) }
                }
                output.flush()
            }
            output.writeUTF(""); output.writeLong(0); output.flush(); client.close()
            if (fastQueue.isEmpty() && fastStreamFailures > 0) {
                // Un flusso è caduto: sessione e hotspot restano aperti, il ricevente
                // riprende i file mancanti sul canale compatibile con ripresa da Range.
                addLog("Canale veloce interrotto: sessione mantenuta aperta per la ripresa dei file mancanti")
            } else if (fastQueue.isEmpty()) {
                progress.value = 1f
                val seconds = (System.currentTimeMillis() - transferStart).coerceAtLeast(1) / 1000.0
                val average = "%.1f".format(totalBytes / 1e6 / seconds)
                progressLabel.value = "✔ Completato · media $average MB/s"
                running.value = false
                addLog("✔ Invio completato · media $average MB/s")
                // Chiudi la sessione: il prossimo invio deve generare un nuovo QR.
                stop()
            }
        }.onFailure {
            fastStreamFailures++
            addLog("Canale veloce interrotto: ${it.message}")
            com.example.guideddebloat.AppLog.error("Trasferimento veloce", it.message ?: "errore")
        }
    }

    private fun downloadFast(senderUrl: String): Boolean {
        val query = senderUrl.substringAfter("?", "")
        val params = query.split("&").mapNotNull { part ->
            val kv = part.split("=", limit = 2); if (kv.size == 2) kv[0] to URLDecoder.decode(kv[1], "UTF-8") else null
        }.toMap()
        val tcpPort = params["tcp"]?.toIntOrNull() ?: return false
        val host = java.net.URI(senderUrl).host ?: return false
        val tokenPart = params["t"] ?: return false
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Exception>()
        val completed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val expectedFiles = java.util.concurrent.atomic.AtomicInteger(-1)
        fastCompleted = emptySet()
        val threads = (1..4).map { streamId ->
            kotlin.concurrent.thread(isDaemon = true, name = "fast-download-$streamId") {
              runCatching {
                Socket().use { socket ->
                    socket.tcpNoDelay = true; socket.receiveBufferSize = 4 * 1024 * 1024
                    socket.connect(java.net.InetSocketAddress(host, tcpPort), 10000)
                    val output = java.io.DataOutputStream(socket.getOutputStream())
                    output.writeUTF(tokenPart); output.flush()
                    val input = java.io.DataInputStream(java.io.BufferedInputStream(socket.getInputStream(), 4 * 1024 * 1024))
                    val count = input.readInt(); val total = input.readLong()
                    expectedFiles.compareAndSet(-1, count)
                    synchronized(this) {
                        if (sentBytes == 0L) {
                            totalBytes = total; transferStart = System.currentTimeMillis()
                            addLog("Canale veloce TCP collegato a $host:$tcpPort · $count file · ${formatSize(total)} · 4 flussi")
                        }
                    }
                    while (true) {
                        val name = input.readUTF(); val size = input.readLong()
                        if (name.isEmpty()) break
                        val received = saveStreamDirectCounting(name, input, size)
                        // Dimensione finale verificata PRIMA di considerare il file completato:
                        // se è incompleto resta il parziale in cache e si riprende da lì.
                        check(received == size) { "File incompleto: $name · $received/$size byte" }
                        finishPartialFile(name, size)
                        completed.add("$name|$size")
                        addLog("Ricevuto veloce: $name · dimensione verificata")
                    }
                }
              }.onFailure { failures.add(it as? Exception ?: Exception(it)) }
            }
        }
        threads.forEach { it.join() }
        fastCompleted = completed.toSet()
        val incomplete = expectedFiles.get() < 0 || completed.size < expectedFiles.get()
        if (incomplete) {
            // Caduta temporanea o canale non raggiungibile: i file già verificati si
            // saltano, gli altri si riprendono dal punto raggiunto sul canale compatibile.
            val error = failures.firstOrNull()
            updateLinkMode(currentLinkMode, "canale veloce interrotto · ripresa dei file mancanti")
            addLog("Canale veloce incompleto (${error?.message ?: "file mancanti"}): " +
                "${completed.size} file già verificati, riprendo gli altri dal punto raggiunto")
            if (error != null) com.example.guideddebloat.AppLog.error("Trasferimento",
                "Canale veloce incompleto: ${error.message}")
            return false
        }
        progress.value = 1f
        val seconds = (System.currentTimeMillis() - transferStart).coerceAtLeast(1) / 1000.0
        val average = "%.1f".format(totalBytes / 1e6 / seconds)
        progressLabel.value = "✔ Completato · media $average MB/s"
        addLog("✔ Trasferimento veloce completato · media $average MB/s")
        WifiJoiner.release()
        return true
    }

    /** Parziale in cache condiviso tra canale veloce e ripresa HTTP: è il punto
     *  da cui il download riparte dopo una caduta temporanea. */
    private fun partialFile(name: String, size: Long): File =
        File(appCtx.cacheDir, "resume_${(name + "|" + size).hashCode()}.part")

    /** Solo dopo la verifica della dimensione finale il parziale diventa il file
     *  definitivo in Download/GuidedDebloat. */
    private fun finishPartialFile(name: String, size: Long) {
        val partial = partialFile(name, size)
        if (!partial.exists()) partial.createNewFile() // file vuoto
        check(partial.length() == size) {
            "Dimensione finale non valida: $name · ${partial.length()}/$size byte"
        }
        saveStreamDirect(name, partial.inputStream())
        // APK/ZIP verificato: copia per l'installazione automatica con checklist.
        val lower = name.lowercase()
        if (lower.endsWith(".apk") || lower.endsWith(".zip")) {
            val installCopy = File(appCtx.cacheDir,
                "install_" + name.replace(Regex("[^A-Za-z0-9._-]+"), "_"))
            partial.copyTo(installCopy, overwrite = true)
            queueAutoInstall(name, installCopy)
        }
        partial.delete()
    }

    /** Canale veloce: scrive nel parziale in cache e restituisce i byte ricevuti;
     *  se il flusso cade, il parziale resta per la ripresa dal punto raggiunto. */
    private fun saveStreamDirectCounting(name: String, input: InputStream, size: Long): Long {
        val partial = partialFile(name, size)
        val buffer = ByteArray(4 * 1024 * 1024)
        var remaining = size
        FileOutputStream(partial, false).use { output ->
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                output.write(buffer, 0, read); remaining -= read; addDownloaded(read)
            }
        }
        return size - remaining
    }

    /** Singolo file con ripetizione automatica: a ogni caduta temporanea riparte
     *  con Range dal byte già raggiunto nel parziale, fino a MAX_FILE_ATTEMPTS tentativi.
     *  Il file è completato solo dopo la verifica della dimensione finale. */
    private fun downloadResumable(base: String, index: Int, tokenPart: String, name: String, size: Long) {
        val partial = partialFile(name, size)
        if (partial.length() > size) partial.delete()
        var countedExisting = false
        var attempt = 0
        while (partial.length() < size) {
            check(sessionOpen) { "Trasferimento interrotto" }
            attempt++
            try {
                val offset = partial.length()
                val connection = java.net.URL("$base/file/$index?t=$tokenPart")
                    .openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 10000; connection.readTimeout = 60000
                connection.setRequestProperty("Connection", "close")
                if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                val code = connection.responseCode
                check(code == 200 || code == 206) { "HTTP $code" }
                val append = offset > 0 && code == 206
                if (append && !countedExisting) { addDownloaded(offset.toInt()); countedExisting = true }
                if (!append && countedExisting) { addDownloaded(-offset.toInt()); countedExisting = false }
                connection.inputStream.use { input ->
                    FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val read = input.read(buffer); if (read < 0) break
                            output.write(buffer, 0, read); addDownloaded(read)
                        }
                    }
                }
                if (partial.length() < size) throw java.io.IOException(
                    "Caduta temporanea a ${partial.length()}/$size byte")
            } catch (e: Exception) {
                if (!sessionOpen || attempt >= MAX_FILE_ATTEMPTS) throw e
                addLog("Ripresa automatica $name: tentativo ${attempt + 1}/$MAX_FILE_ATTEMPTS " +
                    "da ${formatSize(partial.length())} (${e.message})")
                Thread.sleep(minOf(1000L * attempt, 5000L))
            }
        }
        // Verifica dimensione finale PRIMA di considerare il file completato.
        check(partial.length() == size) {
            "Dimensione finale non valida: $name · ${partial.length()}/$size byte"
        }
        finishPartialFile(name, size)
    }

    /** Scarica tutto dentro l'app, senza passare dal browser. */
    fun downloadInApp(ctx: Context, senderUrl: String, useWifiDirect: Boolean = true) {
        sessionGeneration++; sessionOpen = true
        appCtx = ctx.applicationContext; TransferService.start(ctx) // wake lock + Wi-Fi lock attivi
        lastSenderUrl = senderUrl; lastUseWifiDirect = useWifiDirect
        clearInstallChecks()
        running.value = true; progress.value = 0f; progressLabel.value = "Collegamento al telefono che invia…"
        LanDiscovery.markConnectedUrl(senderUrl)
        LanDiscovery.stopListen("connessione di trasferimento avviata")
        downloadJob = CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                logLocalAddress("Tentativo di connessione del ricevente", localIp())
                val joined = WifiJoiner.ensureConnected(appCtx, senderUrl) { addLog(it) }
                com.example.guideddebloat.AppLog.info("Trasferimento",
                    "Esito tentativo di connessione: ${if (joined.ok) "riuscito" else "fallito"} · ${joined.message}")
                logLocalAddress("Dopo il tentativo di connessione", localIp())
                updateLinkMode(when {
                    !joined.ok -> LinkMode.NONE
                    joined.message == "Wi-Fi Direct" ||
                        senderUrl.contains("://192.168.49.") -> LinkMode.DIRECT
                    senderUrl.contains("ssid=") -> LinkMode.HOTSPOT
                    else -> LinkMode.SAME_WIFI
                }, joined.message)
                if (!joined.ok) throw Exception(joined.message)
                if (downloadFast(senderUrl)) return@runCatching
                val base = senderUrl.substringBefore("/?")
                val tokenPart = senderUrl.substringAfter("t=", "").substringBefore("&")
                var manifestText: String? = null; var lastError: Exception? = null
                repeat(15) {
                    try { manifestText = java.net.URL("$base/manifest?t=$tokenPart").readText(); return@repeat }
                    catch (e: Exception) { lastError = e; Thread.sleep(1000) }
                }
                val manifestTextFinal = manifestText ?: throw (lastError ?: Exception("Telefono non raggiungibile"))
                val manifest = org.json.JSONArray(manifestTextFinal)
                totalBytes = (0 until manifest.length()).sumOf { manifest.getJSONObject(it).optLong("size") }
                // I file già ricevuti e verificati sul canale veloce contano come fatti:
                // qui si riprendono solo quelli mancanti o interrotti.
                sentBytes = (0 until manifest.length()).sumOf {
                    val item = manifest.getJSONObject(it)
                    if ("${item.getString("name")}|${item.optLong("size")}" in fastCompleted)
                        item.optLong("size") else 0L
                }
                progress.value = if (totalBytes > 0) sentBytes.toFloat() / totalBytes else 0f
                transferStart = System.currentTimeMillis(); running.value = true
                addLog("Download nell'app: ${manifest.length()} file · ${formatSize(totalBytes)}" +
                    if (fastCompleted.isEmpty()) "" else " · ${fastCompleted.size} già verificati")
                // 4 flussi paralleli, scrittura diretta su disco, buffer da 1 MB.
                val indices = (0 until manifest.length()).toList()
                val chunks = indices.chunked((indices.size + 3) / 4)
                kotlinx.coroutines.coroutineScope {
                    chunks.map { chunk ->
                        async(kotlinx.coroutines.Dispatchers.IO) {
                            for (i in chunk) {
                                val item = manifest.getJSONObject(i); val name = item.getString("name")
                                val size = item.optLong("size")
                                if ("$name|$size" in fastCompleted) {
                                    addLog("Già ricevuto e verificato: $name"); continue
                                }
                                if (size > 8 * 1024 * 1024) {
                                    downloadParallelRanges(base, i, tokenPart, name, size)
                                } else {
                                    downloadResumable(base, i, tokenPart, name, size)
                                }
                                // Qui il file è completato solo perché la dimensione finale
                                // è già stata verificata dentro le due funzioni sopra.
                                addLog("Ricevuto nell'app: $name · dimensione verificata")
                                // APK/ZIP: installazione automatica già messa in coda
                                // con checklist al completamento verificato del file.
                            }
                        }
                    }.awaitAll()
                }
                progress.value = 1f; addLog("✔ Trasferimento completato nell'app")
            }.onFailure {
                addLog("Errore download nell'app: ${it.message}")
                com.example.guideddebloat.AppLog.error("Trasferimento", "Download nell'app fallito: ${it.message}")
            }
            // Fine operazione (riuscita o fallita): lock rilasciati dal servizio in onDestroy,
            // rete hotspot sganciata e gruppo locale chiuso, nessuna sessione aperta.
            running.value = false; sessionOpen = false
            TransferService.stop(appCtx); releaseHotspotNetwork()
            WifiDirect.disconnect(); WifiDirect.unregister(appCtx); LocalHotspot.stop()
        }
    }

    private suspend fun downloadParallelRanges(base: String, index: Int, tokenPart: String, name: String, size: Long) {
        val streams = 8
        val partSize = (size + streams - 1) / streams
        val partFiles = (0 until streams).map { part ->
            java.io.File(appCtx.cacheDir, "transfer_${index}_$part.part")
        }
        // Se esiste il parziale del canale veloce, la prima parte riparte da lì:
        // i byte già raggiunti non vengono riscaricati.
        val fastPartial = partialFile(name, size)
        if (fastPartial.length() in 1..size) {
            java.io.FileInputStream(fastPartial).use { input ->
                partFiles.forEach { partFile ->
                    val expected = minOf(partSize, size - partFiles.indexOf(partFile) * partSize)
                        .coerceAtLeast(0)
                    java.io.FileOutputStream(partFile).use { output ->
                        var remaining = expected
                        val buffer = ByteArray(1024 * 1024)
                        while (remaining > 0) {
                            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (read < 0) break
                            output.write(buffer, 0, read); remaining -= read
                        }
                    }
                }
            }
            var alreadyCounted = fastPartial.length()
            while (alreadyCounted > 0) {
                val chunk = minOf(alreadyCounted, 1024L * 1024).toInt()
                addDownloaded(chunk); alreadyCounted -= chunk
            }
            addLog("Ripresa $name dal punto raggiunto: ${formatSize(fastPartial.length())} già presenti")
        } else partFiles.forEach { it.delete() }
        kotlinx.coroutines.coroutineScope {
            partFiles.mapIndexed { part, partFile ->
                async(kotlinx.coroutines.Dispatchers.IO) {
                    val start = part * partSize; val end = minOf(size - 1, start + partSize - 1)
                    val expected = if (start <= end) end - start + 1 else 0L
                    if (partFile.length() > expected) partFile.delete()
                    var attempt = 0
                    while (partFile.length() < expected) {
                        check(sessionOpen) { "Trasferimento interrotto" }
                        attempt++
                        try {
                            val already = partFile.length()
                            val connection = java.net.URL("$base/file/$index?t=$tokenPart")
                                .openConnection() as java.net.HttpURLConnection
                            connection.connectTimeout = 10000; connection.readTimeout = 120000
                            // Ripresa dal punto raggiunto dentro questa parte del file.
                            connection.setRequestProperty("Range", "bytes=${start + already}-$end")
                            connection.setRequestProperty("Connection", "close")
                            val code = connection.responseCode
                            check(code == 206 || (already == 0L && code == 200)) { "HTTP $code" }
                            connection.inputStream.use { input ->
                                java.io.FileOutputStream(partFile, already > 0).use { output ->
                                    val buffer = ByteArray(1024 * 1024)
                                    while (true) { val read = input.read(buffer); if (read < 0) break
                                        output.write(buffer, 0, read); addDownloaded(read) }
                                }
                            }
                            if (partFile.length() < expected) throw java.io.IOException(
                                "Caduta temporanea parte ${part + 1}: ${partFile.length()}/$expected byte")
                        } catch (e: Exception) {
                            if (!sessionOpen || attempt >= MAX_FILE_ATTEMPTS) throw e
                            addLog("Ripresa automatica $name parte ${part + 1}: " +
                                "tentativo ${attempt + 1}/$MAX_FILE_ATTEMPTS da ${formatSize(partFile.length())}")
                            Thread.sleep(minOf(1000L * attempt, 5000L))
                        }
                    }
                    check(partFile.length() == expected) {
                        "Parte ${part + 1} non valida: ${partFile.length()}/$expected byte"
                    }
                }
            }.awaitAll()
        }
        // Dimensione finale verificata PRIMA di ricomporre e considerare il file completato.
        val assembledSize = partFiles.sumOf { it.length() }
        check(assembledSize == size) {
            "Dimensione finale non valida: $name · $assembledSize/$size byte"
        }
        // Ricomponi in Download senza ricaricare in memoria.
        val sequence = java.io.SequenceInputStream(java.util.Collections.enumeration(
            partFiles.map { java.io.FileInputStream(it) }))
        // saveStreamToDownloads conta di nuovo i byte: usa salvataggio diretto.
        saveStreamDirect(name, sequence)
        // APK/ZIP grande verificato: copia assemblata per installazione con checklist.
        val lower = name.lowercase()
        if (lower.endsWith(".apk") || lower.endsWith(".zip")) {
            val installCopy = File(appCtx.cacheDir,
                "install_" + name.replace(Regex("[^A-Za-z0-9._-]+"), "_"))
            installCopy.outputStream().use { output ->
                partFiles.forEach { part -> part.inputStream().use { it.copyTo(output) } }
            }
            queueAutoInstall(name, installCopy)
        }
        partFiles.forEach { it.delete() }
        partialFile(name, size).delete()
    }

    private fun saveStreamDirect(name: String, input: InputStream) {
        val buffer = ByteArray(1024 * 1024)
        fun copyTo(output: OutputStream) {
            while (true) { val read = input.read(buffer); if (read < 0) break; output.write(buffer, 0, read) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GuidedDebloat")
            }
            val uri = appCtx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) { appCtx.contentResolver.openOutputStream(uri)?.use { copyTo(it) }; return }
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GuidedDebloat")
        dir.mkdirs(); FileOutputStream(File(dir, name)).use { copyTo(it) }
    }

    private fun releaseHotspotNetwork() = WifiJoiner.release()

    /** QR 1 (WIFI:...): collega questo telefono all'hotspot temporaneo dell'altro. */
    fun joinHotspot(ctx: Context, ssid: String, pass: String, sec: String = "wpa2") {
        sessionGeneration++; sessionOpen = true
        appCtx = ctx.applicationContext
        TransferService.start(ctx) // wake lock + Wi-Fi lock anche durante il collegamento
        running.value = true; progress.value = 0f; progressLabel.value = "Collegamento all'hotspot $ssid…"
        LanDiscovery.stopListen("collegamento hotspot avviato")
        updateLinkMode(LinkMode.HOTSPOT, "collegamento a $ssid in corso…")
        addLog("Mi collego a $ssid… conferma la finestra di sistema se compare")
        CoroutineScope(Dispatchers.IO).launch {
            val r = WifiJoiner.join(ctx, ssid, pass, WifiSec.parse(sec))
            updateLinkMode(if (r.ok) LinkMode.HOTSPOT else LinkMode.NONE,
                if (r.ok) "collegato a $ssid · in attesa del QR 2" else r.message)
            if (r.ok) addLog("Collegato all'hotspot $ssid") else addLog(r.message)
            progressLabel.value = if (r.ok) "✔ Collegato all'hotspot $ssid · ora inquadra il QR 2"
                else "✖ ${r.message}"
            running.value = false
            // Se collegato, servizio e lock restano attivi in attesa del QR 2 (downloadInApp
            // li riusa); se fallito, rilascia tutto subito.
            if (!r.ok) { sessionOpen = false; TransferService.stop(appCtx); releaseHotspotNetwork() }
        }
    }

    /** @param dropLink true = chiude anche hotspot / Wi-Fi Direct (pulsante Interrompi,
     *  chiusura schermata); false = solo riavvio, il collegamento resta per riprovare. */
    fun cancelDownload(dropLink: Boolean = true) {
        sessionOpen = false
        downloadJob?.cancel(); downloadJob = null
        if (dropLink) stop() else {
            if (active) closeServers()
            if (::appCtx.isInitialized) TransferService.stop(appCtx) // lock rilasciati in onDestroy
            releaseHotspotNetwork()
        }
        running.value = false; progressLabel.value = "✖ Trasferimento interrotto"
        addLog("Trasferimento interrotto dall'utente")
    }
    fun restartDownload(ctx: Context) {
        val url = lastSenderUrl ?: return
        cancelDownload(dropLink = false); downloadInApp(ctx, url, lastUseWifiDirect)
    }

    /** Chiusura completa della sessione: server, annuncio LAN, servizio (wake/Wi-Fi lock
     *  rilasciati nel suo onDestroy), rete hotspot agganciata, gruppo Wi-Fi Direct
     *  (ricerca, connessione e gruppo fermati da WifiDirect.disconnect, poi ricevitore
     *  deregistrato da WifiDirect.unregister) e hotspot locale. */
    fun stop() {
        sessionOpen = false
        closeServers()
        if (::appCtx.isInitialized) TransferService.stop(appCtx)
        releaseHotspotNetwork()
        WifiDirect.disconnect()
        if (::appCtx.isInitialized) WifiDirect.unregister(appCtx)
        LocalHotspot.stop()
    }

    /** Solo server HTTP/TCP e annuncio LAN, senza toccare collegamento e lock:
     *  usato da start() per riusare hotspot/gruppo già creati. */
    private fun closeServers() {
        active = false; running.value = false; url.value = null; LanDiscovery.stopAnnounce()
        runCatching { server?.close() }; server = null
        runCatching { fastServer?.close() }; fastServer = null
    }

    private fun addLog(line: String) { log.value = (log.value + line).takeLast(30) }

    private fun handle(client: Socket) {
        // Una disconnessione del ricevente non deve mai far crashare l'app.
        runCatching {
        client.use { socket ->
            runCatching { socket.tcpNoDelay = true; socket.sendBufferSize = 1024 * 1024; socket.receiveBufferSize = 1024 * 1024 }
            val input = BufferedInputStream(socket.getInputStream(), 256 * 1024)
            val output = java.io.BufferedOutputStream(socket.getOutputStream(), 1024 * 1024)
            val header = readHeader(input) ?: return
            val lines = header.split("\r\n")
            val request = lines.firstOrNull().orEmpty().split(" ")
            val method = request.getOrNull(0).orEmpty(); val path = request.getOrNull(1).orEmpty()
            if (!path.contains("t=$token") && !path.startsWith("/file/")) {
                respond(output, 403, "text/plain", "Token non valido".toByteArray()); return
            }
            when {
                method == "GET" && path.startsWith("/manifest") -> respond(output, 200, "application/json",
                    org.json.JSONArray().apply { shared.forEach { f -> put(org.json.JSONObject()
                        .put("name", f.name).put("size", f.size)) } }.toString().toByteArray())
                method == "GET" && path.startsWith("/all.zip") -> serveZip(output)
                method == "GET" && path.startsWith("/file/") -> serveFile(path, output, lines)
                method == "GET" -> respond(output, 200, "text/html; charset=utf-8", page().toByteArray())
                method == "POST" -> receiveUpload(lines, input, output)
                else -> respond(output, 405, "text/plain", "Metodo non supportato".toByteArray())
            }
            runCatching { output.flush() }
        }
        }.onFailure {
            addLog("Connessione interrotta dal ricevente: ${it.message}")
            com.example.guideddebloat.AppLog.error("Trasferimento", "Connessione interrotta: ${it.message}")
        }
    }

    private fun readHeader(input: InputStream): String? {
        val bytes = mutableListOf<Byte>(); var matched = 0
        val end = byteArrayOf(13, 10, 13, 10)
        while (bytes.size < 65536) {
            val b = input.read(); if (b < 0) return null
            bytes.add(b.toByte())
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b.toByte() == end[0]) 1 else 0
            if (matched == 4) return String(bytes.toByteArray(), Charsets.UTF_8)
        }
        return null
    }

    private fun page(): String {
        val zipButton = if (shared.size > 1)
            "<p><a href=\"/all.zip?t=$token\" download style=\"display:block;padding:18px;background:#315ce8;color:white;text-align:center;border-radius:14px;font-size:20px\">⬇ Scarica tutto in un unico ZIP (${shared.size} file)</a></p>" else ""
        val downloads = zipButton + shared.mapIndexed { i, f ->
            "<p><a href=\"/file/$i?t=$token\" download>⬇ ${escape(f.name)} (${formatSize(f.size)})</a></p>"
        }.joinToString("")
        return """<!doctype html><html lang="it"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Guided Debloat · Trasferimento locale</title>
<body style="font-family:sans-serif;max-width:640px;margin:32px auto;padding:20px">
<h1>Trasferimento locale</h1><p>Stessa rete Wi-Fi, nessuna pubblicità, nessun cloud.</p>
$downloads
<h2>Invia file a questo telefono</h2>
<form method="post" enctype="multipart/form-data" action="/?t=$token">
<input type="file" name="files" multiple style="width:100%;padding:16px">
<button style="width:100%;padding:16px;font-size:18px">Invia</button></form></body></html>"""
    }

    private fun serveFile(path: String, output: OutputStream, requestLines: List<String> = emptyList()) {
        val index = path.substringAfter("/file/").substringBefore("?").toIntOrNull()
        val file = index?.let { shared.getOrNull(it) } ?: run {
            respond(output, 404, "text/plain", "File non trovato".toByteArray()); return
        }
        val rangeHeader = requestLines.firstOrNull { it.startsWith("Range:", true) }
            ?.substringAfter(":")?.trim()
        var start = 0L; var end = file.size - 1
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val parts = rangeHeader.removePrefix("bytes=").split("-")
            start = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            end = parts.getOrNull(1)?.toLongOrNull() ?: end
            end = minOf(end, file.size - 1)
        }
        val length = (end - start + 1).coerceAtLeast(0)
        val status = if (rangeHeader == null) "200 OK" else "206 Partial Content"
        val header = "HTTP/1.1 $status\r\nContent-Type: application/octet-stream\r\n" +
            "Accept-Ranges: bytes\r\n" +
            (if (rangeHeader == null) "" else "Content-Range: bytes $start-$end/${file.size}\r\n") +
            "Content-Disposition: attachment; filename=\"${file.name.replace("\"", "")}\"\r\n" +
            "Content-Length: $length\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray())
        appCtx.contentResolver.openInputStream(file.uri)?.use { input ->
            var skipped = 0L
            while (skipped < start) { val n = input.skip(start - skipped); if (n <= 0) break; skipped += n }
            countingCopyLimited(input, output, length)
        }
        output.flush(); if (rangeHeader == null) addLog("Inviato: ${file.name}")
    }

    private fun serveZip(output: OutputStream) {
        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\n" +
            "Content-Disposition: attachment; filename=\"guideddebloat-trasferimento.zip\"\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        val used = mutableSetOf<String>()
        java.util.zip.ZipOutputStream(output).use { zip ->
            shared.forEach { file ->
                var name = file.name; var n = 1
                while (!used.add(name)) { name = "${file.name.substringBeforeLast('.')}-${n++}.${file.name.substringAfterLast('.', "")}" }
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                appCtx.contentResolver.openInputStream(file.uri)?.use { countingCopy(it, zip) }
                zip.closeEntry()
            }
        }
        addLog("Inviato ZIP con ${shared.size} file")
    }

    private fun countingCopyLimited(input: InputStream, output: OutputStream, limit: Long) {
        val buffer = ByteArray(1024 * 1024); var remaining = limit
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            output.write(buffer, 0, read); remaining -= read
        }
    }

    private fun countingCopy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(1024 * 1024)
        var lastUi = 0L
        while (true) {
            val read = input.read(buffer); if (read < 0) break
            output.write(buffer, 0, read)
            sentBytes += read
            val now = System.currentTimeMillis()
            if (totalBytes > 0 && now - lastUi > 250) { lastUi = now
                progress.value = (sentBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                val elapsed = (System.currentTimeMillis() - transferStart).coerceAtLeast(1)
                val speed = sentBytes * 1000 / elapsed
                val eta = if (speed > 0) (totalBytes - sentBytes) / speed else 0
                progressLabel.value = "${formatSize(sentBytes)} / ${formatSize(totalBytes)} · ${formatSize(speed)}/s · circa ${eta}s"
            }
        }
    }

    private fun receiveUpload(headers: List<String>, input: InputStream, output: OutputStream) {
        val contentType = headers.firstOrNull { it.lowercase().startsWith("content-type:") }.orEmpty()
        val boundary = contentType.substringAfter("boundary=").trim()
        val length = headers.firstOrNull { it.lowercase().startsWith("content-length:") }
            ?.substringAfter(":")?.trim()?.toLongOrNull() ?: 0L
        if (boundary.isBlank() || length <= 0) {
            respond(output, 400, "text/plain", "Upload non valido".toByteArray()); return
        }
        val body = input.readNBytesCompat(length.toInt())
        val marker = "--$boundary".toByteArray()
        var pos = indexOf(body, marker, 0); var saved = 0
        while (pos >= 0) {
            val headerEnd = indexOf(body, "\r\n\r\n".toByteArray(), pos)
            if (headerEnd < 0) break
            val partHeader = String(body, pos, headerEnd - pos, Charsets.UTF_8)
            val dataStart = headerEnd + 4
            val next = indexOf(body, marker, dataStart)
            if (next < 0) break
            val dataEnd = if (next >= 2 && body[next - 2] == 13.toByte()) next - 2 else next
            val filename = Regex("filename=\"([^\"]*)\"").find(partHeader)?.groupValues?.get(1).orEmpty()
            if (filename.isNotBlank() && dataEnd > dataStart) {
                val clean = File(URLDecoder.decode(filename, "UTF-8")).name
                val data = body.copyOfRange(dataStart, dataEnd)
                saveToDownloads(clean, data)
                saved++; addLog("Ricevuto: $clean (${formatSize(data.size.toLong())})")
                maybeAutoInstall(clean, data)
            }
            pos = next
            if (pos + marker.size + 2 <= body.size && body[pos + marker.size] == '-'.code.toByte()) break
        }
        respond(output, 200, "text/html; charset=utf-8",
            "<h1>✅ $saved file ricevuti</h1><p>Salvati in Download/GuidedDebloat.</p>".toByteArray())
    }

    private fun maybeAutoInstall(name: String, data: ByteArray) {
        val lower = name.lowercase()
        if (!lower.endsWith(".apk") && !lower.endsWith(".zip")) return
        val installCopy = File(appCtx.cacheDir,
            "install_" + name.replace(Regex("[^A-Za-z0-9._-]+"), "_"))
        installCopy.writeBytes(data)
        queueAutoInstall(name, installCopy)
    }

    @Synchronized private fun addDownloaded(bytes: Int) {
        sentBytes += bytes
        val now = System.currentTimeMillis()
        if (totalBytes > 0 && now - lastProgressUi > 250) {
            lastProgressUi = now
            progress.value = (sentBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            val elapsed = (now - transferStart).coerceAtLeast(1)
            val speed = sentBytes * 1000 / elapsed
            val eta = if (speed > 0) (totalBytes - sentBytes) / speed else 0
            progressLabel.value = "${formatSize(sentBytes)} / ${formatSize(totalBytes)} · ${formatSize(speed)}/s · circa ${eta}s"
        }
    }
    private var lastProgressUi = 0L

    private fun saveStreamToDownloads(name: String, input: InputStream) {
        val buffer = ByteArray(1024 * 1024)
        fun copyTo(output: OutputStream) {
            while (true) { val read = input.read(buffer); if (read < 0) break
                output.write(buffer, 0, read); addDownloaded(read) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GuidedDebloat")
            }
            val uri = appCtx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) { appCtx.contentResolver.openOutputStream(uri)?.use { copyTo(it) }; return }
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GuidedDebloat")
        dir.mkdirs(); FileOutputStream(File(dir, name)).use { copyTo(it) }
    }

    private fun saveToDownloads(name: String, data: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GuidedDebloat")
            }
            val uri = appCtx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                appCtx.contentResolver.openOutputStream(uri)?.use { it.write(data) }; return
            }
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GuidedDebloat")
        dir.mkdirs(); FileOutputStream(File(dir, name)).use { it.write(data) }
    }

    private fun respond(output: OutputStream, code: Int, type: String, body: ByteArray) {
        output.write("HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        output.write(body); output.flush()
    }
    private fun indexOf(data: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..data.size - needle.size) {
            for (j in needle.indices) if (data[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
    private fun InputStream.readNBytesCompat(n: Int): ByteArray {
        val out = ByteArray(n); var read = 0
        while (read < n) { val r = read(out, read, n - read); if (r < 0) break; read += r }
        return if (read == n) out else out.copyOf(read)
    }
    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    fun formatSize(size: Long): String = when {
        size >= 1_000_000_000 -> "%.1f GB".format(size / 1e9)
        size >= 1_000_000 -> "%.1f MB".format(size / 1e6)
        size >= 1_000 -> "%.1f KB".format(size / 1e3)
        else -> "$size B"
    }
    fun describe(ctx: Context, uri: Uri): SharedFile {
        var name = "file"; var size = 0L
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0) size = c.getLong(si)
            }
        }
        return SharedFile(uri, name, size)
    }
}
