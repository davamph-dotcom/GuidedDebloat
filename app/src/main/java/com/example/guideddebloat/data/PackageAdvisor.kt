package com.example.guideddebloat.data

enum class AdviceVerdict(val label: String) {
    RECOMMENDED("Consigliata"), EVALUATE("Valuta bene"), AVOID("Evita")
}

data class PackageAdvice(
    val verdict: AdviceVerdict,
    val confidence: Int, // 0..100, fiducia che la rimozione sia prudente
    val reasons: List<String>,
    val critical: Boolean,
)

/**
 * Analisi locale "intelligente" che incrocia la classificazione UAD-NG con
 * segnali di rischio nel nome pacchetto, nella descrizione e nella categoria.
 * Non sostituisce il giudizio dell'utente: serve a evitare selezioni di massa
 * di pacchetti Recommended che in realtà sono componenti delicati.
 */
object PackageAdvisor {
    private val criticalTokens = listOf(
        "systemui", "telephony", "telecom", "incallui", "dialer", "phone",
        "settings", "packageinstaller", "permissioncontroller", "provision",
        "gms", "gsf", "webview", "launcher", "inputmethod", "keyboard",
        "bluetooth", "wifi", "nfc", "biometric", "fingerprint", "faceunlock",
        "keyguard", "lockscreen", "framework", "core", "overlay", "rro",
        "vending", "updater", "ota", "recovery", "boot", "camera", "gallery",
        "documentsui", "externalstorage", "mediaprovider", "downloads",
        "contacts", "calendar", "clock", "alarm", "emergency", "safety",
        "location", "gps", "sensors", "power", "battery", "thermal",
    )
    private val riskyDescription = listOf(
        "do not remove", "do not uninstall", "required", "essential", "needed",
        "bootloop", "breaks", "will break", "dependency", "depends",
        "system functionality", "core functionality", "may cause", "crash",
        "force close", "not recommended", "keep it", "important",
    )
    private val safeDescription = listOf(
        "bloatware", "preinstalled game", "advertising", "ads", "telemetry",
        "tracking", "promotional", "partner", "trial", "demo", "shopping",
        "news feed", "recommendations", "analytics",
    )

    fun analyze(pkg: InstalledPkg, deviceBrand: String): PackageAdvice {
        val e = pkg.entry
        val id = e.id.lowercase()
        val desc = e.description.lowercase()
        var score = when (e.safety) {
            Safety.SAFE -> 88
            Safety.RECOMMENDED -> 72
            Safety.CAUTION -> 38
        }
        val reasons = mutableListOf<String>()
        if (e.inDatabase) {
            reasons += "Classificazione UAD-NG: ${e.safety.label}"
        } else if (pkg.isGame) {
            reasons += "Gioco rilevato sul telefono (${pkg.gameSignals.joinToString()}), assente dal database UAD-NG"
            if (pkg.isPreinstalled) {
                score = 86
                reasons += "Preinstallato: rimozione per l'utente corrente, ripristinabile dalla cronologia"
            } else {
                // Mai selezione automatica: può contenere progressi e dati.
                score = 55
                reasons += "Installato da te: rimozione possibile ma può perdere progressi/dati di gioco"
            }
        } else {
            reasons += "Assente dal database UAD-NG: prudenza"
        }

        val criticalHit = criticalTokens.firstOrNull { token ->
            id.split('.').any { part -> part == token || part.contains(token) }
        }
        val critical = criticalHit != null
        if (critical) {
            score -= 42
            reasons += "Il nome richiama un componente delicato ($criticalHit): rimozione rischiosa"
        }
        val riskyHit = riskyDescription.firstOrNull { it in desc }
        if (riskyHit != null) {
            score -= 28
            reasons += "La descrizione contiene un segnale di rischio: “$riskyHit”"
        }
        val safeHit = safeDescription.firstOrNull { it in desc }
        if (safeHit != null) {
            score += 10
            reasons += "La descrizione suggerisce bloatware/telemetria: “$safeHit”"
        }
        when (e.category) {
            Category.GAMES, Category.TELEMETRY, Category.INSTALLER, Category.META -> {
                score += 8; reasons += "Categoria generalmente superflua: ${e.category.label}"
            }
            Category.GOOGLE -> { score -= 8; reasons += "Componente Google: verificare dipendenze con altri servizi" }
            Category.CARRIER -> { score += 4; reasons += "App operatore: spesso rimovibile se non usi i suoi servizi" }
            else -> {}
        }
        if (e.brand.isNotBlank() && deviceBrand.isNotBlank() &&
            !e.brand.contains(deviceBrand, true) && !deviceBrand.contains(e.brand, true) &&
            e.brand.lowercase() !in listOf("google", "meta", "carriers", "carrier", "various", "preinstallata", "installata da te")
        ) {
            score -= 6
            reasons += "Voce associata a ${e.brand}, diversa dal brand del telefono ($deviceBrand)"
        }
        if (desc.isBlank()) {
            score -= 12
            reasons += "Nessuna descrizione disponibile: prudenza maggiore"
        }
        score = score.coerceIn(0, 98)
        val verdict = when {
            critical || score < 45 -> AdviceVerdict.AVOID
            score >= 78 -> AdviceVerdict.RECOMMENDED
            else -> AdviceVerdict.EVALUATE
        }
        return PackageAdvice(verdict, score, reasons, critical)
    }
}
