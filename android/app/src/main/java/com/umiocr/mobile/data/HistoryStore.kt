package com.umiocr.mobile.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class HistoryRecord(
    val id: Long,
    val time: Long,
    val title: String,
    val text: String,
    val mode: String
)

/** 历史记录存储：filesDir/history.json，上限 300 条 */
class HistoryStore(ctx: Context) {

    private val file = File(ctx.filesDir, "history.json")
    private val limit = 300

    fun all(): List<HistoryRecord> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                HistoryRecord(
                    o.optLong("id"),
                    o.optLong("time"),
                    o.optString("title"),
                    o.optString("text"),
                    o.optString("mode")
                )
            }
        } catch (e: Throwable) { emptyList() }
    }

    fun add(text: String, mode: String): HistoryRecord? {
        if (text.isBlank()) return null
        val rec = HistoryRecord(
            System.currentTimeMillis(),
            System.currentTimeMillis(),
            text.replace("\n", " ").take(24),
            text,
            mode
        )
        val list = ArrayList<HistoryRecord>(all())
        list.add(0, rec)
        save(list.take(limit))
        return rec
    }

    fun delete(id: Long) = save(all().filter { it.id != id })

    fun clear() {
        if (file.exists()) file.delete()
    }

    private fun save(list: List<HistoryRecord>) {
        try {
            val arr = JSONArray()
            for (r in list) {
                arr.put(JSONObject().apply {
                    put("id", r.id); put("time", r.time)
                    put("title", r.title); put("text", r.text); put("mode", r.mode)
                })
            }
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Throwable) { }
    }
}
