package com.example.guideddebloat.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.guideddebloat.AppLog
import com.example.guideddebloat.share.ShareAppManager
import com.example.guideddebloat.transfer.LocalTransfer
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Utility: invia GuidedDebloat a un telefono che non ce l'ha. */
@Composable
fun ShareAppCard(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var prepared by remember { mutableStateOf<ShareAppManager.Prepared?>(null) }
    var preparing by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val qrUrl by ShareAppManager.serverUrl.collectAsState()
    val qrStatus by ShareAppManager.serverStatus.collectAsState()
    val downloads by ShareAppManager.downloadCount.collectAsState()

    fun prepare() {
        preparing = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { ShareAppManager.prepare(ctx) } }
                .onSuccess { prepared = it }
                .onFailure {
                    AppLog.error("CondividiApp", "Preparazione APK fallita: ${it.message}")
                    vm.message = "Preparazione APK fallita: ${it.message}"
                }
            preparing = false
        }
    }
    LaunchedEffect(Unit) { prepare() }

    fun save() {
        val item = prepared ?: return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { ShareAppManager.saveToDownloads(ctx, item) } }
                .onSuccess { vm.message = "Salvato in $it" }
                .onFailure {
                    AppLog.error("CondividiApp", "Salvataggio Download fallito: ${it.message}")
                    vm.message = "Salvataggio fallito: ${it.message}"
                }
            busy = false
        }
    }
    val writePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) save() else vm.message = "Permesso di scrittura negato: impossibile salvare in Download"
    }

    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Condividi GuidedDebloat", style = MaterialTheme.typography.titleLarge)
            Text(
                "Invia l'APK installato su questo telefono a un telefono che non ha l'app: " +
                    "Quick Share, Bluetooth o Wi-Fi Direct dal menu di sistema quando disponibili, " +
                    "oppure QR sulla stessa Wi-Fi/hotspot temporaneo.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val item = prepared
            when {
                preparing -> Text("Preparazione APK base + split e verifica SHA-256…")
                item == null -> {
                    Text("APK non pronto.", color = MaterialTheme.colorScheme.error)
                    SuiteOutlinedButton(onClick = { prepare() }, Modifier.fillMaxWidth()) {
                        Text("Riprova preparazione")
                    }
                }
                else -> {
                    Text(
                        "GuidedDebloat v${item.versionName} · ${LocalTransfer.formatSize(item.totalApkSize)} · " +
                            if (item.hasSplits) "base + ${item.splitCount} split"
                            else "APK singolo, nessuno split",
                        fontWeight = FontWeight.Bold,
                    )
                    if (item.hasSplits) Text(
                        "Gli split vanno installati insieme: il menu Condividi li invia tutti; " +
                            "Download e QR forniscono uno ZIP con istruzioni e SHA256SUMS.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "SHA-256 pacchetto: ${item.packageSha256.take(16)}…${item.packageSha256.takeLast(8)}",
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    )
                    SuiteTextButton(onClick = {
                        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("SHA-256 GuidedDebloat", item.packageSha256))
                        vm.message = "SHA-256 copiato"
                    }) { Text("Copia SHA-256 completo") }

                    SuiteButton(
                        onClick = {
                            runCatching { ctx.startActivity(ShareAppManager.shareChooserIntent(ctx, item)) }
                                .onFailure { vm.message = "Nessuna app di condivisione disponibile: ${it.message}" }
                        },
                        Modifier.fillMaxWidth(), enabled = !busy,
                    ) { Text("Condividi APK") }
                    Text(
                        "Nel menu scegli Quick Share, Bluetooth, Wi-Fi Direct o un'altra app: " +
                            "le voci dipendono dal telefono ricevente e dalle app installate.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteOutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT < 29 &&
                                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                                    PackageManager.PERMISSION_GRANTED
                                ) writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                else save()
                            },
                            Modifier.weight(1f), enabled = !busy,
                        ) { Text(if (busy) "Salvataggio…" else "Salva in Download") }
                        SuiteOutlinedButton(
                            onClick = {
                                if (qrUrl != null) ShareAppManager.stopQrServer()
                                else scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) { ShareAppManager.startQrServer(ctx, item) }
                                    }.onFailure {
                                        AppLog.error("CondividiApp", "Avvio QR fallito: ${it.message}")
                                        vm.message = it.message ?: "Avvio QR fallito"
                                    }
                                }
                            },
                            Modifier.weight(1f),
                        ) { Text(if (qrUrl != null) "Ferma QR" else "Mostra QR locale") }
                    }
                    Text(
                        "QR: stessa Wi-Fi di casa/negozio, oppure crea prima l'hotspot temporaneo " +
                            "nella card Trasferimento qui sotto, collega l'altro telefono e poi mostra il QR. " +
                            "Il collegamento è temporaneo (10 minuti) e protetto da token.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    qrStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) }
                    if (qrUrl != null) {
                        val qrBitmap = remember(qrUrl) {
                            runCatching {
                                val matrix = QRCodeWriter().encode(qrUrl, BarcodeFormat.QR_CODE, 640, 640)
                                Bitmap.createBitmap(640, 640, Bitmap.Config.RGB_565).apply {
                                    for (x in 0 until 640) for (y in 0 until 640) {
                                        setPixel(
                                            x, y,
                                            if (matrix[x, y]) android.graphics.Color.BLACK
                                            else android.graphics.Color.WHITE,
                                        )
                                    }
                                }
                            }.getOrNull()
                        }
                        Column(
                            Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Sul telefono senza app: inquadra con la fotocamera, scarica e apri il file. " +
                                    "Consenti l'installazione da browser/Gestore file se Android lo chiede.",
                                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                            )
                            qrBitmap?.let { Image(it.asImageBitmap(), "QR installazione GuidedDebloat", Modifier.size(240.dp)) }
                            if (downloads > 0) Text("Download completati: $downloads", fontWeight = FontWeight.Bold)
                            SuiteOutlinedButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) { ShareAppManager.startQrServer(ctx, item) }
                                    }.onFailure { vm.message = it.message ?: "Aggiornamento QR fallito" }
                                }
                            }) { Text("Aggiorna indirizzo QR") }
                        }
                    }
                }
            }
        }
    }
}
