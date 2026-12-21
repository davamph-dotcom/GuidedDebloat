package com.example.guideddebloat.transfer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.core.content.FileProvider
import java.io.File

data class InstalledAppInfo(
    val label: String, val packageName: String, val apkPath: String, val size: Long,
    val splitApk: Boolean = false, val splitPaths: List<String> = emptyList(),
    val versionCode: Long = 0L, val versionName: String = "",
)

object MigrationHelper {
    fun exportContactsVcf(ctx: Context): SharedFile? {
        val phones = mutableMapOf<String, MutableSet<String>>()
        val emails = mutableMapOf<String, MutableSet<String>>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)?.trim().orEmpty(); val number = c.getString(1)?.trim().orEmpty()
                if (name.isNotBlank() && number.isNotBlank()) phones.getOrPut(name) { mutableSetOf() } += number
            }
        }
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)?.trim().orEmpty(); val email = c.getString(1)?.trim().orEmpty()
                if (name.isNotBlank() && email.isNotBlank()) emails.getOrPut(name) { mutableSetOf() } += email
            }
        }
        val names = (phones.keys + emails.keys).sorted()
        if (names.isEmpty()) return null
        val vcf = buildString {
            names.forEach { name ->
                append("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:${escape(name)}\r\n")
                phones[name]?.forEach { append("TEL;TYPE=CELL:${escape(it)}\r\n") }
                emails[name]?.forEach { append("EMAIL:${escape(it)}\r\n") }
                append("END:VCARD\r\n")
            }
        }
        val dir = File(ctx.cacheDir, "migration").apply { mkdirs() }
        val file = File(dir, "contatti.vcf"); file.writeText(vcf)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        return SharedFile(uri, file.name, file.length())
    }

    fun userApps(ctx: Context): List<InstalledAppInfo> =
        ctx.packageManager.getInstalledApplications(0)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != ctx.packageName }
            .map { info ->
                val splitPaths = info.splitSourceDirs?.toList().orEmpty()
                    .filter { File(it).isFile }
                val pkgInfo = runCatching {
                    ctx.packageManager.getPackageInfo(info.packageName, 0)
                }.getOrNull()
                InstalledAppInfo(
                    label = ctx.packageManager.getApplicationLabel(info).toString(),
                    packageName = info.packageName,
                    apkPath = info.sourceDir,
                    // Totale checklist: base + tutti gli split, così il peso
                    // mostrato è quello reale del trasferimento completo.
                    size = File(info.sourceDir).length() +
                        splitPaths.sumOf { File(it).length() },
                    splitApk = splitPaths.isNotEmpty(),
                    splitPaths = splitPaths,
                    versionCode = pkgInfo?.let {
                        if (Build.VERSION.SDK_INT >= 28) it.longVersionCode
                        else @Suppress("DEPRECATION") it.versionCode.toLong()
                    } ?: 0L,
                    versionName = pkgInfo?.versionName.orEmpty(),
                )
            }.sortedBy { it.label.lowercase() }

    /**
     * File da trasferire per le app selezionate.
     * - App monolitica: singolo APK come prima.
     * - App split: gruppo completo <package>/base.apk + <package>/split_*.apk
     *   (nomi originali) + <package>/manifest.json con package, nome, versione,
     *   elenco file+dimensioni e ABI del mittente. Sul ricevente il gruppo viene
     *   installato in un'unica sessione, senza Play Store.
     * Nessun elenco Play Store preventivo: lo crea il ricevente solo per le
     * installazioni fallite o incompatibili.
     */
    fun appFiles(ctx: Context, apps: List<InstalledAppInfo>): List<SharedFile> {
        val files = mutableListOf<SharedFile>()
        val dir = File(ctx.cacheDir, "migration").apply { mkdirs() }
        apps.forEach { app ->
            if (!app.splitApk) {
                val safe = app.label.replace(Regex("[^A-Za-z0-9._-]+"), "_")
                files += SharedFile(Uri.fromFile(File(app.apkPath)), "$safe.apk",
                    File(app.apkPath).length())
                return@forEach
            }
            val group = mutableListOf<Pair<String, File>>()
            group += "base.apk" to File(app.apkPath)
            val usedNames = mutableSetOf("base.apk", "manifest.json")
            app.splitPaths.forEach { path ->
                val splitFile = File(path)
                var name = splitFile.name
                if (!usedNames.add(name)) {
                    var n = 1
                    while (!usedNames.add("${name.removeSuffix(".apk")}-$n.apk")) n++
                    name = "${name.removeSuffix(".apk")}-$n.apk"
                }
                group += name to splitFile
            }
            group.forEach { (name, file) ->
                files += SharedFile(Uri.fromFile(file),
                    "${app.packageName}/$name", file.length())
            }
            val manifest = org.json.JSONObject()
                .put("package", app.packageName)
                .put("label", app.label)
                .put("versionCode", app.versionCode)
                .put("versionName", app.versionName)
                .put("senderAbis", org.json.JSONArray(Build.SUPPORTED_ABIS.toList()))
                .put("files", org.json.JSONArray().apply {
                    group.forEach { (name, file) ->
                        put(org.json.JSONObject()
                            .put("name", name)
                            .put("size", file.length())
                            .put("role", if (name == "base.apk") "base" else "split"))
                    }
                })
            val manifestFile = File(dir, "${app.packageName}-manifest.json")
            manifestFile.writeText(manifest.toString())
            files += SharedFile(
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", manifestFile),
                "${app.packageName}/manifest.json", manifestFile.length())
        }
        return files
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;").replace("\n", "\\n")
}

enum class MediaKind { PHOTOS, VIDEOS, ALL }
data class MediaSummary(val photos: List<SharedFile>, val videos: List<SharedFile>) {
    val photoBytes get() = photos.sumOf { it.size }
    val videoBytes get() = videos.sumOf { it.size }
}

object MediaLibrary {
    fun scan(ctx: Context): MediaSummary = MediaSummary(
        photos = query(ctx, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
        videos = query(ctx, android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
    )
    private fun query(ctx: Context, collection: Uri): List<SharedFile> {
        val projection = arrayOf(
            android.provider.MediaStore.MediaColumns._ID,
            android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
            android.provider.MediaStore.MediaColumns.SIZE,
        )
        val result = mutableListOf<SharedFile>()
        ctx.contentResolver.query(collection, projection, null, null,
            android.provider.MediaStore.MediaColumns.DATE_MODIFIED + " DESC")?.use { c ->
            val idCol = c.getColumnIndexOrThrow(projection[0])
            val nameCol = c.getColumnIndexOrThrow(projection[1])
            val sizeCol = c.getColumnIndexOrThrow(projection[2])
            while (c.moveToNext()) {
                val uri = android.content.ContentUris.withAppendedId(collection, c.getLong(idCol))
                result += SharedFile(uri, c.getString(nameCol) ?: "media", c.getLong(sizeCol))
            }
        }
        return result
    }
}
