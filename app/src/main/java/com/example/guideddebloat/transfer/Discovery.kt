package com.example.guideddebloat.transfer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

data class FoundPhone(
    val name: String,
    val url: String,
    val lastSeenMs: Long = System.currentTimeMillis(),
) {
    private val parsedUri: java.net.URI? get() = runCatching { java.net.URI(url) }.getOrNull()
    val host: String? get() = parsedUri?.host?.lowercase()
    val sessionKey: String? get() = parsedUri?.rawQuery
        ?.split('&')?.firstOrNull { it.startsWith("t=") }?.substringAfter('=')
        ?.takeIf { it.isNotBlank() }
    /** Identità stabile: la stessa sessione/host non deve diventare un nuovo
     *  telefono solo perché IP, porta o parametri QR sono cambiati. */
    val identityKeys: Set<String> get() = buildSet {
        sessionKey?.let { add("session:$it") }
        host?.let { add("host:$it") }
        if (isEmpty()) add("name:${name.trim().lowercase()}")
        host?.let { add("device:${name.trim().lowercase()}@$it") }
    }
    val deviceKey: String get() = identityKeys.first()
    fun sameDeviceAs(other: FoundPhone): Boolean =
        identityKeys.intersect(other.identityKeys).isNotEmpty()
}

/** Scoperta automatica sulla stessa rete locale tramite broadcast UDP. */
object LanDiscovery {
    val found = MutableStateFlow<List<FoundPhone>>(emptyList())
    /** True mentre la ricerca sulla stessa rete è in corso: la UI lo usa per
     *  proporre Wi-Fi Direct / hotspot temporaneo se non viene trovato nulla. */
    val searching = MutableStateFlow(false)
    /** Chiavi soppresse (Non ora / già collegato): vive fuori dalla UI, così
     *  ricomposizione o cambio schermata non fanno ricomparire il popup. */
    val suppressed = MutableStateFlow<Set<String>>(emptySet())

    @Volatile private var announcing = false
    @Volatile private var announceGeneration = 0
    @Volatile private var announcedPayload: String? = null
    @Volatile private var listening = false
    @Volatile private var listenGeneration = 0
    @Volatile private var listenSocket: DatagramSocket? = null
    private val cooldownUntil = mutableMapOf<String, Long>()
    private val connectedKeys = mutableSetOf<String>()
    private val loggedDuplicateKeys = mutableSetOf<String>()
    private const val PORT = 45454
    private const val DISMISS_COOLDOWN_MS = 10 * 60 * 1000L

    private fun log(message: String) =
        com.example.guideddebloat.AppLog.info("Discovery LAN", message)

    @Synchronized
    private fun publishSuppressed() {
        val now = System.currentTimeMillis()
        cooldownUntil.entries.removeAll { it.value <= now }
        suppressed.value = connectedKeys + cooldownUntil.keys
    }

    @Synchronized
    fun isSuppressed(phone: FoundPhone): Boolean {
        publishSuppressed()
        return phone.identityKeys.any { it in suppressed.value }
    }

    /** "Non ora": chiude il popup e sopprime lo stesso dispositivo/sessione
     *  per 10 minuti, anche se annuncia un URL con IP/porta diversi. */
    @Synchronized
    fun dismiss(phone: FoundPhone) {
        val until = System.currentTimeMillis() + DISMISS_COOLDOWN_MS
        phone.identityKeys.forEach { cooldownUntil[it] = until }
        publishSuppressed()
        log("Popup rimandato (Non ora): ${phone.name} · ${phone.host ?: "host sconosciuto"} · cooldown 10 min")
    }

    @Synchronized
    fun markConnected(phone: FoundPhone) {
        connectedKeys += phone.identityKeys
        publishSuppressed()
        log("Discovery soppressa per sessione collegata: ${phone.name} · ${phone.host ?: "host sconosciuto"}")
    }

    @Synchronized
    fun markConnectedUrl(url: String) {
        val phone = FoundPhone("telefono collegato", url)
        connectedKeys += phone.identityKeys
        publishSuppressed()
        log("Discovery soppressa per URL collegato: ${phone.host ?: "host sconosciuto"}")
    }

    /** Solo la ricerca manuale riabilita un popup rimandato/collegato. */
    @Synchronized
    fun clearSuppression(reason: String) {
        if (cooldownUntil.isNotEmpty() || connectedKeys.isNotEmpty()) {
            log("Soppressione popup azzerata: $reason")
        }
        cooldownUntil.clear(); connectedKeys.clear(); publishSuppressed()
    }

