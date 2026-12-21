package com.example.guideddebloat.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.guideddebloat.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Mantiene vivo il trasferimento in background: notifica, wake lock e Wi-Fi lock. */
class TransferService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var job: Job? = null
    /** Sessione per cui questo servizio è stato avviato: in onDestroy chiude gruppo/hotspot
     *  solo se è ancora la sessione corrente, non una nuova appena partita. */
    private var startedGeneration: Int = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Pulsante "Ferma" nella notifica: sessione, gruppo, hotspot e lock chiusi subito.
            LocalTransfer.stop(); releaseLocks(); stopSelf(); return START_NOT_STICKY
        }
        startedGeneration = LocalTransfer.sessionGeneration
        createChannel()
        val notification = buildNotification(0)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else startForeground(NOTIFICATION_ID, notification)
        acquireLocks()
        job?.cancel()
        job = CoroutineScope(Dispatchers.Main).launch {
            LocalTransfer.progress.collect { value ->
                val manager = getSystemService(NotificationManager::class.java)
                manager.notify(NOTIFICATION_ID, buildNotification((value * 100).toInt()))
            }
        }
        return START_STICKY
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val power = getSystemService(PowerManager::class.java)
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GuidedDebloat:transfer").apply {
                setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L)
            }
        }
        if (wifiLock?.isHeld != true) {
            val wifi = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wifi.createWifiLock(mode, "GuidedDebloat:transfer").apply {
                setReferenceCounted(false); acquire()
            }
        }
        com.example.guideddebloat.AppLog.info("Trasferimento",
            "Lock attivi durante il trasferimento: wake lock=${wakeLock?.isHeld == true} · Wi-Fi lock=${wifiLock?.isHeld == true}")
    }

    /** Rilascia entrambi i lock; sicuro da chiamare più volte. */
    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null; wifiLock = null
        com.example.guideddebloat.AppLog.info("Trasferimento", "Wake lock e Wi-Fi lock rilasciati")
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Trasferimento dati", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Avanzamento del trasferimento locale"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(percent: Int): Notification {
        val openIntent = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(this, 1,
            Intent(this, TransferService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Trasferimento GuidedDebloat in corso")
            .setContentText(if (percent > 0) "$percent% · continua anche in background" else "Continua anche in background")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true).setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Ferma", stopIntent)
            .build()
    }

    override fun onDestroy() {
        job?.cancel(); job = null
        releaseLocks()
        // Chiusura del servizio = nessuna sessione aperta: annuncio LAN, rete hotspot
        // agganciata, gruppo Wi-Fi Direct e hotspot locale fermati. Se però è già partita
        // una nuova sessione (generazione diversa), il suo collegamento non va toccato.
        if (startedGeneration == LocalTransfer.sessionGeneration) {
            LanDiscovery.stopAnnounce()
            WifiJoiner.release()
            WifiDirect.disconnect()
            WifiDirect.unregister(applicationContext)
            LocalHotspot.stop()
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "transfer"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "com.example.guideddebloat.STOP_TRANSFER"
        fun start(ctx: Context) {
            val intent = Intent(ctx, TransferService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent) else ctx.startService(intent)
            }.onFailure { com.example.guideddebloat.AppLog.error("Background", "Servizio trasferimento non avviato: ${it.message}") }
        }
        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, TransferService::class.java)) } }
    }
}
