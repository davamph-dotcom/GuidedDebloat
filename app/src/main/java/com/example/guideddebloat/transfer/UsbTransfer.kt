package com.example.guideddebloat.transfer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpDevice
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.concurrent.thread

/**
 * Importazione via cavo USB/OTG da un altro telefono in modalità MTP
 * (Trasferimento file). Questo telefono fa da host USB.
 */
data class CableDeviceInfo(
    val name: String,
    val manufacturer: String?,
    val mtp: Boolean,
    val adb: Boolean,
    val interfacesLabel: String,
)

object UsbTransfer {
    val status = MutableStateFlow<String?>(null)
    val log = MutableStateFlow<List<String>>(emptyList())
    val progress = MutableStateFlow(0f)
    val progressLabel = MutableStateFlow<String?>(null)
    val running = MutableStateFlow(false)
    val cableDevices = MutableStateFlow<List<CableDeviceInfo>>(emptyList())
    private const val ACTION_PERMISSION = "com.example.guideddebloat.USB_PERMISSION"
    private var receiver: BroadcastReceiver? = null

    private fun addLog(line: String) { log.value = (log.value + line).takeLast(30) }

    fun refreshDevices(ctx: Context) {
        val manager = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
        if (manager == null) { cableDevices.value = emptyList(); return }
        cableDevices.value = manager.deviceList.values.map { device ->
            var mtp = false; var adb = false; val labels = mutableListOf<String>()
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                labels += "%02X/%02X/%02X".format(
                    iface.interfaceClass, iface.interfaceSubclass, iface.interfaceProtocol)
                if (iface.interfaceClass == 6 && iface.interfaceSubclass == 1 &&
                    iface.interfaceProtocol == 1) mtp = true
                if (iface.interfaceClass == 0xFF && iface.interfaceSubclass == 0x42 &&
                    iface.interfaceProtocol == 0x01) adb = true
                val name = runCatching { iface.name }.getOrNull()?.lowercase().orEmpty()
                if ("mtp" in name || "ptp" in name) mtp = true
                if ("adb" in name) adb = true
            }
            CableDeviceInfo(
                name = device.productName ?: device.deviceName,
                manufacturer = device.manufacturerName,
                mtp = mtp, adb = adb,
                interfacesLabel = labels.joinToString(", ").ifBlank { "nessuna" },
            )
        }
    }

    fun connectedDevices(ctx: Context): List<UsbDevice> {
        val manager = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        return manager.deviceList.values.toList()
    }

    fun importFromFirstDevice(ctx: Context) {
        if (running.value) { status.value = "Importazione USB già in corso"; return }
        refreshDevices(ctx)
        val manager = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = manager.deviceList.values.toList()
        val device = devices.firstOrNull { candidate ->
            (0 until candidate.interfaceCount).any { i ->
                val iface = candidate.getInterface(i)
                (iface.interfaceClass == 6 && iface.interfaceSubclass == 1 &&
                    iface.interfaceProtocol == 1) ||
                    runCatching { iface.name }.getOrNull()?.lowercase()
                        ?.let { "mtp" in it || "ptp" in it } == true
            }
        } ?: devices.firstOrNull()
        if (device == null) {
            status.value = "Nessun dispositivo USB rilevato: collega il cavo OTG e imposta l'altro telefono su Trasferimento file (MTP)"
            return
        }
        if (!manager.hasPermission(device)) {
            status.value = "Richiesta permesso USB per ${device.productName ?: device.deviceName}…"
            registerReceiver(ctx, manager, device)
            val intent = PendingIntent.getBroadcast(
                ctx, 0, Intent(ACTION_PERMISSION).setPackage(ctx.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            manager.requestPermission(device, intent)
            return
        }
        importDevice(ctx, manager, device)
    }

    private fun registerReceiver(ctx: Context, manager: UsbManager, device: UsbDevice) {
        receiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == ACTION_PERMISSION) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) importDevice(context, manager, device)
                    else status.value = "Permesso USB negato"
                }
            }
        }
        val filter = IntentFilter(ACTION_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else ctx.registerReceiver(receiver, filter)
    }

    private fun importDevice(ctx: Context, manager: UsbManager, device: UsbDevice) {
        if (running.value) return
        running.value = true
        status.value = "Lettura dispositivo USB ${device.productName ?: device.deviceName}…"
        thread(isDaemon = true, name = "usb-mtp-import") {
            val connection = manager.openDevice(device)
            if (connection == null) {
                status.value = "Impossibile aprire il dispositivo USB"; running.value = false; return@thread
            }
            val mtp = MtpDevice(device)
            if (!mtp.open(connection)) {
                status.value = "MTP non disponibile: sull'altro telefono scegli Trasferimento file/Android Auto"
                connection.close(); running.value = false; return@thread
            }
            try {
                val destDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "GuidedDebloat/USB",
                ).apply { mkdirs() }
                var imported = 0; var bytes = 0L
                val storageIds = mtp.storageIds ?: intArrayOf()
                addLog("Archivi USB trovati: ${storageIds.size}")
                storageIds.forEach { storageId ->
                    val handles = collectHandles(mtp, storageId, 0, depth = 0)
                    addLog("Oggetti trovati: ${handles.size}")
                    var processed = 0
                    handles.forEach { handle ->
                        processed++
                        progress.value = if (handles.isEmpty()) 0f else processed.toFloat() / handles.size
                        progressLabel.value = "USB: $processed / ${handles.size} oggetti · $imported importati"
                        val info = mtp.getObjectInfo(handle) ?: return@forEach
                        val name = info.name ?: return@forEach
                        val lower = name.lowercase()
                        val wanted = listOf(".jpg", ".jpeg", ".png", ".webp", ".mp4", ".mov", ".mkv",
                            ".pdf", ".vcf", ".apk", ".zip", ".mp3", ".ogg").any { lower.endsWith(it) }
                        if (!wanted || info.compressedSize <= 0) return@forEach
                        val dest = File(destDir, File(name).name)
                        if (dest.exists() && dest.length() == info.compressedSize.toLong()) return@forEach
                        if (mtp.importFile(handle, dest.absolutePath)) {
                            imported++; bytes += dest.length()
                            addLog("Importato via USB: ${dest.name}")
                        }
                    }
                }
                progress.value = 1f
                status.value = "Importazione USB completata: $imported file · ${LocalTransfer.formatSize(bytes)} in Download/GuidedDebloat/USB"
            } catch (e: Exception) {
                status.value = "Errore USB/MTP: ${e.message}"
            } finally {
                mtp.close(); connection.close(); running.value = false
            }
        }
    }

    private fun collectHandles(mtp: MtpDevice, storageId: Int, parent: Int, depth: Int): List<Int> {
        if (depth > 6) return emptyList()
        val handles = mtp.getObjectHandles(storageId, 0, parent)?.toList().orEmpty()
        val result = mutableListOf<Int>()
        handles.forEach { handle ->
            val info = mtp.getObjectInfo(handle)
            if (info != null && info.format == 0x3001) { // cartella MTP
                result += collectHandles(mtp, storageId, handle, depth + 1)
            } else result += handle
            if (result.size > 20000) return result
        }
        return result
    }
}
