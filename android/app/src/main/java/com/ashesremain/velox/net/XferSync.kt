package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Both devices agree on every transfer after being apart. On each reconnect, each side lists its transfers with the
 * other that aren't delivered yet (paused, interrupted, waiting, or with a "Continue?" record); the other answers for
 * each: cancelled, done, still going, or unknown. A cancel made while the other device was away wins (its partial
 * file is already deleted), so the card says "Cancelled on DESKTOP-…" and nothing offers to continue it.
 */
object XferSync {
    fun run(p: Peer) {
        val ids = (p.events.value.filterIsInstance<TransferEvent>().filter { !(it.finished && it.ok) && !it.cancelled && !it.status.startsWith("Cancelled") && !it.status.startsWith("Can't continue") }.map { it.xfer } +
            Resume.idsFor(p.id)).distinct()
        if (ids.isEmpty()) return
        val f = CompletableFuture<JSONObject>()
        Core.pending["xfersync:" + p.id] = f
        try {
            if (!Core.send(p, Proto.obj("t" to "xfer_sync", "ids" to JSONArray(ids)))) return
            val r = try { f.get(4, TimeUnit.SECONDS) } catch (_: Exception) { null } ?: return
            val st = r.optJSONObject("states") ?: return
            for (x in st.keys()) apply(p, x, st.optString(x))
        } finally { Core.pending.remove("xfersync:" + p.id) }
    }

    fun onAsk(p: Peer, j: JSONObject) {
        val st = JSONObject()
        val a = j.optJSONArray("ids") ?: JSONArray()
        for (i in 0 until a.length()) { val x = a.optString(i); if (x.isNotEmpty()) st.put(x, stateOf(p, x)) }
        Core.send(p, Proto.obj("t" to "xfer_state", "states" to st))
    }

    private fun stateOf(p: Peer, x: String): String {
        val ev = p.events.value.filterIsInstance<TransferEvent>().firstOrNull { it.xfer == x }
        if (ev != null && (ev.cancelled || ev.status.startsWith("Cancelled"))) return "cancelled"
        if (ev != null && ev.finished && ev.ok) return "done"
        if (Resume.canContinue(x) || (ev != null && !ev.finished) || Sender.isBusy(x)) return "live"
        return "unknown"
    }

    private fun apply(p: Peer, x: String, state: String) {
        if (state != "cancelled" && state != "unknown" && state != "done") return
        val ev = p.events.value.filterIsInstance<TransferEvent>().firstOrNull { it.xfer == x }
        if (state == "done") {
            if (ev == null || !ev.mine || ev.ok) return
            Resume.deleteOut(x)
            ev.paused = false; ev.finished = true; ev.ok = true; ev.status = "Delivered"; ev.detail = "${p.name} has all of it"
            History.changed(p); Core.publish(); return
        }
        // This phone's own file, still in its hands: it waits for the connection, or it's being offered this very second. That the other one
        // doesn't know it yet is no reason to end it: it's offered, from the start if need be (v0.2.5.6; it was cancelled at 0 %).
        if (state == "unknown" && ev?.mine == true && (Sender.isBusy(x) || ev.shown() == 0L)) { Dbg.log("sync", "${ev.title}: not known on ${p.name} yet: it goes on"); return }
        Dbg.log("sync", "$x: $state on ${p.name}")
        Receiver.cancel(x, notify = false)
        Sender.cancelRemote(x, p.name)
        Resume.discard(x)
        for (r in p.events.value.filterIsInstance<ResumeEvent>().filter { it.xfer == x }) Core.remove(p, r)
        if (ev == null) return
        ev.cancelled = true; ev.paused = false
        ev.finished = true; ev.ok = false; if (ev.endMs == 0L) ev.endMs = now()
        ev.status = if (state == "cancelled") "Cancelled on ${p.name}" else "Can't continue: ${p.name} no longer has it"
        ev.detail = ""
        History.changed(p); Core.publish()
    }
}
