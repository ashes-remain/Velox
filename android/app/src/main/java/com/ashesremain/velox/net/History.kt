package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Keeps each device's chat (messages, notes and transfer records) across restarts and updates.
 * Only records are kept, never copies of files: a record points at where the file was saved.
 */
object History {
    private const val MAX = 600
    private val dirty = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var loaded = false

    private fun dir() = File(Core.ctx.filesDir, "history").apply { mkdirs() }

    fun changed(p: Peer) { if (loaded) dirty.add(p.id) }

    /** Something inside a transfer changed (status, finished): save every peer with live transfers soon. */
    fun touch() {
        if (!loaded) return
        for (p in Core.peers.value) if (p.events.value.any { it is TransferEvent }) dirty.add(p.id)
    }

    fun load() {
        try {
            dir().listFiles()?.filter { it.name.endsWith(".json") }?.forEach { f ->
                try {
                    val j = JSONObject(f.readText())
                    val p = Core.peerFor(j.getString("id"))
                    p.name = j.optString("name", p.name)
                    p.plat = j.optString("plat", p.plat)
                    val arr = j.optJSONArray("events") ?: JSONArray()
                    val list = ArrayList<Event>()
                    for (i in 0 until arr.length()) fromJson(arr.getJSONObject(i))?.let { list += it }
                    p.events.value = list
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        loaded = true
        thread(name = "velox-history", isDaemon = true) {
            while (true) {
                Thread.sleep(2000)
                // Live transfers change in place, so keep saving them while they run.
                for (p in Core.peers.value) if (p.events.value.any { it is TransferEvent && !it.finished }) dirty.add(p.id)
                val ids = dirty.toList(); dirty.clear()
                for (id in ids) Core.peers.value.firstOrNull { it.id == id }?.let { save(it) }
            }
        }
    }

    private fun save(p: Peer) {
        try {
            val arr = JSONArray()
            for (e in p.events.value.takeLast(MAX)) toJson(e)?.let { arr.put(it) }
            val j = JSONObject().put("id", p.id).put("name", p.name).put("plat", p.plat).put("events", arr)
            val f = File(dir(), "${p.id}.json")
            val tmp = File(dir(), "${p.id}.json.tmp")
            tmp.writeText(j.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) {}
    }

    fun clear(p: Peer) {
        p.events.value = emptyList()
        File(dir(), "${p.id}.json").delete()
    }

    private fun toJson(e: Event): JSONObject? = when (e) {
        is ResumeEvent -> null
        is SwitchEvent -> null
        is RouteAskEvent -> null
        is SetupEvent -> null
        is TextEvent -> JSONObject().put("k", "text").put("mine", e.mine).put("text", e.text).put("time", e.time).put("pending", e.pending).put("id", e.id)
        is InfoEvent -> JSONObject().put("k", "info").put("text", e.text).put("time", e.time)
        is ResultEvent -> JSONObject().put("k", "result").put("title", e.title).put("lines", JSONArray(e.lines)).put("log", JSONArray(e.log)).put("time", e.time).also { o -> e.data?.let { o.put("data", it) } }
        is TransferEvent -> JSONObject().put("k", "xfer").put("xfer", e.xfer).put("mine", e.mine).put("title", e.title)
            .put("total", e.total).put("files", e.files).put("time", e.time).put("done", e.shown())
            .put("status", e.status).put("finished", e.finished).put("ok", e.ok)
            .put("start", e.startMs).put("end", e.endMs).put("activeMs", e.activeMs()).put("detail", e.detail)
            .put("streams", e.streams).put("route", e.route).put("folder", e.folder)
            .put("skipped", e.skipped).put("how", e.how).put("names", JSONArray(e.names))
            .put("paths", JSONArray(e.paths))
    }

    private fun fromJson(j: JSONObject): Event? = when (j.optString("k")) {
        "text" -> TextEvent(j.optBoolean("mine"), j.optString("text"), j.optLong("time"), j.optString("id").ifEmpty { java.util.UUID.randomUUID().toString() }).apply { pending = j.optBoolean("pending") }
        "info" -> InfoEvent(j.optString("text"), j.optLong("time"))
        "result" -> ResultEvent(j.optString("title"),
            j.optJSONArray("lines")?.let { a -> (0 until a.length()).map { Outcome.oldLine(a.optString(it)) } } ?: emptyList(),
            j.optJSONArray("log")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(), j.optLong("time"), j.optJSONObject("data"))
        "xfer" -> TransferEvent(j.optString("xfer"), j.optBoolean("mine"), j.optString("title"),
            j.optLong("total"), j.optInt("files"), j.optLong("time")).apply {
            done.set(j.optLong("done")); confirmed.set(j.optLong("done"))
            ok = j.optBoolean("ok")
            status = j.optString("status")
            if (!j.optBoolean("finished")) { status = "Interrupted"; ok = false }
            finished = true
            startMs = j.optLong("start")
            // Rebuild the end time from the active time so the shown speed stays right.
            endMs = if (startMs > 0) startMs + j.optLong("activeMs") else j.optLong("end")
            detail = j.optString("detail"); streams = j.optInt("streams"); route = j.optString("route")
            folder = j.optString("folder")
            // Bytes that were already there never count as sent (v0.2.2: an interrupted card showed 141 MB/s).
            skipped = j.optLong("skipped"); how = j.optString("how")
            j.optJSONArray("names")?.let { a -> names = (0 until a.length()).map { a.optString(it) } }
            val ps = j.optJSONArray("paths")
            if (ps != null) paths = (0 until ps.length()).map { ps.getString(it) }
        }
        else -> null
    }
}