    @Synchronized
    fun announce(name: String, url: String) {
        val payload = "GUIDEDDEBLOAT|$name|$url"
        if (announcing && announcedPayload == payload) {
            log("Annuncio LAN già attivo, non riavviato: $name")
            return
        }
        val generation = ++announceGeneration
        announcing = true; announcedPayload = payload
        log("Annuncio LAN avviato: $name")
        thread(isDaemon = true, name = "lan-announce") {
            runCatching {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val bytes = payload.toByteArray()
                    while (announcing && generation == announceGeneration) {
                        socket.send(DatagramPacket(bytes, bytes.size,
                            InetAddress.getByName("255.255.255.255"), PORT))
                        var waited = 0
                        while (waited < 2000 && announcing && generation == announceGeneration) {
                            Thread.sleep(100); waited += 100
                        }
                    }
                }
            }.onFailure {
                if (generation == announceGeneration) {
                    com.example.guideddebloat.AppLog.error("Discovery LAN", "Annuncio interrotto: ${it.message}")
                }
            }
        }
    }

    @Synchronized
    fun stopAnnounce() {
        if (announcing) log("Annuncio LAN fermato")
        announcing = false; announcedPayload = null; announceGeneration++
    }

    /** Avvia una sola ricerca. Non azzera subito la lista (niente flicker /
     *  popup duplicati) e non tocca server o connessione di trasferimento. */
    @Synchronized
    fun listen(seconds: Int = 8, reason: String = "UI", restart: Boolean = false): Boolean {
        if (listening && restart) stopListen("riavvio ricerca: $reason")
        if (listening) {
            log("Ricerca LAN già attiva, richiesta ignorata: $reason")
            return false
        }
        val generation = ++listenGeneration
        listening = true; searching.value = true
        loggedDuplicateKeys.clear()
        val startedAt = System.currentTimeMillis()
        log("Ricerca LAN avviata: $reason")
        thread(isDaemon = true, name = "lan-listen") {
            var completedNormally = false
            runCatching {
                DatagramSocket(PORT).use { socket ->
                    listenSocket = socket
                    socket.soTimeout = 1000
                    val deadline = startedAt + seconds * 1000L
                    val buffer = ByteArray(2048)
                    while (generation == listenGeneration &&
                        System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        runCatching { socket.receive(packet) }.onSuccess {
                            val text = String(packet.data, 0, packet.length)
                            val parts = text.split("|", limit = 3)
                            if (parts.size == 3 && parts[0] == "GUIDEDDEBLOAT") {
                                onPhoneSeen(FoundPhone(parts[1], parts[2]))
                            }
                        }
                    }
                    completedNormally = generation == listenGeneration
                }
            }.onFailure {
                if (generation == listenGeneration) {
                    com.example.guideddebloat.AppLog.error("Discovery LAN", "Ricerca interrotta: ${it.message}")
                }
            }
            synchronized(this@LanDiscovery) {
                if (generation == listenGeneration) {
                    if (completedNormally) {
                        // Chi non si è annunciato in questa finestra non è più presente.
                        found.value = found.value.filter { it.lastSeenMs >= startedAt - 2500 }
                    }
                    listening = false; searching.value = false; listenSocket = null
                    log("Ricerca LAN terminata: ${found.value.size} telefono/i")
                }
            }
        }
        return true
    }

    @Synchronized
    private fun onPhoneSeen(phone: FoundPhone) {
        val index = found.value.indexOfFirst { it.sameDeviceAs(phone) }
        if (index < 0) {
            found.value += phone
            log("Telefono rilevato: ${phone.name} · ${phone.host ?: "host sconosciuto"}")
            return
        }
        val previous = found.value[index]
        found.value = found.value.toMutableList().also { it[index] = phone }
        if (previous.url != phone.url) {
            log("Telefono già noto aggiornato (dedup): ${phone.name} · ${phone.host ?: "host sconosciuto"}")
        } else if (loggedDuplicateKeys.add(phone.deviceKey)) {
            log("Annuncio duplicato ignorato: ${phone.name} · ${phone.host ?: "host sconosciuto"}")
        }
    }

    /** Ferma solo l'ascolto discovery; mai server/connessione trasferimento. */
    @Synchronized
    fun stopListen(reason: String) {
        if (!listening && !searching.value) return
        listenGeneration++
        listening = false; searching.value = false
        runCatching { listenSocket?.close() }
        listenSocket = null
        log("Ricerca LAN fermata: $reason")
    }
}

enum class WifiBand(val label: String, val value: Int) {
    AUTO("Automatica", WifiP2pConfig.GROUP_OWNER_BAND_AUTO),
    BAND_24("2,4 GHz", WifiP2pConfig.GROUP_OWNER_BAND_2GHZ),
    BAND_5("5 GHz", WifiP2pConfig.GROUP_OWNER_BAND_5GHZ),
}

