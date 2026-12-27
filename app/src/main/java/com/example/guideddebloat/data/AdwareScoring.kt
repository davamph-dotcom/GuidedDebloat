package com.example.guideddebloat.data

enum class AdwareLevel(val label: String) {
    NONE("Nessun segnale"),
    CHECK("Da controllare"),
    ADS("Contiene pubblicità"),
    PROBABLE("Probabile adware"),
}

data class AdwareSignals(
    val packageName: String,
    val label: String,
    val isPreinstalled: Boolean,
    val isGame: Boolean,
    val sdkNames: List<String> = emptyList(),
    val overlayDeclared: Boolean = false,
    val overlayEnabled: Boolean = false,
    val accessibilityDeclared: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val notificationListenerDeclared: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val deviceAdminDeclared: Boolean = false,
    val deviceAdminEnabled: Boolean = false,
    val installPackagesDeclared: Boolean = false,
    val installPackagesEnabled: Boolean = false,
    val queryAllPackages: Boolean = false,
    val bootCompleted: Boolean = false,
    val exactAlarm: Boolean = false,
    val batteryExempt: Boolean = false,
    val installer: String? = null,
    val hiddenFromLauncher: Boolean = false,
    val genericName: Boolean = false,
    val serviceCount: Int = 0,
    val suiteWhitelisted: Boolean = false,
)

data class AdwareAssessment(
    val level: AdwareLevel = AdwareLevel.NONE,
    val score: Int = 0,
    val reasons: List<String> = emptyList(),
    val sdkNames: List<String> = emptyList(),
    val installer: String? = null,
    val hiddenFromLauncher: Boolean = false,
    val overlay: Boolean = false,
    val accessibility: Boolean = false,
    val notificationListener: Boolean = false,
    val deviceAdmin: Boolean = false,
    val suiteWhitelisted: Boolean = false,
) {
    val hasSignal: Boolean get() = level != AdwareLevel.NONE
}

/**
 * Scoring locale e trasparente. Un SDK pubblicitario da solo NON significa
 * adware/malware: molti giochi legittimi mostrano pubblicità. "Probabile
 * adware" richiede punteggio alto E almeno due capacità forti combinate
 * (overlay, accessibilità, installazione pacchetti, admin, app nascosta,
 * sideload, listener notifiche attivo).
 */
object AdwareScoring {
    val suitePackages = setOf(
        "com.example.guideddebloat",
        "com.davide.allthewaytransfer",
        "com.davide.vocelibera",
        "com.davide.trascrivilibera",
        "com.davide.audiolibera",
        "com.davide.videolibera",
        "com.davide.karaokelibera",
        "com.davide.orarilibera",
        "com.davide.postalibera",
        "com.davide.fotolibera",
        "com.davide.casalibera",
    )

    private val knownStores = setOf(
        "com.android.vending", "com.google.android.feedback",
        "com.sec.android.app.samsungapps", "com.huawei.appmarket",
        "com.xiaomi.mipicks", "com.xiaomi.market", "com.oppo.market",
        "com.heytap.market", "com.bbk.appstore", "com.vivo.appstore",
        "com.amazon.venezia", "org.fdroid.fdroid", "com.aurora.store",
    )

    fun assess(s: AdwareSignals): AdwareAssessment {
        if (s.suiteWhitelisted || s.packageName in suitePackages) {
            return AdwareAssessment(
                reasons = listOf("App della suite di Davide: esclusa dall'analisi adware"),
                installer = s.installer, suiteWhitelisted = true,
            )
        }
        var score = 0
        var strong = 0
        val reasons = mutableListOf<String>()
        if (s.sdkNames.isNotEmpty()) {
            score += 25 + minOf(15, (s.sdkNames.size - 1) * 5)
            reasons += "SDK pubblicitario rilevato: ${s.sdkNames.joinToString()}"
        }
        if (s.overlayDeclared) { score += 15; strong++; reasons += "Può mostrare finestre sopra altre app (overlay)" }
        if (s.overlayEnabled) { score += 20; reasons += "Overlay attualmente consentito" }
        if (s.accessibilityDeclared) { score += 15; strong++; reasons += "Dichiara un servizio di accessibilità" }
        if (s.accessibilityEnabled) { score += 25; reasons += "Accessibilità attualmente attiva" }
        if (s.notificationListenerDeclared) { score += 10; reasons += "Dichiara accesso alle notifiche" }
        if (s.notificationListenerEnabled) { score += 15; strong++; reasons += "Accesso alle notifiche attualmente attivo" }
        if (s.deviceAdminDeclared) { score += 10; reasons += "Dichiara amministratore dispositivo" }
        if (s.deviceAdminEnabled) { score += 20; strong++; reasons += "Amministratore dispositivo attualmente attivo" }
        if (s.installPackagesDeclared) { score += 15; strong++; reasons += "Può chiedere di installare altre app" }
        if (s.installPackagesEnabled) { score += 10; reasons += "Installazione da questa app attualmente consentita" }
        if (s.queryAllPackages) { score += 8; reasons += "Può elencare tutte le app installate" }
        if (s.bootCompleted) { score += 5; reasons += "Si avvia all'accensione del telefono" }
        if (s.exactAlarm) { score += 5; reasons += "Può programmare sveglie/allarmi esatti" }
        if (s.batteryExempt) { score += 8; reasons += "Esente dall'ottimizzazione batteria (gira in background)" }
        val sideload = !s.isPreinstalled && (s.installer.isNullOrBlank() || s.installer !in knownStores)
        if (sideload) {
            score += 15; strong++
            reasons += if (s.installer.isNullOrBlank())
                "Origine di installazione sconosciuta (possibile sideload)"
            else "Installata da origine non-store: ${s.installer}"
        }
        if (s.hiddenFromLauncher && !s.isPreinstalled) {
            score += 15; strong++; reasons += "Nessuna icona nel launcher (app nascosta)"
        }
        if (s.genericName) { score += 8; reasons += "Nome generico o poco riconoscibile" }
        if (s.serviceCount >= 12) { score += 5; reasons += "Molti servizi in background dichiarati (${s.serviceCount})" }
        if (s.isGame && s.sdkNames.isNotEmpty())
            reasons += "È un gioco: la pubblicità nei giochi gratuiti è normale, non è di per sé adware"

        val level = when {
            score >= 65 && strong >= 2 -> AdwareLevel.PROBABLE
            s.sdkNames.isNotEmpty() -> AdwareLevel.ADS
            score >= 25 -> AdwareLevel.CHECK
            else -> AdwareLevel.NONE
        }
        return AdwareAssessment(
            level = level, score = score,
            reasons = if (level == AdwareLevel.NONE) emptyList() else reasons,
            sdkNames = s.sdkNames, installer = s.installer,
            hiddenFromLauncher = s.hiddenFromLauncher,
            overlay = s.overlayDeclared, accessibility = s.accessibilityDeclared,
            notificationListener = s.notificationListenerDeclared,
            deviceAdmin = s.deviceAdminDeclared,
        )
    }
}
