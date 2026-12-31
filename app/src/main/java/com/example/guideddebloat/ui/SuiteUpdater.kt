package com.example.guideddebloat.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Aggiornamenti OTA suite (originale, condiviso tra le app).
 * Controllo SOLO su azione dell'utente. Download verificato con
 * SHA-256 + package + versionCode maggiore + certificato di firma
 * uguale all'app installata. Installazione sempre con conferma
 * Android: nessuna installazione silenziosa, nessun downgrade,
 * nessun fallback silenzioso (errori dichiarati in UI).
 */
data class SuiteUpdateSource(val label: String, val manifestUrl: String, val token: String = "")

data class SuiteUpdateManifest(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val changelog: String,
    val sizeBytes: Long,
    val available: Boolean,
)

fun parseSuiteUpdateManifest(json: String): SuiteUpdateManifest {
    val o = JSONObject(json)
    val m = SuiteUpdateManifest(
        packageName = o.optString("package").trim(),
        versionCode = o.optLong("versionCode", -1),
        versionName = o.optString("versionName").trim(),
        apkUrl = o.optString("apkUrl").trim(),
        sha256 = o.optString("sha256").trim().lowercase(),
        changelog = o.optString("changelog").trim(),
        sizeBytes = o.optLong("sizeBytes", 0),
        available = o.optBoolean("available", true),
    )
    require(m.packageName.isNotBlank()) { "manifest senza package" }
    if (m.available) {
        require(m.versionCode > 0) { "manifest senza versionCode valido" }
        require(m.versionName.isNotBlank()) { "manifest senza versionName" }
        require(m.apkUrl.isNotBlank()) { "manifest senza apkUrl" }
        require(m.sha256.matches(Regex("[0-9a-f]{64}"))) { "manifest senza SHA-256 valido" }
    }
    return m
}

/** Errore dichiarato oppure null se il candidato è accettabile. */
fun suiteUpdateCandidateError(
    installedPackage: String,
    installedVersionCode: Long,
    manifest: SuiteUpdateManifest,
    apkPackage: String?,
    apkVersionCode: Long,
    sha256Ok: Boolean,
    signatureOk: Boolean,
): String? = when {
    !manifest.available -> "Aggiornamento non ancora pubblicato sul canale."
    manifest.packageName != installedPackage ->
        "Manifest per un'altra app (${manifest.packageName}), rifiutato."
    manifest.versionCode <= installedVersionCode ->
        "Nessun aggiornamento: canale v${manifest.versionName} non più nuovo dell'installato."
    apkPackage != installedPackage -> "APK scaricato per un'altra app ($apkPackage), rifiutato."
    apkVersionCode != manifest.versionCode ->
        "APK versionCode $apkVersionCode diverso dal manifest ${manifest.versionCode}, rifiutato."
    apkVersionCode <= installedVersionCode -> "Downgrade rifiutato."
    !sha256Ok -> "SHA-256 non corrispondente: file scartato."
    !signatureOk -> "Firma diversa dall'app installata: file scartato."
    else -> null
}

private fun installedInfo(ctx: Context, pkg: String): PackageInfo? = runCatching {
    if (Build.VERSION.SDK_INT >= 33) {
        ctx.packageManager.getPackageInfo(
            pkg, PackageManager.PackageInfoFlags.of(
                PackageManager.GET_SIGNING_CERTIFICATES.toLong()
            )
        )
    } else {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
    }
}.getOrNull()

private fun certDigests(info: PackageInfo?): Set<String> {
    val signers = info?.signingInfo?.apkContentsSigners ?: return emptySet()
    return signers.map {
        MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
            .joinToString("") { b -> "%02x".format(b) }
    }.toSet()
}

private fun isWifi(ctx: Context): Boolean = runCatching {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
}.getOrDefault(false)

private fun openConn(url: String, token: String): HttpURLConnection {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15000
    c.readTimeout = 60000
    c.instanceFollowRedirects = true
    c.setRequestProperty("User-Agent", "SuiteLibera-Updater")
    if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
    return c
}