/** Wi-Fi Direct: creazione gruppo, scoperta peer e connessione. */
object WifiDirect {
    val peers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())
    val groupInfo = MutableStateFlow<String?>(null)
    @Volatile var groupSsid: String? = null
    @Volatile var groupPassphrase: String? = null
    @Volatile var groupFormed: Boolean = false
    @Volatile var isOwner: Boolean = false
    val status = MutableStateFlow<String?>(null)
    val connected = MutableStateFlow(false)
    val connectingName = MutableStateFlow<String?>(null)
    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null

    @Synchronized
    fun init(ctx: Context) {
        if (manager != null) return
        runCatching {
            manager = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
            channel = manager?.initialize(ctx.applicationContext, Looper.getMainLooper(), null)
        }.onFailure { status.value = "Wi-Fi Direct non disponibile: ${it.message}" }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> requestGroup()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) ctx.applicationContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else ctx.applicationContext.registerReceiver(receiver, filter)
        }.onFailure { status.value = "Ricevitore Wi-Fi Direct non registrato: ${it.message}" }
    }

    /** Chiusura definitiva della sessione: deregistra il BroadcastReceiver e azzera
     *  manager/canale, così il prossimo init() ricrea e registra tutto da capo.
     *  Da chiamare dopo disconnect(), che usa ancora manager e canale per chiudere il gruppo. */
    @Synchronized
    fun unregister(ctx: Context) {
        val current = receiver
        if (current == null && manager == null) return
        if (current != null) {
            runCatching { ctx.applicationContext.unregisterReceiver(current) }
                .onFailure {
                    com.example.guideddebloat.AppLog.error("Wi-Fi Direct",
                        "Deregistrazione ricevitore: ${it.message}")
                }
        }
        receiver = null; manager = null; channel = null
        com.example.guideddebloat.AppLog.info("Wi-Fi Direct", "Ricevitore Wi-Fi Direct deregistrato")
    }

    fun errorText(reason: Int) = when (reason) {
        WifiP2pManager.ERROR -> "errore interno (0)"
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct non supportato (1)"
        WifiP2pManager.BUSY -> "sistema Wi-Fi Direct occupato (2): gruppo o ricerca già attivi"
        WifiP2pManager.NO_SERVICE_REQUESTS -> "nessuna richiesta di servizio (3)"
        else -> "codice $reason"
    }

    fun createGroup(band: WifiBand = WifiBand.AUTO) {
        val ch = channel; val mgr = manager
        if (ch == null || mgr == null) { status.value = "Wi-Fi Direct non inizializzato: riprova"; return }
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                com.example.guideddebloat.AppLog.info("Wi-Fi Direct",
                    "Esito creazione gruppo (mittente): riuscita · banda richiesta: ${band.label}")
                status.value = "Gruppo Wi-Fi Direct creato · banda richiesta: ${band.label}"; requestGroup()
            }
            override fun onFailure(reason: Int) {
                com.example.guideddebloat.AppLog.error("Wi-Fi Direct", "Creazione gruppo: ${errorText(reason)} · banda ${band.label}")
                status.value = "Creazione gruppo fallita: ${errorText(reason)} · banda: ${band.label}. Riprovo in modalità compatibile…"
                runCatching { mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { status.value = "Gruppo Wi-Fi Direct creato (modalità compatibile)"; requestGroup() }
                    override fun onFailure(r: Int) { status.value = "Creazione gruppo fallita anche in modalità compatibile (codice $r)" }
                }) }.onFailure { status.value = "Errore Wi-Fi Direct: ${it.message}" }
            }
        }
        // Codice 2 = BUSY: chiudi gruppo/ricerca precedenti prima di crearne uno nuovo.
        runCatching { mgr.stopPeerDiscovery(ch, null) }
        runCatching { mgr.cancelConnect(ch, null) }
        runCatching { mgr.removeGroup(ch, null) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val suffix = (1000..9999).random()
                val config = WifiP2pConfig.Builder()
                    .setNetworkName("DIRECT-GD-GuidedDebloat$suffix")
                    .setPassphrase("guided$suffix")
                    .setGroupOperatingBand(band.value).build()
                mgr.createGroup(ch, config, listener)
            } else mgr.createGroup(ch, listener)
        }.onFailure {
            com.example.guideddebloat.AppLog.error("Wi-Fi Direct", "Eccezione creazione gruppo: ${it.message}")
            status.value = "Errore creazione gruppo: ${it.message}. Riprovo in modalità compatibile…"
            runCatching { mgr.createGroup(ch, listener) }
        }
        }, 700)
    }
    fun discover() {
        status.value = "Ricerca dispositivi Wi-Fi Direct…"
        runCatching { manager?.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { requestPeers() }
            override fun onFailure(reason: Int) {
                com.example.guideddebloat.AppLog.error("Wi-Fi Direct", "Ricerca: ${errorText(reason)}")
                status.value = "Ricerca fallita: ${errorText(reason)}"
            }
        }) }.onFailure { status.value = "Errore ricerca Wi-Fi Direct: ${it.message}" }
    }
    fun connect(device: WifiP2pDevice, band: WifiBand = WifiBand.AUTO, asSender: Boolean = false) {
        // Mittente che sceglie dalla lista: groupOwnerIntent=15 (proprietario, IP p2p stabile
        // e server già pronto). Ricevente che si collega: 0, il mittente resta proprietario.
        val ownerIntent = if (asSender) 15 else 0
        connectingName.value = device.deviceName
        val config = if (Build.VERSION.SDK_INT >= 29) {
            WifiP2pConfig.Builder()
                .setDeviceAddress(android.net.MacAddress.fromString(device.deviceAddress))
                .setGroupOperatingBand(band.value).build()
                .apply { groupOwnerIntent = ownerIntent }
        } else WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            groupOwnerIntent = ownerIntent
        }
        com.example.guideddebloat.AppLog.info("Wi-Fi Direct",
            "Tentativo di connessione ${if (asSender) "come mittente" else "come ricevente"} a ${device.deviceName} · groupOwnerIntent=$ownerIntent · banda: ${band.label}")
        runCatching { manager?.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                com.example.guideddebloat.AppLog.info("Wi-Fi Direct",
                    "Esito tentativo di connessione: avviata verso ${device.deviceName}")
                status.value = "Connessione a ${device.deviceName} avviata · banda: ${band.label}"
            }
            override fun onFailure(reason: Int) {
                com.example.guideddebloat.AppLog.error("Wi-Fi Direct",
                    "Esito tentativo di connessione: fallita · ${errorText(reason)}")
                status.value = "Connessione fallita: ${errorText(reason)}"
            }
        }) }.onFailure {
            com.example.guideddebloat.AppLog.error("Wi-Fi Direct",
                "Esito tentativo di connessione: eccezione · ${it.message}")
            status.value = "Errore connessione Wi-Fi Direct: ${it.message}"
        }
    }
    private fun requestPeers() {
        runCatching { manager?.requestPeers(channel) { list -> peers.value = list.deviceList.toList() } }
    }
    private fun requestGroup() {
        runCatching { manager?.requestGroupInfo(channel) { group ->
            groupSsid = group?.networkName
            groupPassphrase = group?.passphrase      // solo il proprietario del gruppo la conosce
            groupFormed = group != null; connected.value = group != null
            if (group != null) connectingName.value = null
            isOwner = group?.isGroupOwner == true
            groupInfo.value = group?.let {
                val freq = if (Build.VERSION.SDK_INT >= 29 && it.frequency > 0) "\nFrequenza: ${it.frequency} MHz" else ""
                "Rete: ${it.networkName}\nPassword: ${it.passphrase}$freq\nProprietario gruppo: ${if (it.isGroupOwner) "questo telefono" else "altro telefono"}"
            }
            if (group != null) {
                // Durante il trasferimento la ricerca attiva rallenta e destabilizza il collegamento.
                runCatching { manager?.stopPeerDiscovery(channel, null) }
            } else {
                status.value = "Wi-Fi Direct scollegato"
            }
            // Il QR/URL del mittente va rigenerato con l'IP dell'interfaccia p2p.
            LocalTransfer.refreshAddressForHotspot()
        }
        }
        runCatching { manager?.requestConnectionInfo(channel) { info ->
            if (info.groupFormed) {
                groupFormed = true; connected.value = true; connectingName.value = null; isOwner = info.isGroupOwner
                status.value = "Collegato via Wi-Fi Direct · proprietario: ${info.groupOwnerAddress?.hostAddress}"
                LocalTransfer.refreshAddressForHotspot()
            }
        } }
    }

    /** Chiude davvero ricerca, richiesta di connessione e gruppo. */
    fun disconnect() {
        val ch = channel; val mgr = manager
        groupSsid = null; groupPassphrase = null; groupFormed = false; connected.value = false; connectingName.value = null; isOwner = false
        groupInfo.value = null; peers.value = emptyList()
        if (ch == null || mgr == null) { status.value = "Wi-Fi Direct scollegato"; return }
        runCatching { mgr.stopPeerDiscovery(ch, null) }
        runCatching { mgr.cancelConnect(ch, null) }
        runCatching { mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { status.value = "Wi-Fi Direct scollegato" }
            override fun onFailure(reason: Int) { status.value = "Wi-Fi Direct: nessun gruppo da chiudere (${errorText(reason)})" }
        }) }
        LocalTransfer.refreshAddressForHotspot()
    }
}
