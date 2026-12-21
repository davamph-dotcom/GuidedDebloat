package com.example.guideddebloat.vpn

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * VPN locale anti-pubblicità: instrada solo il traffico DNS (8.8.8.8) nel TUN,
 * risponde NXDOMAIN per domini pubblicitari/tracking noti e inoltra il resto.
 * Non è un tunnel verso un server esterno: tutto resta sul dispositivo.
 */
class AdBlockVpnService : VpnService() {
    companion object {
        val running = MutableStateFlow(false)
        val blockedCount = MutableStateFlow(0)
        const val ACTION_STOP = "com.example.guideddebloat.STOP_ADBLOCK"
        private val blockedSuffixes = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "app-measurement.com", "adservice.google.com",
            "ads.yahoo.com", "advertising.com", "adnxs.com", "criteo.com",
            "taboola.com", "outbrain.com", "scorecardresearch.com",
            "amazon-adsystem.com", "adsrvr.org", "rubiconproject.com",
            "pubmatic.com", "openx.net", "smartadserver.com", "moatads.com",
            "adsafeprotected.com", "branch.io", "appsflyer.com", "adjust.com",
            "kochava.com", "unityads.unity3d.com", "vungle.com", "chartboost.com",
            "inmobi.com", "mopub.com", "ironsrc.com", "applovin.com",
        )
        private val blockedFragments = listOf(
            ".ads.", "ads.", "adservice", "analytics", "tracking", "telemetry",
            "metrics.", "advert", "doubleclick", "syndication",
        )
        fun isBlocked(ctx: android.content.Context, domain: String): Boolean {
            val d = domain.lowercase().trimEnd('.')
            // Eccezioni utente e shopping hanno priorità su tutto.
            if (AdBlockFilters.customAllowed(ctx).any { AdBlockFilters.matches(d, it) }) return false
            if (AdBlockFilters.allowShoppingAds(ctx) &&
                (AdBlockFilters.matches(d, "googleadservices.com") || d == "www.googleadservices.com")) return false
            if (AdBlockFilters.customBlocked(ctx).any { AdBlockFilters.matches(d, it) }) return true
            if (!AdBlockFilters.blockDoubleClick(ctx) &&
                (AdBlockFilters.matches(d, "doubleclick.net") || d == "ad.doubleclick.net")) return false
            if (!AdBlockFilters.blockTracking(ctx)) return false
            return blockedSuffixes.any { d == it || d.endsWith(".$it") } ||
                blockedFragments.any { it in d }
        }
    }

    private var tun: ParcelFileDescriptor? = null
    @Volatile private var active = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopVpn(); return START_NOT_STICKY }
        if (active) return START_STICKY
        val pfd = Builder()
            .setSession("Guided Debloat AdBlock")
            .addAddress("10.0.0.2", 32)
            .addDnsServer("8.8.8.8")
            .addRoute("8.8.8.8", 32)
            .setMtu(1500)
            .establish() ?: return START_NOT_STICKY
        tun = pfd; active = true; running.value = true
        thread(name = "adblock-dns", isDaemon = true) { packetLoop(pfd) }
        return START_STICKY
    }

    override fun onRevoke() { stopVpn(); super.onRevoke() }
    override fun onDestroy() { stopVpn(); super.onDestroy() }

    private fun stopVpn() {
        active = false; running.value = false
        runCatching { tun?.close() }; tun = null; stopSelf()
    }

    private fun packetLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(32767)
        while (active) {
            val len = runCatching { input.read(buffer) }.getOrDefault(-1)
            if (len <= 0) break
            val packet = buffer.copyOf(len)
            thread(isDaemon = true) { handlePacket(packet, output) }
        }
    }

    private fun handlePacket(packet: ByteArray, output: FileOutputStream) {
        if (packet.size < 28) return
        val version = (packet[0].toInt() shr 4) and 0xF
        if (version != 4) return
        val ihl = (packet[0].toInt() and 0xF) * 4
        if (packet[9].toInt() != 17 || packet.size < ihl + 8) return // solo UDP
        val srcPort = u16(packet, ihl); val dstPort = u16(packet, ihl + 2)
        if (dstPort != 53) return
        val dns = packet.copyOfRange(ihl + 8, packet.size)
        val domain = parseQName(dns) ?: return
        if (isBlocked(this, domain)) {
            blockedCount.value += 1
            writeResponse(packet, ihl, nxDomain(dns), output)
            return
        }
        runCatching {
            DatagramSocket().use { socket ->
                protect(socket); socket.soTimeout = 5000
                val server = InetAddress.getByName("8.8.8.8")
                socket.send(DatagramPacket(dns, dns.size, server, 53))
                val response = ByteArray(4096)
                val received = DatagramPacket(response, response.size)
                socket.receive(received)
                writeResponse(packet, ihl, response.copyOf(received.length), output)
            }
        }
    }

    private fun parseQName(dns: ByteArray): String? {
        if (dns.size < 13) return null
        var pos = 12; val labels = mutableListOf<String>()
        while (pos < dns.size) {
            val len = dns[pos].toInt() and 0xFF; pos++
            if (len == 0) break
            if (pos + len > dns.size) return null
            labels += String(dns, pos, len, Charsets.UTF_8); pos += len
        }
        return labels.joinToString(".")
    }

    private fun nxDomain(query: ByteArray): ByteArray {
        val response = query.copyOf()
        if (response.size >= 4) {
            response[2] = (0x81).toByte(); response[3] = (0x83).toByte() // QR+RD, RA+NXDOMAIN
            response[6] = 0; response[7] = 0 // ANCOUNT
            response[8] = 0; response[9] = 0 // NSCOUNT
            response[10] = 0; response[11] = 0 // ARCOUNT
        }
        return response
    }

    private fun writeResponse(request: ByteArray, ihl: Int, dnsResponse: ByteArray, output: FileOutputStream) {
        val total = ihl + 8 + dnsResponse.size
        val packet = ByteArray(total)
        System.arraycopy(request, 0, packet, 0, ihl)
        // Scambia indirizzi IP sorgente/destinazione
        System.arraycopy(request, 12, packet, 16, 4)
        System.arraycopy(request, 16, packet, 12, 4)
        putU16(packet, 2, total); packet[10] = 0; packet[11] = 0
        putU16(packet, 10, checksum(packet, 0, ihl))
        // UDP: scambia porte, lunghezza, checksum 0 (valido per IPv4)
        putU16(packet, ihl, u16(request, ihl + 2))
        putU16(packet, ihl + 2, u16(request, ihl))
        putU16(packet, ihl + 4, 8 + dnsResponse.size)
        putU16(packet, ihl + 6, 0)
        System.arraycopy(dnsResponse, 0, packet, ihl + 8, dnsResponse.size)
        synchronized(output) { runCatching { output.write(packet); output.flush() } }
    }

    private fun u16(b: ByteArray, off: Int) = ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
    private fun putU16(b: ByteArray, off: Int, value: Int) {
        b[off] = (value shr 8).toByte(); b[off + 1] = value.toByte()
    }
    private fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0; var i = off
        while (i < off + len - 1) { sum += u16(b, i); i += 2 }
        if (i < off + len) sum += (b[i].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv() and 0xFFFF
    }
}
