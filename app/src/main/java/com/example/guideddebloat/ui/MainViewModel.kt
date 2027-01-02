package com.example.guideddebloat.ui

import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.guideddebloat.data.*
import com.example.guideddebloat.shizuku.ExecResult
import com.example.guideddebloat.shizuku.ShizukuManager
import com.example.guideddebloat.ui.theme.AppPalette
import com.example.guideddebloat.ui.theme.BackgroundStyle
import com.example.guideddebloat.ui.theme.ThemeMode
import com.example.guideddebloat.vpn.AdBlockFilters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val ID_RE = Regex("^[A-Za-z0-9_.]+$") // evita qualsiasi injection nella shell

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = PackageRepository(app)
    private val store = HistoryStore(app)
    private val translator = DescriptionTranslator(app)
    private val prefs = app.getSharedPreferences("cfg", 0)

    val device = DeviceInfo(Build.MANUFACTURER, Build.BRAND, Build.MODEL)

    var dbUrl by mutableStateOf(prefs.getString("url", DEFAULT_DB_URL) ?: DEFAULT_DB_URL)
    var dbSize by mutableStateOf(0)
    var packages by mutableStateOf(listOf<InstalledPkg>())
    var scanStats by mutableStateOf(ScanStats())
    var searchQuery by mutableStateOf("")
    var selected by mutableStateOf(setOf<String>())
    var catFilter by mutableStateOf<Category?>(null)
    var safetyFilter by mutableStateOf<Safety?>(null)
    var disableOnly by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var crashLog by mutableStateOf(com.example.guideddebloat.CrashLog.pending(app))
    fun dismissCrashLog() {
        com.example.guideddebloat.CrashLog.clear(getApplication()); crashLog = null
    }
    var scanning by mutableStateOf(false); private set
    var scanProgress by mutableFloatStateOf(0f); private set
    private var scanJob: Job? = null
    var running by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    val logs = mutableStateListOf<String>()
    var history by mutableStateOf(store.all())
    var translateDescriptions by mutableStateOf(prefs.getBoolean("translate_it", true))
        private set
    var translatedDescriptions by mutableStateOf(mapOf<String, String>())
        private set
    var palette by mutableStateOf(
        runCatching { AppPalette.valueOf(prefs.getString("palette", AppPalette.DYNAMIC.name) ?: AppPalette.DYNAMIC.name) }
            .getOrDefault(AppPalette.DYNAMIC)
    )
        private set
    // Aspetto suite (v7.1): migrazione dalle vecchie preferenze senza
    // azzerarle. "glass"=true (default storico) -> Cerchi vetro,
    // "glass"=false -> Minimale Pixel; palette e animated_bg restano
    // sulle stesse chiavi. Le nuove chiavi vengono scritte solo quando
    // l'utente cambia qualcosa in Aspetto.
    var background by mutableStateOf(
        runCatching { BackgroundStyle.valueOf(prefs.getString("bg_style", "") ?: "") }
            .getOrElse { if (prefs.getBoolean("glass", true)) BackgroundStyle.CERCHI else BackgroundStyle.MINIMALE }
    )
        private set
    var themeMode by mutableStateOf(
        runCatching { ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.SISTEMA.name) ?: ThemeMode.SISTEMA.name) }
            .getOrDefault(ThemeMode.SISTEMA)
    )
        private set
    var glassIntensity by mutableStateOf(prefs.getFloat("glass_intensity", 0.85f).coerceIn(0f, 1f))
        private set
    /** Compatibilità col resto della UI: vetro attivo se lo sfondo non è Minimale. */
    val glassMode: Boolean get() = background != BackgroundStyle.MINIMALE
    var animatedBackground by mutableStateOf(prefs.getBoolean("animated_bg", true))
        private set
    // SuiteMotion: chiavi motion_enabled/motion_style sulle stesse prefs
    // "cfg", default animazioni ON + Fluido (taratura approvata AppStyler
    // v1.0.2 / CasaLibera v2.0.2). Nessuna preferenza esistente toccata.
    var motionEnabled by mutableStateOf(
        prefs.getBoolean(SuiteMotionPrefs.KEY_ENABLED, true))
        private set
    var motionStyle by mutableStateOf(
        SuiteMotionPrefs.styleFromName(prefs.getString(SuiteMotionPrefs.KEY_STYLE, null)))
        private set
    var allowShoppingAds by mutableStateOf(AdBlockFilters.allowShoppingAds(app)); private set
    var blockDoubleClick by mutableStateOf(AdBlockFilters.blockDoubleClick(app)); private set
    var blockTracking by mutableStateOf(AdBlockFilters.blockTracking(app)); private set
    var customBlockedDomains by mutableStateOf(AdBlockFilters.customBlocked(app).sorted()); private set
    var customAllowedDomains by mutableStateOf(AdBlockFilters.customAllowed(app).sorted()); private set
    var translating by mutableStateOf(false)
        private set
    var translationProgress by mutableFloatStateOf(0f)
        private set

    init { scan() }

    fun visible(): List<InstalledPkg> {
        val q = searchQuery.trim().lowercase()
        val filtered = packages.filter {
            (catFilter == null ||
                if (catFilter == Category.ADWARE) it.adware.hasSignal
                else it.entry.category == catFilter) &&
                (safetyFilter == null || it.entry.safety == safetyFilter) &&
                (q.isBlank() || q in it.label.lowercase() || q in it.entry.id.lowercase() ||
                    q in it.entry.brand.lowercase() || q in it.entry.description.lowercase() ||
                    q in it.adware.level.label.lowercase() ||
                    it.adware.sdkNames.any { s -> q in s.lowercase() } ||
                    it.adware.reasons.any { r -> q in r.lowercase() })
        }
        return if (catFilter == Category.ADWARE)
            filtered.sortedWith(compareByDescending<InstalledPkg> { it.adware.score }.thenBy { it.label.lowercase() })
        else filtered
    }

    /**
     * Lista della sezione Pubblicità / Adware (v7.9.0): stesse app e
     * stessa ricerca di Scansione, filtrate sui segnali adware e in
     * ordine di rischio, senza toccare il filtro categoria di App.
     */
    fun visibleAdware(): List<InstalledPkg> {
        val q = searchQuery.trim().lowercase()
        return packages.filter {
            it.adware.hasSignal &&
                (safetyFilter == null || it.entry.safety == safetyFilter) &&
                (q.isBlank() || q in it.label.lowercase() || q in it.entry.id.lowercase() ||
                    q in it.entry.brand.lowercase() || q in it.entry.description.lowercase() ||
                    q in it.adware.level.label.lowercase() ||
                    it.adware.sdkNames.any { sdk -> q in sdk.lowercase() } ||
                    it.adware.reasons.any { r -> q in r.lowercase() })
        }.sortedWith(
            compareByDescending<InstalledPkg> { it.adware.score }
                .thenBy { it.label.lowercase() })
    }

    fun countFor(category: Category): Int =
        if (category == Category.ADWARE) packages.count { it.adware.hasSignal }
        else packages.count { it.entry.category == category }
    fun countFor(safety: Safety): Int = packages.count { it.entry.safety == safety }

    fun updatePalette(value: AppPalette) {
        palette = value; prefs.edit().putString("palette", value.name).apply()
    }
    fun updateBackground(value: BackgroundStyle) {
        background = value
        // Mantiene anche la vecchia chiave "glass" coerente (downgrade sicuro).
        prefs.edit().putString("bg_style", value.name)
            .putBoolean("glass", value != BackgroundStyle.MINIMALE).apply()
        com.example.guideddebloat.AppLog.info("Aspetto", "Sfondo: ${value.label}")
    }
    fun updateThemeMode(value: ThemeMode) {
        themeMode = value; prefs.edit().putString("theme_mode", value.name).apply()
        com.example.guideddebloat.AppLog.info("Aspetto", "Tema: ${value.label}")
    }
    fun updateGlassIntensity(value: Float) {
        glassIntensity = value.coerceIn(0f, 1f)
        prefs.edit().putFloat("glass_intensity", glassIntensity).apply()
    }
    fun updateAnimatedBackground(enabled: Boolean) {
        animatedBackground = enabled; prefs.edit().putBoolean("animated_bg", enabled).apply()
    }
    fun updateMotionEnabled(enabled: Boolean) {
        motionEnabled = enabled
        prefs.edit().putBoolean(SuiteMotionPrefs.KEY_ENABLED, enabled).apply()
        com.example.guideddebloat.AppLog.info("Aspetto", "Animazioni interfaccia: $enabled")
    }
    fun updateMotionStyle(style: MotionStyle) {
        motionStyle = style
        prefs.edit().putString(SuiteMotionPrefs.KEY_STYLE, style.name).apply()
        com.example.guideddebloat.AppLog.info("Aspetto", "Stile animazioni: ${style.label}")
    }
    fun adviceFor(pkg: InstalledPkg): PackageAdvice = PackageAdvisor.analyze(pkg, device.brand)
    fun smartSelect() {
        // Mai selezione automatica: app installate da Davide, probabile
        // adware, app disattivate o suite. Solo preinstallate consigliate.
        val chosen = visible().filter {
            adviceFor(it).verdict == AdviceVerdict.RECOMMENDED && it.isPreinstalled &&
                it.enabled && it.adware.level != AdwareLevel.PROBABLE && !it.adware.suiteWhitelisted
        }
        selected = chosen.map { it.entry.id }.toSet()
        message = "Selezione intelligente: ${chosen.size} pacchetti consigliati, esclusi quelli delicati o incerti"
    }
    fun updateAllowShoppingAds(v: Boolean) { allowShoppingAds = v; AdBlockFilters.setAllowShoppingAds(getApplication(), v) }
    fun updateBlockDoubleClick(v: Boolean) { blockDoubleClick = v; AdBlockFilters.setBlockDoubleClick(getApplication(), v) }
    fun updateBlockTracking(v: Boolean) { blockTracking = v; AdBlockFilters.setBlockTracking(getApplication(), v) }
    fun addCustomBlockedDomain(raw: String) {
        val d = AdBlockFilters.normalize(raw); if (d.isBlank() || '.' !in d) { message = "Dominio non valido"; return }
        AdBlockFilters.addCustomBlocked(getApplication(), d)
        customBlockedDomains = AdBlockFilters.customBlocked(getApplication()).sorted(); message = "Filtro aggiunto: blocca $d"
    }
    fun addCustomAllowedDomain(raw: String) {
        val d = AdBlockFilters.normalize(raw); if (d.isBlank() || '.' !in d) { message = "Dominio non valido"; return }
        AdBlockFilters.addCustomAllowed(getApplication(), d)
        customAllowedDomains = AdBlockFilters.customAllowed(getApplication()).sorted(); message = "Eccezione aggiunta: consenti $d"
    }
    fun removeCustomBlockedDomain(d: String) {
        AdBlockFilters.removeCustomBlocked(getApplication(), d)
        customBlockedDomains = AdBlockFilters.customBlocked(getApplication()).sorted()
    }
    fun removeCustomAllowedDomain(d: String) {
        AdBlockFilters.removeCustomAllowed(getApplication(), d)
        customAllowedDomains = AdBlockFilters.customAllowed(getApplication()).sorted()
    }
    var downloadingShizuku by mutableStateOf(false); private set
    fun downloadShizukuFromGitHub() {
        if (downloadingShizuku) return
        downloadingShizuku = true; message = "Cerco l'ultima versione di Shizuku su GitHub…"
        viewModelScope.launch {
            runCatching {
                val apkUrl = withContext(Dispatchers.IO) {
                    val client = OkHttpClient()
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/RikkaApps/Shizuku/releases/latest")
                        .header("Accept", "application/vnd.github+json").build()
                    client.newCall(req).execute().use { resp ->
                        check(resp.isSuccessful) { "GitHub HTTP ${resp.code}" }
                        val json = JSONObject(resp.body!!.string())
                        val assets = json.getJSONArray("assets")
                        var found: String? = null
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            if (a.optString("name").endsWith(".apk")) { found = a.optString("browser_download_url"); break }
                        }
                        found ?: error("APK non trovato nell'ultima release")
                    }
                }
                val ctx = getApplication<Application>()
                val dm = ctx.getSystemService(android.app.DownloadManager::class.java)
                val request = android.app.DownloadManager.Request(android.net.Uri.parse(apkUrl))
                    .setTitle("Shizuku")
                    .setDescription("Download APK ufficiale da GitHub")
                    .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, "Shizuku.apk")
                    .setMimeType("application/vnd.android.package-archive")
                dm.enqueue(request)
                message = "Download Shizuku avviato: a fine download tocca la notifica per installarlo"
            }.onFailure { message = "Download Shizuku fallito: ${it.message}" }
            downloadingShizuku = false
        }
    }
    fun toggle(id: String) { selected = if (id in selected) selected - id else selected + id }
    fun selectVisible(fromAdware: Boolean = false) {
        val eligible = (if (fromAdware) visibleAdware() else visible()).filter {
            it.isPreinstalled && it.enabled && it.adware.level != AdwareLevel.PROBABLE
        }
        selected = selected + eligible.map { it.entry.id }
        message = "Selezionate ${eligible.size} preinstallate visibili; app installate da te e probabile adware vanno scelte una per una"
    }
    fun clearSelection() { selected = emptySet() }

    fun cancelScan() { scanJob?.cancel(); scanning = false; message = "Scansione annullata" }

    fun scan() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
        scanning = true; scanProgress = 0f
        runCatching {
            val entries = repo.load()
            dbSize = entries.size
            val result = repo.scan(entries) { done, total ->
                scanProgress = if (total > 0) done.toFloat() / total else 0f
            }
            packages = result.packages
            scanStats = result.stats
            selected = selected.intersect(packages.map { it.entry.id }.toSet())
            com.example.guideddebloat.AppLog.info(
                "Scansione",
                "installate=${result.stats.totalInstalled} db=${entries.size} " +
                    "corrispondenzeDB=${result.stats.databaseMatches} mostrati=${packages.size} " +
                    "giochi=${result.stats.games} (preinstallati=${result.stats.preinstalledGames}, " +
                    "utente=${result.stats.userGames}, fuoriDB=${result.stats.gamesOutsideDatabase}, " +
                    "disattivati=${result.stats.disabledGames}) " +
                    "adware: probabile=${result.stats.adwareProbable} " +
                    "pubblicità=${result.stats.adwareAds} daControllare=${result.stats.adwareCheck} " +
                    "giochiConSegnali=${result.stats.adwareGames} " +
                    "(criteri: SDK ads noti, overlay/accessibilità/notifiche/admin, " +
                    "installa-pacchetti, origine installazione, app nascosta)",
            )
            // Confronto di visibilità: se Shizuku è pronto, pm list packages
            // deve vedere un numero simile a PackageManager (QUERY_ALL_PACKAGES
            // è dichiarato). Serve a diagnosticare eventuali filtri OEM.
            if (ShizukuManager.refresh() == ShizukuManager.State.READY) {
                val r = ShizukuManager.exec("pm list packages")
                if (r.code == 0) {
                    val count = r.out.lineSequence().count { it.startsWith("package:") }
                    scanStats = scanStats.copy(shizukuPackages = count)
                    com.example.guideddebloat.AppLog.info(
                        "Scansione",
                        "pm list packages via Shizuku=$count, PackageManager=${result.stats.totalInstalled}",
                    )
                }
            }
            if (translateDescriptions) translateVisibleDescriptions()
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            message = "Errore scansione: ${it.message}"
            com.example.guideddebloat.AppLog.error("Scansione", "Errore: ${it.message}")
        }
        scanning = false
        }
    }

    fun updateTranslateDescriptions(enabled: Boolean) {
        translateDescriptions = enabled
        prefs.edit().putBoolean("translate_it", enabled).apply()
        if (enabled) viewModelScope.launch { translateVisibleDescriptions() }
    }

    fun descriptionFor(entry: PkgEntry): String =
        if (translateDescriptions) translatedDescriptions[entry.id] ?: entry.description else entry.description

    private suspend fun translateVisibleDescriptions() {
        if (translating || packages.isEmpty()) return
        translating = true; translationProgress = 0f
        try {
            val targets = packages.filter { it.entry.description.isNotBlank() }
            val result = translatedDescriptions.toMutableMap()
            targets.forEachIndexed { index, pkg ->
                val original = pkg.entry.description
                result[pkg.entry.id] = translator.cached(original) ?: runCatching { translator.translate(original) }.getOrDefault(original)
                translatedDescriptions = result.toMap()
                translationProgress = if (targets.isEmpty()) 1f else (index + 1f) / targets.size
            }
        } catch (e: Exception) {
            message = "Traduzione non disponibile: ${e.message}"
        } finally {
            translating = false
        }
    }

    fun updateDb() = viewModelScope.launch {
        prefs.edit().putString("url", dbUrl).apply()
        message = "Aggiornamento in corso…"
        repo.update(dbUrl)
            .onSuccess { message = "Database aggiornato: $it pacchetti"; scan() }
            .onFailure { message = "Aggiornamento fallito: ${it.message}" }
    }

    fun runBatch() {
        val targets = packages.filter { it.entry.id in selected }
        if (targets.isEmpty() || running) return
        running = true; progress = 0f; logs.clear()
        viewModelScope.launch {
            val mode = if (disableOnly) "disable" else "remove"
            var ok = 0
            targets.forEachIndexed { i, p ->
                val id = p.entry.id
                val r = if (!ID_RE.matches(id)) ExecResult(-1, "", "ID non valido")
                else ShizukuManager.exec(
                    if (disableOnly) "pm disable-user --user 0 $id" else "pm uninstall -k --user 0 $id"
                )
                val success = r.code == 0 && (r.out.contains("Success") || r.out.contains("new state"))
                if (success) {
                    ok++
                    store.add(HistoryItem(id, p.label, mode, System.currentTimeMillis(), false))
                    logs += "[${i + 1}/${targets.size}] ✔ $id"
                } else {
                    logs += "[${i + 1}/${targets.size}] ✖ $id — ${r.text.ifBlank { "codice ${r.code}" }}"
                }
                progress = (i + 1f) / targets.size
            }
            logs += "Completato: $ok/${targets.size} riusciti"
            history = store.all(); selected = emptySet(); running = false
            scan()
        }
    }

    fun restore(item: HistoryItem) = viewModelScope.launch {
        if (!ID_RE.matches(item.id)) return@launch
        val cmd = if (item.mode == "disable") "pm enable ${item.id}"
        else "cmd package install-existing --user 0 ${item.id}"
        val r = ShizukuManager.exec(cmd)
        val ok = r.code == 0 && (r.out.contains("installed for user") || r.out.contains("new state") || r.out.contains("Success"))
        if (ok) { store.markRestored(item.id); history = store.all(); scan(); message = "Ripristinato: ${item.label}" }
        else message = "Ripristino fallito: ${r.text.ifBlank { "codice ${r.code}" }}"
    }
}
