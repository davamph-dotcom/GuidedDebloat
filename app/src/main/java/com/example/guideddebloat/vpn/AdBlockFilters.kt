package com.example.guideddebloat.vpn

import android.content.Context

/** Impostazioni filtri AdBlock, lette dal servizio VPN a ogni richiesta DNS. */
object AdBlockFilters {
    private const val PREFS = "adblock_filters"
    fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun allowShoppingAds(ctx: Context) = prefs(ctx).getBoolean("allow_shopping", true)
    fun blockDoubleClick(ctx: Context) = prefs(ctx).getBoolean("block_doubleclick", true)
    fun blockTracking(ctx: Context) = prefs(ctx).getBoolean("block_tracking", true)
    fun customBlocked(ctx: Context): Set<String> = prefs(ctx).getStringSet("custom_blocked", emptySet()) ?: emptySet()
    fun customAllowed(ctx: Context): Set<String> = prefs(ctx).getStringSet("custom_allowed", emptySet()) ?: emptySet()

    fun setAllowShoppingAds(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("allow_shopping", v).apply()
    fun setBlockDoubleClick(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("block_doubleclick", v).apply()
    fun setBlockTracking(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("block_tracking", v).apply()
    fun addCustomBlocked(ctx: Context, domain: String) =
        prefs(ctx).edit().putStringSet("custom_blocked", customBlocked(ctx) + normalize(domain)).apply()
    fun addCustomAllowed(ctx: Context, domain: String) =
        prefs(ctx).edit().putStringSet("custom_allowed", customAllowed(ctx) + normalize(domain)).apply()
    fun removeCustomBlocked(ctx: Context, domain: String) =
        prefs(ctx).edit().putStringSet("custom_blocked", customBlocked(ctx) - domain).apply()
    fun removeCustomAllowed(ctx: Context, domain: String) =
        prefs(ctx).edit().putStringSet("custom_allowed", customAllowed(ctx) - domain).apply()

    fun normalize(raw: String): String = raw.trim().lowercase()
        .removePrefix("https://").removePrefix("http://")
        .substringBefore('/').substringBefore(':').trimEnd('.')

    fun matches(domain: String, rule: String): Boolean {
        val d = domain.lowercase().trimEnd('.'); val r = normalize(rule)
        return r.isNotBlank() && (d == r || d.endsWith(".$r"))
    }
}
