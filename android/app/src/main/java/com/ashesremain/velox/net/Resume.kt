package com.ashesremain.velox.net

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Resuming interrupted transfers.
 * The receiver keeps its half-received files (.velox-part) and a record of which pieces arrived; the sender keeps a
 * record of what it was sending. When the two devices meet again, both show "Continue …?" and the first answer wins.
 * The sender then sends only the missing pieces (each piece is checked, as always). Records older than 3 days are
 * removed with their files. A cancelled transfer keeps nothing.
 */
object Resume {
    private const val MAX_AGE = 3L * 86_400_000L
    private fun dir() = File(Core.ctx.filesDir, "resume").apply { mkdirs() }
    private fun outFile(x: String) = File(dir(), "out_$x.json")
    private fun inFile(x: String) = File(dir(), "in_$x.json")
    private val offered = ConcurrentHashMap.newKeySet<String>()

    private fun write(f: File, j: JSONObject) {
        try { val t = File(f.path + ".tmp"); t.writeText(j.toString()); if (!t.renameTo(f)) { f.delete(); t.renameTo(f) } } catch (_: Exception) {}
    }
    private fun read(f: File): JSONObject? = try { if (f.exists()) JSONObject(f.readText()) else null } catch (_: Exception) { null }

    /** Half-finished received files: their total size on disk (shown in Settings). */
    fun halfBytes(): Long {
        var n = 0L
        try {
            for (f in dir().listFiles() ?: emptyArray()) {
                if (!f.name.startsWith("in_")) continue
                val a = read(f)?.optJSONArray("files") ?: continue
                for (k in 0 until a.length()) { val o = a.getJSONObject(k); if (!o.optBoolean("complete")) n += File(o.optString("final") + ".velox-part").length() }
            }
        } catch (_: Exception) {}
        return n
    }

    /** Settings → Clean up: removes every half-finished file and record not in use right now. */
    fun cleanAll(): Long {
        val before = halfBytes()
        try {
            for (f in dir().listFiles() ?: emptyArray()) {
                val x = f.name.substringAfter('_').removeSuffix(".json")
                if (Sender.busy(x) || Receiver.busy(x)) continue
                val j = read(f)
                if (f.name.startsWith("in_") && j != null) deleteParts(j)
                f.delete()
            }
        } catch (_: Exception) {}
        return before - halfBytes()
    }

    @Volatile private var lastSweep = 0L

    /** Daily while running (not only at start): drop what's older than 3 days. */
    fun sweepDaily() { if (now() - lastSweep > 86_400_000L) { lastSweep = now(); load() } }

    /** Startup: drop records (and half-files) older than 3 days. */
    fun load() {
        lastSweep = now()
        try {
            for (f in dir().listFiles() ?: emptyArray()) {
                val j = read(f) ?: continue
                if (now() - j.optLong("at") > MAX_AGE) {
                    if (f.name.startsWith("in_")) deleteParts(j)
                    f.delete()
                }
            }
        } catch (_: Exception) {}
    }

    // ---------------- sender side ----------------
    fun saveOut(p: Peer, job: OutgoingJob, chunk: Int) {
        val items = JSONArray()
        for (s in job.items) items.put(JSONObject().put("path", s.path).put("size", s.size).put("mtime", s.mtime).put("dir", s.dir)
            .put("src", s.file?.absolutePath ?: s.uri?.toString() ?: ""))
        write(outFile(job.ev.xfer), JSONObject().put("xfer", job.ev.xfer).put("peer", p.id).put("title", job.title)
            .put("total", job.ev.total).put("files", job.ev.files).put("chunk", chunk).put("at", now()).put("items", items))
    }
    fun deleteOut(xfer: String) { outFile(xfer).delete() }
    fun hasOut(xfer: String) = outFile(xfer).exists()

    // ---------------- receiver side ----------------
    fun saveIn(inc: Incoming) {
        val files = JSONArray()
        for (f in inc.files.values) files.put(JSONObject().put("i", f.index).put("final", f.final.absolutePath).put("size", f.size)
            .put("mtime", f.mtime).put("complete", f.complete).put("done", JSONArray(f.doneChunks.toList())).also { o -> if (!f.complete && f.sums.isNotEmpty()) o.put("sums", JSONObject().also { s -> for ((k, v) in f.sums) s.put(k.toString(), v) }) })
        val dirs = JSONArray()
        for ((d, t) in inc.dirs) dirs.put(JSONObject().put("path", d.absolutePath).put("mtime", t))
        write(inFile(inc.xfer), JSONObject().put("xfer", inc.xfer).put("peer", inc.peer.id).put("title", inc.ev.title)
            .put("total", inc.ev.total).put("count", inc.ev.files).put("chunk", inc.chunk).put("at", now())
            .put("run", Safe.run).put("files", files).put("dirs", dirs).put("folder", inc.ev.folder))
    }
    fun putIn(xfer: String, j: JSONObject) = write(inFile(xfer), j)
    fun inRecord(xfer: String): JSONObject? = read(inFile(xfer))
    fun hasIn(xfer: String) = inFile(xfer).exists()
    /** Something kept that this transfer can continue from (either side). */
    fun canContinue(xfer: String) = hasOut(xfer) || hasIn(xfer)
    fun deleteIn(xfer: String, parts: Boolean) {
        if (parts) read(inFile(xfer))?.let { deleteParts(it) }
        inFile(xfer).delete()
    }
    private fun deleteParts(j: JSONObject) {
        val a = j.optJSONArray("files") ?: return
        for (k in 0 until a.length()) { val o = a.getJSONObject(k); if (!o.optBoolean("complete")) File(o.optString("final") + ".velox-part").delete() }
    }
    fun haveBytes(j: JSONObject): Long {
        val chunk = j.optInt("chunk", 8 shl 20).toLong()
        var have = 0L
        val a = j.optJSONArray("files") ?: return 0
        for (k in 0 until a.length()) {
            val o = a.getJSONObject(k); val size = o.optLong("size")
            if (o.optBoolean("complete")) { have += size; continue }
            val d = o.optJSONArray("done") ?: continue
            for (x in 0 until d.length()) have += minOf(chunk, size - d.getInt(x) * chunk).coerceAtLeast(0)
        }
        return have
    }

