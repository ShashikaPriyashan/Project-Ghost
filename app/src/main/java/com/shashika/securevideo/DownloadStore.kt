package com.shashika.securevideo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class DlItem(
    val id: String,
    val name: String,
    val dmId: Long,          // DownloadManager id, or -1 for HLS streams
    val path: String?,       // file path for HLS streams
    var status: Int,
    var done: Long,
    var total: Long,
    var msg: String = ""
) {
    val isHls get() = dmId < 0
}

object DownloadStore {
    const val RUNNING = 0
    const val DONE = 1
    const val FAILED = 2
    const val PAUSED = 3

    private val items = ArrayList<DlItem>()
    private var loaded = false
    private lateinit var ctx: Context

    @Synchronized
    fun init(c: Context) {
        if (loaded) return
        ctx = c.applicationContext
        loaded = true
        val a = JSONArray(ctx.getSharedPreferences("dl", 0).getString("items", "[]"))
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val d = DlItem(
                o.getString("id"), o.getString("name"), o.getLong("dm"),
                if (o.isNull("path")) null else o.getString("path"),
                o.getInt("st"), o.getLong("done"), o.getLong("total"), o.optString("msg", "")
            )
            if (d.isHls && d.status == RUNNING) { d.status = FAILED; d.msg = "Interrupted" }
            items.add(d)
        }
    }

    @Synchronized fun snapshot(): List<DlItem> = ArrayList(items)

    @Synchronized fun add(d: DlItem) { items.add(d); save() }

    @Synchronized fun remove(d: DlItem) { items.remove(d); save() }

    @Synchronized fun removeFinished() { items.removeAll { it.status == DONE || it.status == FAILED }; save() }

    @Synchronized fun save() {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("dm", it.dmId)
                .put("path", it.path ?: JSONObject.NULL).put("st", it.status)
                .put("done", it.done).put("total", it.total).put("msg", it.msg))
        }
        ctx.getSharedPreferences("dl", 0).edit().putString("items", a.toString()).apply()
    }
}
