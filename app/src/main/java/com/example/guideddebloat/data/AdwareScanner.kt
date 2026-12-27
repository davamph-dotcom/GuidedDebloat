package com.example.guideddebloat.data

import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * Raccolta locale dei segnali adware dal manifest installato: componenti,
 * meta-data, permessi, origine di installazione e accessi speciali
 * effettivamente abilitati quando Android li espone senza privilegi.
 * Nessun dato lascia il telefono.
 */
class AdwareScanner(private val ctx: Context) {
    private val pm = ctx.packageManager

    // Firme componenti/meta-data degli SDK pubblicitari più diffusi.
    private val sdkSignatures: List<Pair<String, List<String>>> = listOf(
        "AdMob / Google Ads" to listOf(
            "com.google.android.gms.ads", "com.google.ads", "admob_app_id",
            "com.google.android.gms.ads.application_id"),
        "Unity Ads" to listOf("com.unity3d.ads", "com.unity3d.services.ads"),
        "AppLovin" to listOf("com.applovin"),
        "ironSource / LevelPlay" to listOf("com.ironsource", "com.unity3d.mediation"),
        "Meta Audience Network" to listOf("com.facebook.ads"),
        "Vungle / Liftoff" to listOf("com.vungle"),
        "Chartboost" to listOf("com.chartboost"),
        "InMobi" to listOf("com.inmobi"),
        "Mintegral" to listOf("com.mbridge", "com.mintegral"),
        "Pangle" to listOf("com.bytedance.sdk.openadsdk", "com.pangle"),
        "Tapjoy" to listOf("com.tapjoy"),
        "Fyber / Digital Turbine" to listOf("com.fyber", "com.digitalturbine"),
        "Smaato" to listOf("com.smaato"),
        "StartApp" to listOf("com.startapp"),
        "AdColony" to listOf("com.adcolony"),
        "Amazon Ads" to listOf("com.amazon.device.ads"),
        "Yandex Ads" to listOf("com.yandex.mobile.ads"),
        "MyTarget" to listOf("com.my.target"),
        "HyprMX" to listOf("com.hyprmx"),
        "Ogury" to listOf("co.ogury", "com.ogury"),
        "PubMatic" to listOf("com.pubmatic"),
        "Verve / Smaato" to listOf("com.verve"),
        "Digital Turbine / AdColony" to listOf("com.fyber.inneractive"),
        "Bigo Ads" to listOf("sg.bigo.ads"),
        "Kwai / SnackVideo Ads" to listOf("com.kwai", "com.kwad"),
    )

    private val genericNames = setOf(
        "app", "android", "system", "service", "update", "updater", "settings",
        "phone", "cleaner", "booster", "security", "antivirus", "vpn", "free",
        "manager", "tools", "utility", "plugin", "helper", "launcher",
    )

    private val accessibilityEnabledPkgs: Set<String> by lazy {
        runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.mapNotNull { ComponentName.unflattenFromString(it)?.packageName }?.toSet()
        }.getOrNull() ?: emptySet()
    }
    private val notificationListenerPkgs: Set<String> by lazy {
        runCatching { NotificationManagerCompat.getEnabledListenerPackages(ctx) }.getOrDefault(emptySet())
    }
    private val deviceAdminPkgs: Set<String> by lazy {
        runCatching {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.activeAdmins?.map { it.packageName }?.toSet()
        }.getOrNull() ?: emptySet()
    }

    @Suppress("DEPRECATION")
    fun assess(info: ApplicationInfo, label: String, isGame: Boolean): AdwareAssessment {
        val pkg = info.packageName
        val preinstalled = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val pi: PackageInfo? = runCatching {
            val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                PackageManager.GET_PERMISSIONS or PackageManager.GET_META_DATA
            if (Build.VERSION.SDK_INT >= 33)
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            else pm.getPackageInfo(pkg, flags)
        }.getOrNull()

        val componentNames = mutableListOf<String>()
        pi?.activities?.forEach { componentNames += it.name }
        pi?.services?.forEach { componentNames += it.name }
        pi?.receivers?.forEach { componentNames += it.name }
        pi?.providers?.forEach { componentNames += it.name }
        pi?.applicationInfo?.metaData?.keySet()?.forEach { componentNames += it }
        info.metaData?.keySet()?.forEach { componentNames += it }
        val haystack = componentNames.joinToString("\n").lowercase()
        val sdks = sdkSignatures.filter { (_, sigs) -> sigs.any { it in haystack } }.map { it.first }

        val perms = pi?.requestedPermissions?.toSet() ?: emptySet()
        val services = pi?.services?.toList() ?: emptyList()
        val receivers = pi?.receivers?.toList() ?: emptyList()
        val accessibilityDeclared = services.any { it.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE" }
        val notifDeclared = services.any { it.permission == "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE" }
        val adminDeclared = receivers.any { it.permission == "android.permission.BIND_DEVICE_ADMIN" }

        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
            else pm.getInstallerPackageName(pkg)
        }.getOrNull()

        val power = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val signals = AdwareSignals(
            packageName = pkg,
            label = label,
            isPreinstalled = preinstalled,
            isGame = isGame,
            sdkNames = sdks,
            overlayDeclared = "android.permission.SYSTEM_ALERT_WINDOW" in perms,
            overlayEnabled = appOpAllowed(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, info.uid, pkg),
            accessibilityDeclared = accessibilityDeclared,
            accessibilityEnabled = pkg in accessibilityEnabledPkgs,
            notificationListenerDeclared = notifDeclared,
            notificationListenerEnabled = pkg in notificationListenerPkgs,
            deviceAdminDeclared = adminDeclared,
            deviceAdminEnabled = pkg in deviceAdminPkgs,
            installPackagesDeclared = "android.permission.REQUEST_INSTALL_PACKAGES" in perms,
            installPackagesEnabled = appOpAllowed("android:request_install_packages", info.uid, pkg),
            queryAllPackages = "android.permission.QUERY_ALL_PACKAGES" in perms,
            bootCompleted = "android.permission.RECEIVE_BOOT_COMPLETED" in perms,
            exactAlarm = "android.permission.SCHEDULE_EXACT_ALARM" in perms ||
                "android.permission.USE_EXACT_ALARM" in perms,
            batteryExempt = runCatching { power?.isIgnoringBatteryOptimizations(pkg) == true }.getOrDefault(false),
            installer = installer,
            hiddenFromLauncher = runCatching { pm.getLaunchIntentForPackage(pkg) == null }.getOrDefault(false),
            genericName = label.trim().lowercase() in genericNames || label.isBlank(),
            serviceCount = services.size,
            suiteWhitelisted = pkg == ctx.packageName,
        )
        return AdwareScoring.assess(signals)
    }

    private fun appOpAllowed(op: String, uid: Int, pkg: String): Boolean = runCatching {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(op, uid, pkg)
        else @Suppress("DEPRECATION") ops.checkOpNoThrow(op, uid, pkg)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
}
