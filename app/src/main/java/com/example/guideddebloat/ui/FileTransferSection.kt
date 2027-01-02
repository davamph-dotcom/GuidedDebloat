package com.example.guideddebloat.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.net.wifi.p2p.WifiP2pDevice
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.guideddebloat.AppLog
import com.example.guideddebloat.transfer.InstalledAppInfo
import com.example.guideddebloat.transfer.LanDiscovery
import com.example.guideddebloat.transfer.LocalHotspot
import com.example.guideddebloat.transfer.LocalTransfer
import com.example.guideddebloat.transfer.MigrationHelper
import com.example.guideddebloat.transfer.SharedFile
import com.example.guideddebloat.transfer.TvBoxServer
import com.example.guideddebloat.transfer.WifiBand
import com.example.guideddebloat.transfer.WifiDirect
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** File condivisi da altre app (Condividi -> Trasferisci file con GuidedDebloat).
 *  Vengono copiati subito in cache: il permesso temporaneo del mittente può
 *  scadere, la copia locale resta pronta da inviare. */
object FileTransferInbox {
    val pending = MutableStateFlow<List<SharedFile>>(emptyList())
    val openRequests = MutableStateFlow(0)

    fun accept(ctx: Context, intent: Intent?) {
        if (intent == null) return
        val uris = linkedSetOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> intent.streamUri()?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE -> intent.streamUris().forEach { uris += it }
            Intent.ACTION_VIEW -> intent.data?.let { uris += it }
            else -> return
        }
        // Alcune app (WhatsApp inclusa) mettono gli stream solo in ClipData.
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
        }
        if (uris.isEmpty()) return
        openRequests.value += 1
        val app = ctx.applicationContext
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            val dir = File(app.cacheDir, "file-transfer-inbox").apply { mkdirs() }
            val copied = uris.mapNotNull { uri ->
                runCatching {
                    val described = LocalTransfer.describe(app, uri)
                    val safe = File(described.name).name.ifBlank { "file" }
                    var target = File(dir, safe)
                    var n = 1
                    while (target.exists() && target.length() != described.size) {
                        val base = safe.substringBeforeLast('.', safe)
                        val ext = safe.substringAfterLast('.', "")
                        target = File(dir, if (ext.isBlank()) "$base-$n" else "$base-$n.$ext"); n++
                    }
                    if (!target.exists() || target.length() == 0L) {
                        app.contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().use { input.copyTo(it, 1024 * 1024) }
                        } ?: error("stream non leggibile")
                    }
                    SharedFile(Uri.fromFile(target), safe, target.length())
                }.onFailure {
                    AppLog.error("Trasferimento file", "Condivisione non copiata: ${it.message}")
                }.getOrNull()
            }
            if (copied.isNotEmpty()) {
                pending.value = (pending.value + copied)
                    .distinctBy { it.uri.toString() + "|" + it.name + "|" + it.size }
                AppLog.info("Trasferimento file", "Ricevuti da Condividi: ${copied.size} file")
            }
        }
    }

    fun consume(): List<SharedFile> {
        val files = pending.value
        pending.value = emptyList()
        return files
    }

    @Suppress("DEPRECATION")
    private fun Intent.streamUri(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else getParcelableExtra(Intent.EXTRA_STREAM) as? Uri

    @Suppress("DEPRECATION")
    private fun Intent.streamUris(): List<Uri> =
        if (Build.VERSION.SDK_INT >= 33) {
            getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            (getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
        }
}

/** Selezione file fuori dalla UI: cambiare categoria non la perde. */
object FileTransferSelection {
    val files = MutableStateFlow<List<SharedFile>>(emptyList())
    fun add(newFiles: List<SharedFile>) {
        files.value = (files.value + newFiles)
            .distinctBy { it.uri.toString() + "|" + it.name + "|" + it.size }
    }
    fun remove(file: SharedFile) { files.value = files.value - file }
    fun clear() { files.value = emptyList() }
}

private fun describeWithSize(ctx: Context, uri: Uri, nameOverride: String? = null): SharedFile {
    val described = LocalTransfer.describe(ctx, uri)
    val size = if (described.size > 0) described.size else runCatching {
        ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
    }.getOrDefault(0L).coerceAtLeast(0L)
    return SharedFile(uri, nameOverride ?: described.name, size)
}

private fun expandTree(ctx: Context, treeUri: Uri): List<SharedFile> {
    val rootId = DocumentsContract.getTreeDocumentId(treeUri)
    val result = mutableListOf<SharedFile>()
    fun queryChildren(parentId: String): List<Triple<String, String, String>> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val rows = mutableListOf<Triple<String, String, String>>()
        ctx.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ), null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                rows += Triple(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(),
                    cursor.getString(2).orEmpty())
            }
        }
        return rows
    }
    fun walk(parentId: String, prefix: String, depth: Int) {
        if (depth > 24 || result.size >= 20000) return
        queryChildren(parentId).sortedBy { it.second.lowercase() }.forEach { (id, name, mime) ->
            val safeName = File(name).name.ifBlank { "file" }
            val relative = if (prefix.isBlank()) safeName else "$prefix/$safeName"
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walk(id, relative, depth + 1)
            } else {
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                result += describeWithSize(ctx, uri, relative)
            }
        }
    }
    // Nome cartella radice dal documento tree.
    val rootName = runCatching {
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        ctx.contentResolver.query(rootUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()?.let { File(it).name }?.ifBlank { null } ?: "Cartella"
    walk(rootId, rootName, 0)
    return result
}

/** Limite reale del Photo Picker: su alcuni telefoni (vivo Android 17) è
 * inferiore ai 500 richiesti e PickMultipleVisualMedia lancia
 * IllegalArgumentException già in createIntent. Mai superare il limite. */
private fun visualMediaSystemLimit(): Int =
    if (Build.VERSION.SDK_INT >= 33) {
        runCatching { MediaStore.getPickImagesMaxLimit() }.getOrDefault(100)
    } else {
        // Prima di Android 13 il limite MediaStore non esiste: AndroidX usa
        // il selettore di sistema/backport senza questo controllo.
        500
    }

private fun visualMediaMaxItems(desired: Int = 500): Int =
    desired.coerceAtMost(visualMediaSystemLimit()).coerceAtLeast(1)

@Composable
private fun FileQrCard(title: String, content: String, hint: String) {
    val bitmap = remember(content) {
        runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 640, 640)
            Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888).apply {
                for (x in 0 until 640) for (y in 0 until 640) {
                    setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK
                        else android.graphics.Color.WHITE)
                }
            }
        }.getOrNull()
    }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            bitmap?.let { Image(it.asImageBitmap(), title, Modifier.size(220.dp)) }
            Text(hint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Pulsante categoria responsive: icona sopra, testo sempre su una riga.
 * Padding ridotto e dimensione compensata per font di sistema grande. */
@Composable
private fun CategoryActionButton(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val fontSize = when {
        label.length > 14 -> 11.sp
        fontScale > 1.3f -> 11.sp
        fontScale > 1.15f -> 12.sp
        else -> 13.sp
    }
    SuiteOutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 68.dp),
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, label, Modifier.size(22.dp))
            Text(label, fontSize = fontSize, maxLines = 1, softWrap = false)
        }
    }
}

