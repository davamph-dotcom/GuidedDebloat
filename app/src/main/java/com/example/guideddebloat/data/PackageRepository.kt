package com.example.guideddebloat.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

const val DEFAULT_DB_URL =
    "https://raw.githubusercontent.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation/main/resources/assets/uad_lists.json"

class PackageRepository(private val ctx: Context) {
    private val cache = File(ctx.filesDir, "packages_cache.json")
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    /** Cache aggiornata se valida, altrimenti fallback negli assets. */
    suspend fun load(): List<PkgEntry> = withContext(Dispatchers.IO) {
        val fromCache = runCatching { if (cache.exists()) parse(cache.readText()) else null }.getOrNull()
        if (!fromCache.isNullOrEmpty()) fromCache
        else parse(ctx.assets.open("packages.json").bufferedReader().use { it.readText() })
    }

    /** Scarica il JSON, lo valida e lo salva in cache. Ritorna il numero di pacchetti. */
    suspend fun update(url: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(url.startsWith("https://")) { "Sono ammessi solo URL https" }
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code}" }
                val body = r.body?.string().orEmpty()
                val parsed = parse(body)
                check(parsed.isNotEmpty()) { "JSON vuoto o schema non riconosciuto" }
                val tmp = File(cache.parentFile, "packages_cache.tmp")
                tmp.writeText(body)
                tmp.renameTo(cache)
                parsed.size
            }
        }
    }

    /**
     * Incrocia il DB con PackageManager e aggiunge i giochi realmente
     * installati anche se assenti dal database UAD-NG.
     *
     * Causa del bug "non trova i giochi": prima venivano mostrati solo i
     * pacchetti presenti nel DB e classificati GAMES dalla descrizione UAD.
     * Un gioco installato (utente o preinstallato OEM) assente dal DB, o con
     * descrizione senza la parola "game", non poteva mai comparire.
     * QUERY_ALL_PACKAGES è già dichiarato: la visibilità non era il problema.
     */
    suspend fun installed(entries: List<PkgEntry>): List<InstalledPkg> = scan(entries).packages

    @Suppress("DEPRECATION")
    suspend fun scan(
        entries: List<PkgEntry>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ScanResult = withContext(Dispatchers.Default) {
        val pm = ctx.packageManager
        val map = entries.associateBy { it.id }
        val apps = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(
                PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong())
            )
        } else {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        }.filter { (it.flags and ApplicationInfo.FLAG_INSTALLED) != 0 }

        val adwareScanner = AdwareScanner(ctx)
        var databaseMatches = 0
        var disabledGames = 0
        val out = mutableListOf<InstalledPkg>()

        for ((index, info) in apps.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (index % 10 == 0 || index == apps.lastIndex) onProgress(index + 1, apps.size)
            val label = runCatching { pm.getApplicationLabel(info).toString() }
                .getOrDefault(info.packageName)
            val signals = gameSignals(info, label)
            val isGame = signals.isNotEmpty()
            // Analisi pubblicità/adware su TUTTE le app installate (sistema e
            // utente), non solo database/giochi. Errori per-app non bloccano.
            val adware = runCatching { adwareScanner.assess(info, label, isGame) }
                .getOrDefault(AdwareAssessment())
            if (!info.enabled) {
                if (isGame) disabledGames++
                if (!adware.hasSignal) continue
                // App disattivata ma con segnali: mostrata solo in Pubblicità/Adware.
            }
            val preinstalled = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val dbEntry = map[info.packageName]
            when {
                dbEntry != null && info.enabled -> {
                    databaseMatches++
                    val entry = if (isGame && dbEntry.category != Category.GAMES)
                        dbEntry.copy(category = Category.GAMES) else dbEntry
                    out += InstalledPkg(
                        entry, label,
                        isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        isUpdatedSystem = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                        isGame = isGame || entry.category == Category.GAMES,
                        gameSignals = signals, adware = adware, enabled = info.enabled,
                    )
                }
                info.packageName == ctx.packageName -> Unit
                isGame && info.enabled -> {
                    val strong = signals.any { !it.startsWith("nome") }
                    if (!strong && pm.getLaunchIntentForPackage(info.packageName) == null && !adware.hasSignal) continue
                    out += InstalledPkg(
                        PkgEntry(
                            id = info.packageName,
                            brand = brandOf(info.packageName, "").takeIf { it != "Altro" }
                                ?: if (preinstalled) "Preinstallata" else "Installata da te",
                            category = Category.GAMES,
                            safety = if (preinstalled) Safety.RECOMMENDED else Safety.CAUTION,
                            description = if (preinstalled)
                                "Gioco preinstallato rilevato sul telefono, assente dal database. " +
                                    "Rimozione per l'utente corrente, ripristinabile dalla cronologia."
                            else
                                "Gioco installato da te rilevato sul telefono, assente dal database. " +
                                    "Valuta progressi e dati salvati prima di rimuoverlo.",
                            inDatabase = false,
                        ),
                        label,
                        isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        isUpdatedSystem = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                        isGame = true, gameSignals = signals, adware = adware, enabled = info.enabled,
                    )
                }
                adware.hasSignal -> {
                    out += InstalledPkg(
                        PkgEntry(
                            id = info.packageName,
                            brand = brandOf(info.packageName, "").takeIf { it != "Altro" }
                                ?: if (preinstalled) "Preinstallata" else "Installata da te",
                            category = Category.ADWARE,
                            safety = Safety.CAUTION,
                            description = "Rilevata dall'analisi locale pubblicità/adware, assente dal database. " +
                                "Controlla i motivi prima di decidere: un SDK pubblicitario da solo non è malware.",
                            inDatabase = false,
                        ),
                        label,
                        isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        isUpdatedSystem = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                        isGame = isGame, gameSignals = signals, adware = adware, enabled = info.enabled,
                    )
                }
            }
        }

        val sorted = out.distinctBy { it.entry.id }.sortedWith(
            compareBy<InstalledPkg> { it.entry.category.ordinal }
                .thenBy { it.entry.brand.lowercase() }
                .thenBy { it.label.lowercase() }
        )
        val games = sorted.filter { it.isGame || it.entry.category == Category.GAMES }
        val flagged = sorted.filter { it.adware.hasSignal }
        ScanResult(
            sorted,
            ScanStats(
                totalInstalled = apps.size,
                databaseMatches = databaseMatches,
                games = games.size,
                preinstalledGames = games.count { it.isPreinstalled },
                userGames = games.count { !it.isPreinstalled },
                gamesOutsideDatabase = games.count { !it.entry.inDatabase },
                disabledGames = disabledGames,
                adwareProbable = flagged.count { it.adware.level == AdwareLevel.PROBABLE },
                adwareAds = flagged.count { it.adware.level == AdwareLevel.ADS },
                adwareCheck = flagged.count { it.adware.level == AdwareLevel.CHECK },
                adwareGames = flagged.count { it.isGame },
            ),
        )
    }

    /**
     * Segnali che un'app installata è un gioco, dal più forte al più debole:
     * categoria dichiarata nel manifest (android:appCategory="game"),
     * flag storico FLAG_IS_GAME, metadati Play Games / giochi social,
     * e solo in ultimo nome pacchetto/etichetta inequivocabili.
     */
    @Suppress("DEPRECATION")
    private fun gameSignals(info: ApplicationInfo, label: String): List<String> {
        val signals = mutableListOf<String>()
        if (info.category == ApplicationInfo.CATEGORY_GAME) signals += "categoria Android: gioco"
        if ((info.flags and ApplicationInfo.FLAG_IS_GAME) != 0) signals += "flag Android: gioco"
        val meta = info.metaData
        if (meta != null) {
            if (meta.containsKey("com.google.android.gms.games.APP_ID") ||
                meta.containsKey("com.google.android.play.games.APP_ID"))
                signals += "metadati Play Games"
        }
        if (signals.isEmpty()) {
            val id = info.packageName.lowercase()
            val name = label.lowercase()
            val idTokens = id.split('.')
            val strongId = idTokens.any {
                it in setOf(
                    "game", "games", "gaming", "gamecenter", "solitaire", "sudoku",
                    "puzzle", "bubble", "candy", "casino", "slots", "racing",
                )
            } || id.contains("gamecenter") || id.contains(".games.")
            val strongLabel = Regex(
                "\\b(game|games|gioco|giochi|solitaire|solitario|sudoku|puzzle|casino|slot machine)\\b"
            ).containsMatchIn(name)
            // Escludi strumenti per giochi (registratori, booster, launcher
            // gaming) dal solo segnale debole: non sono giochi da rimuovere
            // come tali e restano visibili solo se presenti nel database.
            val toolLike = Regex("booster|recorder|registratore|launcher|overlay|optimizer|ottimizz")
                .containsMatchIn(name) || id.contains("booster")
            if ((strongId || strongLabel) && !toolLike) signals += "nome pacchetto/etichetta da gioco"
        }
        return signals
    }

    // ---------- parsing ----------
    fun parse(json: String): List<PkgEntry> {
        val t = json.trim()
        val out = mutableListOf<PkgEntry>()
        if (t.startsWith("[")) { // schema proprio: array di oggetti
            val a = JSONArray(t)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                out += PkgEntry(
                    id, o.optString("brand", "Altro"),
                    runCatching { Category.valueOf(o.optString("category").uppercase()) }.getOrDefault(Category.OTHER),
                    runCatching { Safety.valueOf(o.optString("safety").uppercase()) }.getOrDefault(Safety.CAUTION),
                    o.optString("description"),
                )
            }
        } else { // schema UAD-NG: { "pkg.id": { list, description, removal, ... } }
            val root = JSONObject(t)
            for (id in root.keys()) {
                val o = root.optJSONObject(id) ?: continue
                val list = o.optString("list")
                val desc = o.optString("description").replace("\n", " ").trim()
                val safety = when (o.optString("removal")) {
                    "Safe" -> Safety.SAFE
                    "Recommended" -> Safety.RECOMMENDED
                    else -> Safety.CAUTION // Advanced / Expert / Unsafe
                }
                out += PkgEntry(id, brandOf(id, list), categoryOf(id, list, desc), safety, desc)
            }
        }
        return out
    }

    private val brandPrefixes = listOf(
        "com.miui" to "Xiaomi", "com.xiaomi" to "Xiaomi", "com.mi." to "Xiaomi", "com.poco" to "Poco",
        "com.motorola" to "Motorola", "com.lenovo" to "Motorola", "com.google" to "Google",
        "com.facebook" to "Meta", "com.instagram" to "Meta", "com.oppo" to "Oppo", "com.coloros" to "Oppo",
        "com.heytap" to "Oppo", "com.realme" to "Realme", "com.vivo" to "Vivo", "com.bbk" to "Vivo",
        "com.samsung" to "Samsung", "com.sec." to "Samsung", "com.huawei" to "Huawei",
        "com.microsoft" to "Microsoft", "com.amazon" to "Amazon",
    )

    private fun brandOf(id: String, list: String): String =
        brandPrefixes.firstOrNull { id.startsWith(it.first) }?.second
            ?: if (list.equals("Carrier", true)) "Carriers" else "Altro"

    private fun categoryOf(id: String, list: String, desc: String): Category {
        val d = desc.lowercase()
        return when {
            list.equals("Carrier", true) -> Category.CARRIER
            Regex("\\b(games?|gaming|solitaire|sudoku|puzzle game|casino)\\b").containsMatchIn(d) ||
                Regex("\\.(game|games|gaming|gamecenter)(\\.|$)").containsMatchIn(id) -> Category.GAMES
            Regex("telemetr|analytics|tracking|usage data|logging|bug ?report|statistic").containsMatchIn(d) -> Category.TELEMETRY
            Regex("installer|app ?store|app market|\\bstore\\b|promoted|partner").containsMatchIn(d) -> Category.INSTALLER
            id.startsWith("com.facebook") || id.startsWith("com.instagram") -> Category.META
            id.startsWith("com.google") -> Category.GOOGLE
            list.equals("Oem", true) -> Category.OEM
            else -> Category.OTHER
        }
    }
}