    /** Discard from this device (the X on an interrupted card). */
    fun discard(xfer: String) { deleteOut(xfer); deleteIn(xfer, parts = true) }

    /** Transfers with [peerId] that could still continue (their records). */
    fun idsFor(peerId: String): List<String> = try {
        dir().listFiles()?.mapNotNull { f -> read(f)?.takeIf { it.optString("peer") == peerId }?.optString("xfer")?.ifEmpty { null } } ?: emptyList()
    } catch (_: Exception) { emptyList() }

    // ---------------- the "Continue?" prompt ----------------
    /** Connected to [p]: offer every transfer this device was sending to it. */
    fun offerAll(p: Peer) {
        for (f in dir().listFiles() ?: emptyArray()) {
            if (!f.name.startsWith("out_") || f.name.endsWith(".tmp")) continue
            val j = read(f) ?: continue
            if (j.optString("peer") != p.id) continue
            val x = j.optString("xfer")
            if (Sender.isBusy(x) || !offered.add(x)) continue
            // The other device may still be holding it and go on by itself: no question that nobody has to answer (v0.2.5).
            Thread.sleep(2_500)
            if (Sender.isBusy(x) || read(f) == null || p.control == null) { if (p.control == null) offered.remove(x); continue }
            val ev = ResumeEvent(x, j.optString("title")).apply { text = "Continue sending ${j.optString("title")} to ${p.name}?" }
            p.add(ev); Alerts.resumeAsk(p, ev.text)
            Core.send(p, Proto.obj("t" to "resume_offer", "xfer" to x, "title" to j.optString("title"), "total" to j.optLong("total")))
        }
    }

    fun onOffer(p: Peer, j: JSONObject) {
        val x = j.optString("xfer")
        if (p.events.value.any { it is ResumeEvent && it.xfer == x }) return
        val rec = inRecord(x)
        val have = rec?.let { haveBytes(it) } ?: 0L
        val total = j.optLong("total")
        val ev = ResumeEvent(x, j.optString("title")).apply {
            text = "Continue receiving ${j.optString("title")} from ${p.name}? " +
                if (rec != null) "(${Platform.size(have)} of ${Platform.size(total)} already here)" else "(starts over: nothing was kept)"
        }
        p.add(ev)
        Core.send(p, Proto.obj("t" to "resume_info", "xfer" to x, "have" to have, "total" to total))
    }

    fun onInfo(p: Peer, j: JSONObject) {
        val ev = p.events.value.firstOrNull { it is ResumeEvent && it.xfer == j.optString("xfer") } as? ResumeEvent ?: return
        ev.text = "Continue sending ${ev.title} to ${p.name}? (${Platform.size(j.optLong("have"))} of ${Platform.size(j.optLong("total"))} already there)"
        Core.tick.value = now()
    }

    /** This device's user answered. */
    fun answer(p: Peer, ev: ResumeEvent, ok: Boolean) {
        if (ev.answered) return
        ev.answered = true
        Core.send(p, Proto.obj("t" to "resume_answer", "xfer" to ev.xfer, "ok" to ok))
        apply(p, ev, ok)
    }

    /** Resume pressed on an interrupted card: same as answering "Continue" (works from either side). */
    fun continueNow(p: Peer, xfer: String) {
        p.events.value.filterIsInstance<ResumeEvent>().filter { it.xfer == xfer }.forEach { it.answered = true; Core.remove(p, it) }
        val title = read(outFile(xfer))?.optString("title") ?: inRecord(xfer)?.optString("title") ?: ""
        Core.send(p, Proto.obj("t" to "resume_answer", "xfer" to xfer, "ok" to true))
        apply(p, ResumeEvent(xfer, title), true)
    }

    /** The other device answered first. */
    fun onAnswer(p: Peer, j: JSONObject) {
        val ev = p.events.value.firstOrNull { it is ResumeEvent && it.xfer == j.optString("xfer") } as? ResumeEvent
        if (ev != null) { if (ev.answered) return; ev.answered = true }
        apply(p, ev ?: ResumeEvent(j.optString("xfer"), ""), j.optBoolean("ok"))
    }

    private fun apply(p: Peer, ev: ResumeEvent, ok: Boolean) {
        Core.remove(p, ev)
        val out = read(outFile(ev.xfer))
        if (!ok) {
            discard(ev.xfer)
            p.add(InfoEvent("Not continuing ${ev.title.ifEmpty { "the transfer" }}; the half-received file was removed"))
            return
        }
        if (out == null) return // we're the receiver: the sender sends a resume offer now
        if (Sender.resumeExisting(ev.xfer)) return
        val items = ArrayList<Src>()
        val a = out.optJSONArray("items") ?: JSONArray()
        for (k in 0 until a.length()) {
            val o = a.getJSONObject(k)
            val src = o.optString("src")
            items += if (src.startsWith("content://")) Src(o.optString("path"), o.optLong("size"), o.optLong("mtime"), o.optBoolean("dir"), Uri.parse(src))
            else Src(o.optString("path"), o.optLong("size"), o.optLong("mtime"), o.optBoolean("dir"), null, if (src.isNotEmpty()) File(src) else null)
        }
        Sender.enqueueResume(p, ev.xfer, out.optString("title"), items, out.optInt("chunk", 8 shl 20))
    }
}