private fun wifiPeerStatusLabel(peer: WifiP2pDevice): String = when (peer.status) {
    WifiP2pDevice.CONNECTED -> "Connesso"
    WifiP2pDevice.INVITED -> "Invito inviato…"
    WifiP2pDevice.FAILED -> "Connessione fallita, riprova"
    WifiP2pDevice.UNAVAILABLE -> "Non disponibile"
    else -> "Disponibile"
}

@Composable
fun FileTransferSection(
    onMessage: (String) -> Unit,
    roleState: androidx.compose.runtime.MutableState<String>,
    cableContent: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var role by roleState
    var busyPicking by remember { mutableStateOf(false) }
    var pickerError by remember { mutableStateOf<String?>(null) }
    var showApps by remember { mutableStateOf(false) }
    var waitingDirect by remember { mutableStateOf(false) }
    var autoStartedUrl by remember { mutableStateOf<String?>(null) }
    val selected by FileTransferSelection.files.collectAsState()
    val inbox by FileTransferInbox.pending.collectAsState()
    val transferUrl by LocalTransfer.url.collectAsState()
    val running by LocalTransfer.running.collectAsState()
    val progress by LocalTransfer.progress.collectAsState()
    val progressLabel by LocalTransfer.progressLabel.collectAsState()
    val linkStatus by LocalTransfer.linkStatus.collectAsState()
    val transferLog by LocalTransfer.log.collectAsState()
    val foundPhones by LanDiscovery.found.collectAsState()
    val searching by LanDiscovery.searching.collectAsState()
    val suppressed by LanDiscovery.suppressed.collectAsState()
    val wifiPeers by WifiDirect.peers.collectAsState()
    val wifiStatus by WifiDirect.status.collectAsState()
    val wifiGroup by WifiDirect.groupInfo.collectAsState()
    val hotspotStatus by LocalHotspot.status.collectAsState()
    val tvActive by TvBoxServer.active.collectAsState()
    val tvUrl by TvBoxServer.url.collectAsState()
    val tvStatus by TvBoxServer.status.collectAsState()
    val tvProgress by TvBoxServer.progress.collectAsState()
    val tvProgressLabel by TvBoxServer.progressLabel.collectAsState()
    val busy = running || LocalTransfer.sessionOpen

    LaunchedEffect(inbox) {
        if (inbox.isNotEmpty()) {
            FileTransferSelection.add(FileTransferInbox.consume())
            role = "invia"
            onMessage("File ricevuti da Condividi: pronti nella selezione")
        }
    }
    LaunchedEffect(role, busy) {
        if (role == "ricevi" && !busy) LanDiscovery.listen(reason = "Trasferimento file · Ricevi")
        if (busy) LanDiscovery.stopListen("trasferimento file attivo o sessione collegata")
    }
    // Ricezione Wi-Fi Direct automatica: chi attende (es. TV Box) scarica da solo
    // appena il mittente collegato si annuncia, senza dover inquadrare il QR.
    LaunchedEffect(foundPhones, waitingDirect, role) {
        if (role == "ricevi" && waitingDirect && !LocalTransfer.sessionOpen) {
            val phone = foundPhones.firstOrNull { it.url != autoStartedUrl }
            if (phone != null) {
                autoStartedUrl = phone.url
                waitingDirect = false
                LanDiscovery.markConnected(phone)
                onMessage("Mittente rilevato (${phone.name}): ricezione automatica in corso…")
                LocalTransfer.downloadInApp(ctx, phone.url, useWifiDirect = true)
            }
        }
    }
    LaunchedEffect(hotspotStatus, wifiGroup) {
        if (LocalHotspot.ssid != null || WifiDirect.groupFormed) {
            LocalTransfer.refreshAddressForHotspot()
            TvBoxServer.refreshUrl()
        }
    }

    fun addUris(uris: List<Uri>, persist: Boolean = true) {
        if (uris.isEmpty()) return
        busyPicking = true
        scope.launch {
            val files = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        if (persist) runCatching {
                            ctx.contentResolver.takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        describeWithSize(ctx, uri)
                    }.getOrNull()
                }
            }
            FileTransferSelection.add(files)
            busyPicking = false
            onMessage(if (files.isEmpty()) "Nessun file leggibile selezionato"
                else "Aggiunti ${files.size} file alla selezione")
        }
    }

    val documentsPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { addUris(it) }
    val apkPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { addUris(it) }
    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(visualMediaMaxItems(500))) { addUris(it, persist = false) }
    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { addUris(it) }
    fun pickerFailed(label: String, error: Throwable) {
        val message = "Impossibile aprire il selettore $label: ${error.message ?: error.javaClass.simpleName}"
        pickerError = message
        AppLog.error("Trasferimento file", message)
        onMessage(message)
    }
    fun safePickerLaunch(label: String, launch: () -> Unit) {
        runCatching(launch)
            .onSuccess { pickerError = null }
            .onFailure { pickerFailed(label, it) }
    }
    fun launchVisualMedia(label: String, image: Boolean) {
        val mime = if (image) "image/*" else "video/*"
        fun documentsFallback(reason: String) {
            AppLog.info("Trasferimento file", "$label: fallback documenti ($reason)")
            safePickerLaunch(label) { documentsPicker.launch(arrayOf(mime)) }
        }
        val limit = visualMediaSystemLimit()
        if (limit < 20) {
            // Limite Photo Picker troppo basso: documenti consente selezione
            // multipla senza quel tetto e mantiene filtro Foto/Video.
            documentsFallback("limite Photo Picker $limit")
            return
        }
        runCatching {
            mediaPicker.launch(PickVisualMediaRequest(
                if (image) ActivityResultContracts.PickVisualMedia.ImageOnly
                else ActivityResultContracts.PickVisualMedia.VideoOnly))
        }.onSuccess {
            pickerError = null
            AppLog.info("Trasferimento file",
                "$label: Photo Picker max ${visualMediaMaxItems(500)} (limite sistema $limit)")
        }.onFailure { error ->
            AppLog.error("Trasferimento file",
                "$label: Photo Picker non avviato (${error.message}); provo documenti")
            documentsFallback(error.message ?: error.javaClass.simpleName)
        }
    }
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()) { treeUri ->
            if (treeUri != null) {
                busyPicking = true
                scope.launch {
                    val files = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.takePersistableUriPermission(
                                treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            expandTree(ctx, treeUri)
                        }.onFailure {
                            AppLog.error("Trasferimento file", "Cartella non letta: ${it.message}")
                        }.getOrDefault(emptyList())
                    }
                    FileTransferSelection.add(files)
                    busyPicking = false
                    onMessage(if (files.isEmpty()) "Cartella vuota o non leggibile"
                        else "Cartella aggiunta: ${files.size} file, struttura conservata")
                }
            }
        }
    val nearbyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) onMessage("Permesso dispositivi Wi-Fi vicini negato: hotspot e Wi-Fi Direct non possono partire")
        }
    fun nearbyOk(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        val ok = ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED
        if (!ok) nearbyPermission.launch(permission)
        return ok
    }
    fun sendFiles(): List<SharedFile> = selected.map { file ->
        when {
            // Gruppi split: prefisso Applicazioni/ così il ricevente li
            // riconosce e li installa in un'unica sessione con checklist.
            file.name.contains('/') && file.name.substringAfterLast('/')
                .let { it == "manifest.json" || it.lowercase().endsWith(".apk") } &&
                !file.name.startsWith("Applicazioni/") ->
                file.copy(name = "Applicazioni/${file.name}")
            file.name.startsWith("Trasferimento file/") -> file
            else -> file.copy(name = "Trasferimento file/${file.name}")
        }
    }
    fun prepareSend(): Boolean {
        if (selected.isEmpty()) { onMessage("Scegli almeno un file da inviare"); return false }
        val address = LocalTransfer.startSend(ctx, sendFiles())
        if (address == null) {
            onMessage("Nessuna rete locale rilevata: usa hotspot temporaneo o Wi-Fi Direct")
            return false
        }
        return true
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Trasferimento file", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold)
                Text("Solo i file che scegli tu, senza passaggio completo: file, cartelle, " +
                    "foto, video, audio, documenti e APK. Stessa Wi-Fi, hotspot temporaneo, " +
                    "Wi-Fi Direct o cavo USB. Ripresa automatica e verifica finale della " +
                    "dimensione; i file arrivano in Download/GuidedDebloat/Trasferimento file.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (role == "invia") {
                        SuiteButton(onClick = { role = "invia" }, Modifier.weight(1f)) {
                            Icon(Icons.Filled.Upload, "Invia"); Spacer(Modifier.width(6.dp)); Text("Invia", maxLines = 1, softWrap = false)
                        }
                        SuiteOutlinedButton(onClick = { role = "ricevi" }, Modifier.weight(1f)) {
                            Icon(Icons.Filled.Download, "Ricevi"); Spacer(Modifier.width(6.dp)); Text("Ricevi", maxLines = 1, softWrap = false)
                        }
                    } else {
                        SuiteOutlinedButton(onClick = { role = "invia" }, Modifier.weight(1f)) {
                            Icon(Icons.Filled.Upload, "Invia"); Spacer(Modifier.width(6.dp)); Text("Invia", maxLines = 1, softWrap = false)
                        }
                        SuiteButton(onClick = { role = "ricevi" }, Modifier.weight(1f)) {
                            Icon(Icons.Filled.Download, "Ricevi"); Spacer(Modifier.width(6.dp)); Text("Ricevi", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        if (role == "invia") {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1 · Scegli cosa inviare", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    pickerError?.let { error ->
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Row(Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(error, Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall)
                                SuiteTextButton(onClick = { pickerError = null }) { Text("Chiudi") }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryActionButton("File", Icons.Filled.Description,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            safePickerLaunch("File") { documentsPicker.launch(arrayOf("*/*")) }
                        }
                        CategoryActionButton("Cartella", Icons.Filled.Folder,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            safePickerLaunch("Cartella") { folderPicker.launch(null) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryActionButton("Foto", Icons.Filled.Image,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            launchVisualMedia("Foto", image = true)
                        }
                        CategoryActionButton("Video", Icons.Filled.Movie,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            launchVisualMedia("Video", image = false)
                        }
                        CategoryActionButton("Audio", Icons.Filled.MusicNote,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            safePickerLaunch("Audio") { audioPicker.launch(arrayOf("audio/*")) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryActionButton("File APK", Icons.Filled.Apps,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            safePickerLaunch("File APK") { apkPicker.launch(arrayOf("application/vnd.android.package-archive")) }
                        }
                        CategoryActionButton("App installate", Icons.Filled.Apps,
                            Modifier.weight(1f), enabled = !busyPicking) {
                            showApps = true
                        }
                    }
                    Text("Da qualsiasi altra app: Condividi → «Trasferisci file con GuidedDebloat» " +
                        "e i file compaiono qui già selezionati.",
                        style = MaterialTheme.typography.bodySmall)
                    if (busyPicking) Text("Lettura selezione in corso…")
                    Text("${selected.size} file · " +
                        LocalTransfer.formatSize(selected.sumOf { it.size }),
                        fontWeight = FontWeight.Bold)
                    selected.take(30).forEach { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(file.name, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2)
                                Text(LocalTransfer.formatSize(file.size),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            SuiteIconButton(onClick = { FileTransferSelection.remove(file) }) {
                                Icon(Icons.Filled.Delete, "Rimuovi ${file.name}")
                            }
                        }
                    }
                    if (selected.size > 30) {
                        Text("…e altri ${selected.size - 30} file",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (selected.isNotEmpty()) {
                        SuiteOutlinedButton(onClick = { FileTransferSelection.clear() },
                            Modifier.fillMaxWidth()) { Text("Svuota selezione", maxLines = 1, softWrap = false) }
                    }
                }
            }

            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2 · Collega l'altro telefono", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    SuiteButton(onClick = {
                        if (prepareSend()) onMessage(
                            "Pronto sulla stessa Wi-Fi: sull'altro telefono apri Trasferimento file → Ricevi, oppure inquadra il QR")
                    }, Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) {
                        Text("Invia sulla stessa rete Wi-Fi", maxLines = 1, softWrap = false)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryActionButton("Hotspot temporaneo", Icons.Filled.WifiTethering,
                            Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                            if (nearbyOk() && prepareSend()) {
                                LocalHotspot.start(ctx)
                                onMessage("Hotspot temporaneo in avvio: sul ricevente inquadra QR 1, poi QR 2")
                            }
                        }
                        CategoryActionButton("Wi-Fi Direct", Icons.Filled.Wifi,
                            Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                            if (nearbyOk() && prepareSend()) {
                                WifiDirect.init(ctx); WifiDirect.createGroup(WifiBand.AUTO)
                                onMessage("Gruppo Wi-Fi Direct in creazione: sul ricevente inquadra il QR o collegati al gruppo")
                            }
                        }
                    }
                    Text("Con hotspot/Wi-Fi Direct il QR si aggiorna da solo appena il " +
                        "collegamento è pronto. Il trasferimento parte appena l'altro " +
                        "telefono si collega, con progresso su entrambi.",
                        style = MaterialTheme.typography.bodySmall)
                    SuiteOutlinedButton(onClick = {
                        if (nearbyOk()) {
                            WifiDirect.init(ctx); WifiDirect.discover()
                            onMessage("Ricerca dispositivi Wi-Fi Direct: sul TV Box/telefono ricevente apri Trasferimento file → Ricevi → Attendi invio Wi-Fi Direct")
                        }
                    }, Modifier.fillMaxWidth()) {
                        Text("Cerca dispositivi Wi-Fi Direct", maxLines = 1, softWrap = false)
                    }
                    if (wifiPeers.isEmpty()) {
                        Text("Nessun dispositivo in lista: tocca Cerca dispositivi Wi-Fi Direct " +
                            "con Wi-Fi acceso su entrambi. Il ricevente (TV Box incluso) deve " +
                            "avere GuidedDebloat in Trasferimento file → Ricevi; senza app usa il QR/browser.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    wifiPeers.forEach { peer ->
                        SuiteButton(onClick = {
                            if (selected.isEmpty()) {
                                onMessage("Scegli prima almeno un file da inviare")
                            } else if (nearbyOk() && prepareSend()) {
                                WifiDirect.init(ctx)
                                WifiDirect.connect(peer, WifiBand.AUTO, asSender = true)
                                onMessage("Connessione a ${peer.deviceName}: accetta l'invito sul ricevente, l'invio parte da solo appena collegato")
                            }
                        }, Modifier.fillMaxWidth(), enabled = peer.status != WifiP2pDevice.UNAVAILABLE) {
                            Text("Invia a ${peer.deviceName} · ${wifiPeerStatusLabel(peer)}",
                                maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("📺 Invia a TV Box senza app", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    Text("Se il TV Box non ha GuidedDebloat e il Wi-Fi Direct non lo trova: " +
                        "avvia la pagina qui, poi sul TV Box apri il browser e digita " +
                        "l'indirizzo breve mostrato sotto. Troverai grandi pulsanti per " +
                        "scaricare ogni file o tutto in un unico ZIP, con ripresa se il " +
                        "download si interrompe. Codice valido 30 minuti.",
                        style = MaterialTheme.typography.bodySmall)
                    SuiteButton(onClick = {
                        if (selected.isEmpty()) onMessage("Scegli prima almeno un file da inviare al TV Box")
                        else {
                            val address = TvBoxServer.start(ctx, selected, "GuidedDebloat")
                            onMessage(if (address != null)
                                "Pagina TV Box attiva: sul TV Box apri il browser e digita $address"
                                else TvBoxServer.status.value ?: "Server TV Box non avviato: controlla la Wi-Fi")
                        }
                    }, Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) {
                        Text("Avvia pagina TV Box · stessa Wi-Fi", maxLines = 1, softWrap = false)
                    }
                    Text("Se TV Box e telefono non sono sulla stessa rete, crea la rete dal telefono " +
                        "e collega il TV Box a mano dalle sue impostazioni Wi-Fi:",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryActionButton("Hotspot per TV Box", Icons.Filled.WifiTethering,
                            Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                            if (selected.isEmpty()) onMessage("Scegli prima almeno un file da inviare al TV Box")
                            else if (nearbyOk()) {
                                TvBoxServer.start(ctx, selected, "GuidedDebloat")
                                LocalHotspot.start(ctx)
                                onMessage("Hotspot in avvio: collega il TV Box alla rete mostrata sotto, poi apri l'indirizzo nel suo browser")
                            }
                        }
                        CategoryActionButton("Gruppo Wi-Fi Direct", Icons.Filled.Wifi,
                            Modifier.weight(1f), enabled = selected.isNotEmpty()) {
                            if (selected.isEmpty()) onMessage("Scegli prima almeno un file da inviare al TV Box")
                            else if (nearbyOk()) {
                                TvBoxServer.start(ctx, selected, "GuidedDebloat")
                                WifiDirect.init(ctx); WifiDirect.createGroup(WifiBand.AUTO)
                                onMessage("Gruppo Wi-Fi Direct in creazione: collega il TV Box alla rete DIRECT mostrata sotto, poi apri l'indirizzo nel suo browser")
                            }
                        }
                    }
                    val tvSsid = LocalHotspot.ssid ?: WifiDirect.groupSsid
                    val tvPass = LocalHotspot.passphrase ?: WifiDirect.groupPassphrase
                    if (tvActive && !tvSsid.isNullOrBlank()) {
                        Text("1 · Sul TV Box, impostazioni Wi-Fi, collegati a:", fontWeight = FontWeight.Bold)
                        Text("Rete: $tvSsid", style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold)
                        if (!tvPass.isNullOrBlank()) {
                            Text("Password: $tvPass", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold)
                        }
                        Text("2 · Poi apri il browser del TV Box e digita l'indirizzo qui sotto " +
                            "(è l'indirizzo gateway di questa rete).",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (tvActive) {
                        tvUrl?.let { address ->
                            Text("Indirizzo da digitare nel browser del TV Box:",
                                fontWeight = FontWeight.Bold)
                            Text(address, style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold)
                            FileQrCard("QR pagina TV Box", address,
                                "Se il TV Box o un altro telefono ha la fotocamera, inquadra per aprire la pagina.")
                        }
                        if (tvProgress > 0f) {
                            LinearProgressIndicator(progress = { tvProgress.coerceIn(0f, 1f) },
                                Modifier.fillMaxWidth().height(10.dp))
                        }
                        tvProgressLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        SuiteOutlinedButton(onClick = { TvBoxServer.stop(); onMessage("Pagina TV Box fermata") },
                            Modifier.fillMaxWidth()) {
                            Text("Ferma pagina TV Box", maxLines = 1, softWrap = false)
                        }
                    }
                    tvStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("Se il TV Box non ha un browser, serve un file manager che apra " +
                        "indirizzi HTTP/rete locale (o installare prima browser/file manager " +
                        "dallo store o da chiavetta USB): senza nessuno strumento che parli " +
                        "HTTP il file non può arrivare. FTP non è attivo in questa modalità.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            cableContent()
        } else {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ricevi file", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    Text("Sull'altro telefono: Trasferimento file → Invia. Qui accetta il " +
                        "telefono rilevato, inquadra il QR, oppure collegati via Wi-Fi Direct.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteButton(onClick = {
                            val options = GmsBarcodeScannerOptions.Builder()
                                .setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
                            GmsBarcodeScanning.getClient(ctx, options).startScan()
                                .addOnSuccessListener { barcode ->
                                    val value = barcode.rawValue.orEmpty()
                                    when {
                                        value.startsWith("WIFI:") -> {
                                            fun unesc(v: String) = v.replace("\\;", ";")
                                                .replace("\\,", ",").replace("\\:", ":")
                                                .replace("\\\\", "\\")
                                            val ssid = Regex("S:((?:\\\\.|[^;])+)")
                                                .find(value)?.groupValues?.get(1)?.let { unesc(it) }
                                            val pass = Regex("P:((?:\\\\.|[^;])+)")
                                                .find(value)?.groupValues?.get(1)?.let { unesc(it) }
                                            val sec = Regex("T:([^;]*)")
                                                .find(value)?.groupValues?.get(1) ?: "WPA"
                                            if (ssid != null && pass != null) {
                                                onMessage("QR hotspot letto: collegamento a $ssid, poi inquadra il QR 2")
                                                LocalTransfer.joinHotspot(ctx, ssid, pass, sec)
                                            } else onMessage("QR hotspot non valido")
                                        }
                                        value.startsWith("http") -> {
                                            onMessage("QR letto: collegamento e ricezione automatica…")
                                            LocalTransfer.downloadInApp(ctx, value,
                                                useWifiDirect = value.contains("ssid="))
                                        }
                                        else -> onMessage("QR non riconosciuto per il trasferimento")
                                    }
                                }
                                .addOnFailureListener {
                                    onMessage("Scansione QR fallita: ${it.message}")
                                }
                        }, Modifier.weight(1f), enabled = !busy) {
                            Icon(Icons.Filled.QrCodeScanner, "Inquadra QR")
                            Spacer(Modifier.width(4.dp)); Text("Inquadra QR", maxLines = 1, softWrap = false)
                        }
                        SuiteOutlinedButton(onClick = {
                            LanDiscovery.clearSuppression("ricerca manuale file")
                            LanDiscovery.listen(reason = "ricerca manuale file")
                        }, Modifier.weight(1f), enabled = !searching && !busy) {
                            Text(if (searching) "Ricerca…" else "Cerca telefoni", maxLines = 1, softWrap = false)
                        }
                    }
                    foundPhones.filter { phone ->
                        phone.identityKeys.none { it in suppressed }
                    }.forEach { phone ->
                        SuiteOutlinedButton(onClick = {
                            LanDiscovery.markConnected(phone)
                            LocalTransfer.downloadInApp(ctx, phone.url, useWifiDirect = false)
                        }, Modifier.fillMaxWidth(), enabled = !busy) {
                            Text("📱 ${phone.name} · ricevi i file")
                        }
                    }
                    SuiteButton(onClick = {
                        if (nearbyOk()) {
                            waitingDirect = true; autoStartedUrl = null
                            WifiDirect.init(ctx); WifiDirect.discover()
                            LanDiscovery.clearSuppression("attesa invio Wi-Fi Direct")
                            LanDiscovery.listen(seconds = 180, reason = "attesa invio Wi-Fi Direct", restart = true)
                            onMessage("In attesa Wi-Fi Direct: dal mittente cerca questo dispositivo e tocca Invia; accetta l'invito qui, la ricezione parte da sola")
                        }
                    }, Modifier.fillMaxWidth(), enabled = !busy) {
                        Text(if (waitingDirect) "In attesa di invio Wi-Fi Direct…" else "Attendi invio Wi-Fi Direct",
                            maxLines = 1, softWrap = false)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteOutlinedButton(onClick = {
                            if (nearbyOk()) { WifiDirect.init(ctx); WifiDirect.discover() }
                        }, Modifier.weight(1f)) { Text("Cerca Wi-Fi Direct", maxLines = 1, softWrap = false) }
                        SuiteOutlinedButton(onClick = {
                            val address = LocalTransfer.startReceive(ctx)
                            onMessage(if (address != null)
                                "Ricezione pronta: l'altro telefono può inquadrare il QR qui sotto o caricare dal browser"
                                else "Nessuna rete locale: collega i telefoni alla stessa Wi-Fi o usa hotspot/Wi-Fi Direct dal mittente")
                        }, Modifier.weight(1f)) { Text("Ricevi via QR/browser", maxLines = 1, softWrap = false) }
                    }
                    wifiPeers.forEach { peer ->
                        SuiteOutlinedButton(onClick = {
                            waitingDirect = true; autoStartedUrl = null
                            LanDiscovery.listen(seconds = 180, reason = "collegamento Wi-Fi Direct ricevente", restart = true)
                            WifiDirect.connect(peer, WifiBand.AUTO)
                        }, Modifier.fillMaxWidth(), enabled = peer.status != WifiP2pDevice.UNAVAILABLE) {
                            Text("Collegati a ${peer.deviceName} · ${wifiPeerStatusLabel(peer)}",
                                maxLines = 1, softWrap = false)
                        }
                    }
                    Text("Con «Attendi invio Wi-Fi Direct» la ricezione parte da sola appena " +
                        "il mittente si collega (accetta l'invito di sistema). In alternativa, " +
                        "dopo il collegamento Wi-Fi Direct inquadra il QR del mittente " +
                        "per avviare la ricezione. I file arrivano in " +
                        "Download/GuidedDebloat/Trasferimento file, cartelle incluse.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            cableContent()
        }

        val ssid = LocalHotspot.ssid
        val pass = LocalHotspot.passphrase
        if (role == "invia" && !ssid.isNullOrBlank() && !pass.isNullOrBlank()) {
            val qrType = when (LocalHotspot.security) {
                "wpa3" -> "SAE"; "open" -> "nopass"; else -> "WPA"
            }
            FileQrCard("QR 1 · Hotspot temporaneo", "WIFI:T:$qrType;S:$ssid;P:$pass;;",
                "Sul ricevente: Trasferimento file → Ricevi → Inquadra QR. Poi inquadra il QR 2.")
        }
        transferUrl?.let { address ->
            FileQrCard(
                if (role == "invia") "QR 2 · Trasferimento file" else "QR · Ricezione file",
                address,
                "Inquadra per collegarti: il trasferimento parte da solo, con ripresa e verifica.")
        }
        linkStatus?.let { Text(it, fontWeight = FontWeight.Bold) }
        hotspotStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        wifiStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        wifiGroup?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (running || progress > 0f) {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (role == "invia") "Avanzamento invio file" else "Avanzamento ricezione file",
                        fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) },
                        Modifier.fillMaxWidth().height(10.dp))
                    progressLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteOutlinedButton(onClick = { LocalTransfer.cancelDownload(true) },
                            Modifier.weight(1f)) { Text("Interrompi", maxLines = 1, softWrap = false) }
                        SuiteOutlinedButton(onClick = { LocalTransfer.restartDownload(ctx) },
                            Modifier.weight(1f)) { Text("Riprendi/Riavvia", maxLines = 1, softWrap = false) }
                    }
                    Text("Se il collegamento cade, la ripresa riparte dal byte raggiunto " +
                        "e la dimensione finale viene verificata prima di dire «completato».",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SuiteOutlinedButton(onClick = {
            LocalTransfer.cancelDownload(true); TvBoxServer.stop()
            WifiDirect.disconnect(); WifiDirect.unregister(ctx); LocalHotspot.stop()
            onMessage("Connessione file chiusa")
        }, Modifier.fillMaxWidth()) { Text("Chiudi connessione Wi-Fi Direct / hotspot", maxLines = 1, softWrap = false) }
        transferLog.takeLast(6).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (showApps) {
        val apps = remember { runCatching { MigrationHelper.userApps(ctx) }.getOrDefault(emptyList()) }
        var chosen by remember { mutableStateOf(setOf<String>()) }
        AlertDialog(
            onDismissRequest = { showApps = false },
            title = { Text("App installate da inviare (${chosen.size})") },
            text = {
                LazyColumn(Modifier.height(420.dp)) {
                    items(apps, key = { it.packageName }) { app: InstalledAppInfo ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Checkbox(app.packageName in chosen, {
                                chosen = if (app.packageName in chosen) chosen - app.packageName
                                    else chosen + app.packageName
                            })
                            Column(Modifier.weight(1f)) {
                                Text(app.label, fontWeight = FontWeight.Bold)
                                Text("${app.packageName} · ${LocalTransfer.formatSize(app.size)}" +
                                    if (app.splitApk) " · base + split completi" else "",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                SuiteTextButton(onClick = {
                    val chosenApps = apps.filter { it.packageName in chosen }
                    showApps = false
                    if (chosenApps.isEmpty()) onMessage("Nessuna app selezionata")
                    else scope.launch {
                        val files = withContext(Dispatchers.IO) {
                            MigrationHelper.appFiles(ctx, chosenApps)
                        }
                        FileTransferSelection.add(files)
                        onMessage("Aggiunte ${chosenApps.size} app (APK base + split se presenti)")
                    }
                }) { Text("Aggiungi alla selezione") }
            },
            dismissButton = { SuiteTextButton(onClick = { showApps = false }) { Text("Annulla") } },
        )
    }
}
