package com.example.guideddebloat.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Cronologia locale dei pacchetti rimossi/disabilitati (file JSON in filesDir). */
class HistoryStore(ctx: Context) {
    private val file = File(ctx.filesDir, "history.json")

    @Synchronized
    fun all(): List<HistoryItem> = runCatching {
        val a = JSONArray(if (file.exists()) file.readText() else "[]")
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            HistoryItem(o.getString("id"), o.optString("label"), o.optString("mode", "remove"),
                o.optLong("ts"), o.optBoolean("restored"))
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(item: HistoryItem) = save(all().filterNot { it.id == item.id } + item)

    @Synchronized
    fun markRestored(id: String) = save(all().map { if (it.id == id) it.copy(restored = true) else it })

    private fun save(list: List<HistoryItem>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("label", it.label).put("mode", it.mode)
                .put("ts", it.ts).put("restored", it.restored))
        }
        file.writeText(a.toString())
    }
}
