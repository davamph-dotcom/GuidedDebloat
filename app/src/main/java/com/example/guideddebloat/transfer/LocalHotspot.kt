package com.example.guideddebloat.transfer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Hotspot temporaneo (LocalOnlyHotspot) lato mittente.
 * Rispetto alla versione precedente: legge SSID/password da SoftApConfiguration (API 30+),
 * espone il tipo di sicurezza (da mettere nel QR come &sec=), controlla permessi e Posizione,
 * e traduce i codici d'errore in messaggi comprensibili.
 */
object LocalHotspot {
    @Volatile var ssid: String? = null
    @Volatile var passphrase: String? = null
    @Volatile var security: String = "wpa2"            // wpa2 | wpa3 | open
    val status = MutableStateFlow<String?>(null)
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (reservation != null) { status.value = "Hotspot temporaneo attivo: $ssid"; return }

        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
                   else Manifest.permission.ACCESS_FINE_LOCATION
        if (app.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            status.value = "Concedi il permesso \"Dispositivi Wi-Fi vicini\" (o Posizione) e riprova"; return
        }
        if (Build.VERSION.SDK_INT < 33) {
            val lm = app.getSystemService(LocationManager::class.java)
            if (!lm.isLocationEnabled) {
                status.value = "Attiva la Posizione (GPS) del telefono: Android la richiede per l'hotspot temporaneo"; return
            }
        }
        val wifi = app.getSystemService(WifiManager::class.java)
        if (!wifi.isWifiEnabled) { status.value = "Attiva il Wi-Fi per creare l'hotspot temporaneo"; return }

        try {
            wifi.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                    reservation = res
                    readConfig(res)
                    status.value = "Hotspot temporaneo attivo: $ssid"
                    LocalTransfer.refreshAddressForHotspot()
                }
                override fun onStopped() {
                    reservation = null; ssid = null; passphrase = null
                    status.value = "Hotspot temporaneo fermato"
                }
                override fun onFailed(reason: Int) {
                    status.value = "Hotspot non avviato: " + when (reason) {
                        ERROR_NO_CHANNEL -> "nessun canale libero (spegni e riaccendi il Wi-Fi)"
                        ERROR_INCOMPATIBLE_MODE -> "incompatibile con hotspot personale / Wi-Fi Direct attivo: disattivali"
                        ERROR_TETHERING_DISALLOWED -> "tethering bloccato dal telefono o dal profilo di lavoro"
                        else -> "errore generico ($reason)"
                    }
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            status.value = "Permesso negato per l'hotspot: ${e.message}"
        } catch (e: Exception) {
            status.value = "Hotspot temporaneo: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    @Suppress("DEPRECATION")
    private fun readConfig(res: WifiManager.LocalOnlyHotspotReservation) {
        if (Build.VERSION.SDK_INT >= 30) {
            val c: SoftApConfiguration? = res.softApConfiguration
            var name = c?.ssid
            if (name == null && Build.VERSION.SDK_INT >= 33) name = c?.wifiSsid?.toString()
            ssid = name?.trim('"')
            passphrase = c?.passphrase
            security = when (c?.securityType) {
                SoftApConfiguration.SECURITY_TYPE_OPEN -> "open"
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> "wpa3"
                else -> "wpa2"     // WPA2_PSK e WPA3_SAE_TRANSITION: ci si collega con la passphrase WPA2
            }
        } else {
            val c = res.wifiConfiguration
            ssid = c?.SSID?.trim('"')
            passphrase = c?.preSharedKey?.trim('"')
            security = "wpa2"
        }
    }

    fun stop() {
        runCatching { reservation?.close() }
        reservation = null; ssid = null; passphrase = null
        status.value = "Hotspot temporaneo fermato"
    }
}
