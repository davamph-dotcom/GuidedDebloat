package com.example.guideddebloat.data

enum class Safety(val label: String) { SAFE("Safe"), RECOMMENDED("Recommended"), CAUTION("Caution") }

enum class Category(val label: String) {
    GAMES("Giochi"), ADWARE("Pubblicità / Adware"), TELEMETRY("Telemetria"), INSTALLER("Installer partner"),
    OEM("App OEM"), CARRIER("Operatori"), GOOGLE("Google"), META("Meta"), OTHER("Altro")
}

data class PkgEntry(
    val id: String,
    val brand: String,
    val category: Category,
    val safety: Safety,
    val description: String,
    /** false = rilevato sul telefono (es. gioco) ma assente dal database UAD-NG. */
    val inDatabase: Boolean = true,
)

data class InstalledPkg(
    val entry: PkgEntry,
    val label: String,
    val isSystem: Boolean = false,
    val isUpdatedSystem: Boolean = false,
    val isGame: Boolean = false,
    val gameSignals: List<String> = emptyList(),
    val adware: AdwareAssessment = AdwareAssessment(),
    val enabled: Boolean = true,
) {
    val isPreinstalled: Boolean get() = isSystem || isUpdatedSystem
}

data class ScanStats(
    val totalInstalled: Int = 0,
    val databaseMatches: Int = 0,
    val games: Int = 0,
    val preinstalledGames: Int = 0,
    val userGames: Int = 0,
    val gamesOutsideDatabase: Int = 0,
    val disabledGames: Int = 0,
    val shizukuPackages: Int? = null,
    val adwareProbable: Int = 0,
    val adwareAds: Int = 0,
    val adwareCheck: Int = 0,
    val adwareGames: Int = 0,
)

data class ScanResult(val packages: List<InstalledPkg>, val stats: ScanStats)

data class HistoryItem(
    val id: String,
    val label: String,
    val mode: String, // "remove" | "disable"
    val ts: Long,
    val restored: Boolean,
)

data class DeviceInfo(val manufacturer: String, val brand: String, val model: String)