private suspend fun fetchManifest(
    sources: List<SuiteUpdateSource>,
): Pair<SuiteUpdateManifest, SuiteUpdateSource> = withContext(Dispatchers.IO) {
    val errors = mutableListOf<String>()
    for (s in sources) {
        try {
            val c = openConn(s.manifestUrl, s.token)
            val code = c.responseCode
            if (code !in 200..299) error("HTTP $code")
            val text = c.inputStream.bufferedReader().use { it.readText() }
            return@withContext parseSuiteUpdateManifest(text) to s
        } catch (e: Exception) {
            errors += "${s.label}: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    error("Canale aggiornamenti non raggiungibile. " + errors.joinToString(" · "))
}

private fun resolveApkUrl(manifestUrl: String, apkUrl: String): String =
    if (apkUrl.startsWith("http://") || apkUrl.startsWith("https://")) apkUrl
    else URL(URL(manifestUrl), apkUrl).toString()

private suspend fun downloadAndVerify(
    ctx: Context,
    targetPackage: String,
    manifest: SuiteUpdateManifest,
    source: SuiteUpdateSource,
    onProgress: (Float) -> Unit,
): File = withContext(Dispatchers.IO) {
    val installed = installedInfo(ctx, targetPackage)
        ?: error("App $targetPackage non installata: installala prima dal QR/pacchetto.")
    val installedCode = installed.longVersionCode
    suiteUpdateCandidateError(
        targetPackage, installedCode, manifest,
        targetPackage, manifest.versionCode, true, true,
    )?.let { error(it) }
    val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
    val out = File(dir, "$targetPackage-${manifest.versionCode}.apk")
    val tmp = File(dir, out.name + ".part")
    val url = resolveApkUrl(source.manifestUrl, manifest.apkUrl)
    // Token solo verso lo stesso host del manifest privato.
    val token = if (URL(url).host == URL(source.manifestUrl).host) source.token else ""
    val c = openConn(url, token)
    if (c.responseCode !in 200..299) error("Download APK: HTTP ${c.responseCode}")
    val total = if (manifest.sizeBytes > 0) manifest.sizeBytes else c.contentLengthLong
    val digest = MessageDigest.getInstance("SHA-256")
    var done = 0L
    c.inputStream.use { input ->
        tmp.outputStream().use { output ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
                digest.update(buf, 0, n)
                done += n
                if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
            }
        }
    }
    val sha = digest.digest().joinToString("") { "%02x".format(it) }
    val archive = if (Build.VERSION.SDK_INT >= 33) {
        ctx.packageManager.getPackageArchiveInfo(
            tmp.absolutePath,
            PackageManager.PackageInfoFlags.of(
                PackageManager.GET_SIGNING_CERTIFICATES.toLong()
            ),
        )
    } else {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageArchiveInfo(
            tmp.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES,
        )
    }
    val signatureOk = certDigests(installed).isNotEmpty() &&
        certDigests(installed) == certDigests(archive)
    val err = suiteUpdateCandidateError(
        targetPackage, installedCode, manifest,
        archive?.packageName, archive?.longVersionCode ?: -1,
        sha == manifest.sha256, signatureOk,
    )
    if (err != null) {
        tmp.delete()
        error(err)
    }
    if (out.exists()) out.delete()
    check(tmp.renameTo(out)) { "Impossibile preparare l'APK verificato." }
    out
}

private fun launchInstall(ctx: Context, apk: File, onMessage: (String) -> Unit) {
    if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
        onMessage("Consenti a questa app di installare aggiornamenti, poi ripremi Installa.")
        runCatching {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { onMessage("Apri Impostazioni > App > Installa app sconosciute.") }
        return
    }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { ctx.startActivity(intent) }
        .onFailure { onMessage("Installer Android non avviabile: ${it.message}") }
}

@Composable
fun SuiteUpdateCard(onMessage: (String) -> Unit) {
    SuiteUpdateCardFor(
        appName = "GuidedDebloat",
        targetPackage = LocalContext.current.packageName,
        sourcesProvider = { suiteUpdateSources(it) },
        channelNote = "Canale pubblico GitHub Releases. Il manifest indica solo asset realmente pubblicati.",
        onMessage = onMessage,
    )
}

@Composable
fun SuiteUpdateCardFor(
    appName: String,
    targetPackage: String,
    sourcesProvider: (Context) -> List<SuiteUpdateSource>,
    channelNote: String,
    onMessage: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember(targetPackage) { installedInfo(ctx, targetPackage) }
    var status by remember(targetPackage) {
        mutableStateOf(
            if (installed == null) "Non installata su questo telefono."
            else "Installata: v${installed.versionName} (versionCode ${installed.longVersionCode})."
        )
    }
    var manifest by remember(targetPackage) { mutableStateOf<SuiteUpdateManifest?>(null) }
    var source by remember(targetPackage) { mutableStateOf<SuiteUpdateSource?>(null) }
    var busy by remember(targetPackage) { mutableStateOf(false) }
    var progress by remember(targetPackage) { mutableStateOf<Float?>(null) }
    var downloaded by remember(targetPackage) { mutableStateOf<File?>(null) }
    var confirmMobile by remember(targetPackage) { mutableStateOf(false) }

    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Aggiornamenti · $appName", style = MaterialTheme.typography.titleLarge)
            Text(status, style = MaterialTheme.typography.bodyMedium)
            Text(channelNote, style = MaterialTheme.typography.bodySmall)
            manifest?.let { m ->
                if (m.available && installed != null && m.versionCode > installed.longVersionCode) {
                    Text(
                        "Disponibile: v${m.versionName}" +
                            if (m.sizeBytes > 0) " · ${m.sizeBytes / 1024 / 1024} MB" else "",
                        fontWeight = FontWeight.Bold,
                    )
                    if (m.changelog.isNotBlank()) Text(m.changelog)
                }
            }
            progress?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth()) }
            if (downloaded == null) {
                SuiteOutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true; confirmMobile = false
                        status = "Controllo aggiornamenti…"
                        scope.launch {
                            runCatching {
                                val sources = sourcesProvider(ctx)
                                check(sources.isNotEmpty()) {
                                    "Canale non configurato: configura prima il server di casa."
                                }
                                fetchManifest(sources)
                            }.onSuccess { (m, s) ->
                                manifest = m; source = s
                                status = when {
                                    installed == null ->
                                        "Canale: v${m.versionName}. App non installata."
                                    !m.available ->
                                        "Aggiornamento non ancora pubblicato: ${m.changelog}"
                                    m.packageName != targetPackage ->
                                        "Manifest per un'altra app, rifiutato."
                                    m.versionCode > installed.longVersionCode ->
                                        "Aggiornamento disponibile da ${s.label}."
                                    else ->
                                        "Sei aggiornato (canale v${m.versionName}). " +
                                            "Se hai appena pubblicato una Release, " +
                                            "il manifest va aggiornato dopo l'asset."
                                }
                            }.onFailure {
                                status = "Controllo fallito: ${it.message}"
                                onMessage(status)
                            }
                            busy = false
                        }
                    },
                ) { Text("Controlla aggiornamenti", maxLines = 1, softWrap = false) }
            }
            val m = manifest
            val s = source
            if (m != null && s != null && installed != null &&
                m.available && m.versionCode > installed.longVersionCode &&
                m.packageName == targetPackage && downloaded == null
            ) {
                SuiteButton(
                    enabled = !busy,
                    onClick = {
                        if (!isWifi(ctx) && !confirmMobile) {
                            confirmMobile = true
                            status = "Non sei in Wi-Fi: il download può consumare dati " +
                                "mobili. Premi di nuovo per scaricare comunque."
                            return@SuiteButton
                        }
                        busy = true; progress = 0f
                        status = "Download e verifica SHA-256/firma…"
                        scope.launch {
                            runCatching {
                                downloadAndVerify(ctx, targetPackage, m, s) { p ->
                                    progress = p
                                }
                            }.onSuccess { file ->
                                downloaded = file
                                status = "APK verificato (SHA-256, package e firma). " +
                                    "Premi Installa: Android chiederà conferma."
                            }.onFailure {
                                status = "Download/verifica falliti: ${it.message}"
                                onMessage(status)
                            }
                            progress = null; busy = false
                        }
                    },
                ) {
                    Text(
                        if (confirmMobile) "Scarica comunque" else "Scarica aggiornamento",
                        maxLines = 1, softWrap = false,
                    )
                }
            }
            downloaded?.let { file ->
                SuiteButton(onClick = { launchInstall(ctx, file, onMessage) }) {
                    Text("Installa aggiornamento", maxLines = 1, softWrap = false)
                }
            }
            Text(
                "Nessun controllo automatico e nessuna installazione silenziosa: " +
                    "scarichi e confermi tu. Dati e impostazioni restano, " +
                    "perché package e firma devono coincidere.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
fun suiteUpdateSources(ctx: Context): List<SuiteUpdateSource> = listOf(
    SuiteUpdateSource("GitHub GuidedDebloat",
        "https://raw.githubusercontent.com/davamph-dotcom/GuidedDebloat/main/update.json"),
)
