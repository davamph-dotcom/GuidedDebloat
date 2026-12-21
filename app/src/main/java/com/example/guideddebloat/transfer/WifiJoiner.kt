package com.example.guideddebloat.transfer

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.coroutines.resume

data class JoinResult(val ok: Boolean, val message: String, val network: Network? = null)

enum class WifiSec { OPEN, WPA2, WPA3;
    companion object {
        /** Accetta sia "wpa2/wpa3/open" sia il campo T: dei QR standard WIFI: (WPA, SAE, nopass). */
        fun parse(s: String?): WifiSec = when (s?.lowercase()) {
            "wpa3", "sae" -> WPA3
            "open", "nopass", "none" -> OPEN
            else -> WPA2
        }
    }
}

/**
 * Collegamento a un hotspot temporaneo SENZA disconnettere a mano il Wi-Fi di casa.
 * Android 10+: WifiNetworkSpecifier + requestNetwork (il sistema mostra la conferma e,
 * se il chip lo permette, tiene anche la rete corrente). Android 8-9: API legacy.
 * Nessuna eccezione viene piu' ingoiata: ogni errore torna in JoinResult.message.
 */
object WifiJoiner {
    private val main = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var bound: Network? = null

    /** True se host:port risponde gia' dalla rete attuale (telefoni sulla stessa LAN). */
    suspend fun reachable(host: String, port: Int, timeoutMs: Int = 1500): Boolean =
        withContext(Dispatchers.IO) {
            try { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true } }
            catch (_: Exception) { false }
        }

    /**
     * Punto d'ingresso lato ricevente: chiamalo con l'URL letto dal QR
     * (http://ip:porta/?t=..&ssid=..&pass=..&sec=..).
     */
    suspend fun ensureConnected(ctx: Context, senderUrl: String, log: (String) -> Unit): JoinResult {
        val uri = Uri.parse(senderUrl)
        val host = uri.host ?: return JoinResult(false, "QR non valido: manca l'indirizzo")
        val port = if (uri.port > 0) uri.port else 80
        val ssid = uri.getQueryParameter("ssid")
        val pass = uri.getQueryParameter("pass")

        if (reachable(host, port)) {
            log("Stessa rete: collegamento diretto a $host:$port")
            return JoinResult(true, "Stessa rete")
        }
        // Wi-Fi Direct gia' collegato: il traffico verso 192.168.49.x deve uscire dall'interfaccia p2p,
        // non dal Wi-Fi di casa che Android considera "rete predefinita".
        if (host.startsWith("192.168.49.") && bindP2pNetwork(ctx) && reachable(host, port)) {
            log("Collegato via Wi-Fi Direct: $host:$port raggiungibile")
            return JoinResult(true, "Wi-Fi Direct")
        }
        if (ssid.isNullOrBlank()) {
            return JoinResult(false, "I telefoni sono su reti diverse e il QR non contiene i dati dell'hotspot. " +
                "Sul telefono che invia tocca di nuovo Invia per creare l'hotspot.")
        }
        val sec = WifiSec.parse(uri.getQueryParameter("sec"))
        log("Mi collego a \"$ssid\"… conferma la finestra di sistema se compare")
        val r = join(ctx, ssid, pass.orEmpty(), sec, 45_000)
        if (!r.ok) return r

        // DHCP / route possono richiedere qualche secondo dopo onAvailable.
        repeat(10) {
            if (reachable(host, port, 1200)) {
                log("Collegato: $host:$port raggiungibile")
                return r
            }
            delay(1000)
        }
        release()
        return JoinResult(false, "Collegato a \"$ssid\" ma $host:$port non risponde. " +
            "Verifica che l'altro telefono sia ancora in attesa e riprova.")
    }

    suspend fun join(
        ctx: Context, ssid: String, pass: String,
        sec: WifiSec = WifiSec.WPA2, timeoutMs: Long = 45_000,
    ): JoinResult {
        val app = ctx.applicationContext
        lastCm = app.getSystemService(ConnectivityManager::class.java)
        release()
        return if (Build.VERSION.SDK_INT >= 29) joinModern(app, ssid, pass, sec, timeoutMs)
        else joinLegacy(app, ssid, pass, timeoutMs)
    }

    private suspend fun joinModern(
        app: Context, ssid: String, pass: String, sec: WifiSec, timeoutMs: Long,
    ): JoinResult = suspendCancellableCoroutine { cont ->
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val specifier = try {
            WifiNetworkSpecifier.Builder().setSsid(ssid).apply {
                when (sec) {
                    WifiSec.OPEN -> Unit
                    WifiSec.WPA2 -> setWpa2Passphrase(pass)
                    WifiSec.WPA3 -> setWpa3Passphrase(pass)
                }
            }.build()
        } catch (e: IllegalArgumentException) {
            cont.resume(JoinResult(false, "Dati hotspot non validi: ${e.message}")); return@suspendCancellableCoroutine
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                cm.bindProcessToNetwork(network)   // i socket dell'app passano da questa rete
                bound = network
                if (cont.isActive) cont.resume(JoinResult(true, "Collegato a $ssid", network))
            }
            override fun onUnavailable() {
                if (cont.isActive) cont.resume(JoinResult(false,
                    "Collegamento a \"$ssid\" non riuscito: finestra rifiutata, password errata o hotspot fuori portata."))
            }
            override fun onLost(network: Network) {
                if (bound == network) { cm.bindProcessToNetwork(null); bound = null }
            }
        }
        callback = cb
        cont.invokeOnCancellation { release() }
        try {
            cm.requestNetwork(request, cb, main, timeoutMs.toInt())
        } catch (e: SecurityException) {
            callback = null
            cont.resume(JoinResult(false, "Permesso negato (${e.message}). " +
                "Serve CHANGE_NETWORK_STATE nel manifest."))
        } catch (e: Exception) {
            callback = null
            cont.resume(JoinResult(false, "Errore di rete: ${e.javaClass.simpleName}: ${e.message}"))
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun joinLegacy(app: Context, ssid: String, pass: String, timeoutMs: Long): JoinResult {
        val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return try {
            if (!wm.isWifiEnabled) wm.isWifiEnabled = true
            val conf = WifiConfiguration().apply {
                SSID = "\"$ssid\""
                if (pass.isEmpty()) allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                else { preSharedKey = "\"$pass\""; allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK) }
            }
            val id = wm.addNetwork(conf)
            if (id < 0) return JoinResult(false, "Impossibile aggiungere la rete $ssid")
            wm.disconnect(); wm.enableNetwork(id, true); wm.reconnect()
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                if (wm.connectionInfo?.ssid?.trim('"') == ssid) return JoinResult(true, "Collegato a $ssid")
                delay(1000)
            }
            JoinResult(false, "Timeout collegando a $ssid")
        } catch (e: SecurityException) {
            JoinResult(false, "Permesso negato: ${e.message}")
        }
    }

    private var lastCm: ConnectivityManager? = null

    @Suppress("DEPRECATION")
    private fun bindP2pNetwork(ctx: Context): Boolean = runCatching {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        val net = cm.allNetworks.firstOrNull { cm.getLinkProperties(it)?.interfaceName?.startsWith("p2p") == true }
            ?: return false
        lastCm = cm
        cm.bindProcessToNetwork(net); bound = net
        true
    }.getOrDefault(false)

    /** Libera la richiesta (il sistema scollega la rete temporanea e ripristina il Wi-Fi di prima). */
    fun release() {
        val cb = callback
        callback = null
        bound = null
        val cm = lastCm ?: return
        runCatching { cm.bindProcessToNetwork(null) }
        if (cb != null) runCatching { cm.unregisterNetworkCallback(cb) }
    }

    /** Fallback manuale: apre il pannello Wi-Fi di sistema. */
    fun openWifiPanel(ctx: Context) {
        val i = if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI)
        else Intent(Settings.ACTION_WIFI_SETTINGS)
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
