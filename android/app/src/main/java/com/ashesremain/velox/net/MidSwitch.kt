package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Which channels a link and this phone's router are on. On both at once, with different channels, the radio hops between
 * them and neither gets its full speed (seen 23 Dec: 22.8 MB/s on a hotspot on 36 with the router on 132).
 */
object Hop {
    fun routerFreq() = Routes.routerFreq()
    fun linkFreq(p: Peer): Int = if (p.plat == "windows" && p.activeRoute == "hotspot") RouteSwitch.hotspotFreq() else p.linkFreq
    private fun same(a: Int, b: Int) = PhoneSwitch.chan(a) == PhoneSwitch.chan(b) && (a >= 4900) == (b >= 4900)
    /** This phone is on its router and on the PC's hotspot at once, on different channels. */
    fun hops(p: Peer): Boolean {
        if (p.plat != "windows" || p.activeRoute != "hotspot" || !RouteSwitch.sideBySide()) return false
        val r = routerFreq(); val l = linkFreq(p)
        return r > 0 && l > 0 && !same(r, l)
    }
    /** One log line at the start of every transfer over a fast link. */
    fun log(p: Peer) {
        if (p.activeRoute == null || p.route == "router") return
        val r = routerFreq(); val l = linkFreq(p)
        val how = if (r <= 0) "not on a router: no hopping" else if (l <= 0) "the link's channel isn't known" else if (same(r, l)) "same channel: no hopping" else "different channels: this phone hops"
        Dbg.log("channels", "this phone: router ${if (r > 0) PhoneSwitch.bandText(r) else "none"} · ${Proto.routeLabel(p.route)} ${if (l > 0) PhoneSwitch.bandText(l) else "unknown"} ($how)")
    }
}

/**
 * Questions about a running transfer. v0.2.4: they stand on the file's own card, make no sound, and hold nothing up.
 * Auto asks them when a faster route would cost somebody the internet (see [Auto] and [Mover]).
 */
object MidSwitch {
    /** Asks on the card and waits for the answer: its key, or "" (the file ended, or [ms] went by). */
    fun ask(p: Peer, ev: TransferEvent, text: String, options: List<Pair<String, String>>, ms: Long = Long.MAX_VALUE): String {
        val until = if (ms == Long.MAX_VALUE) ms else now() + ms
        while (ev.offer != null && !ev.finished && now() < until) Thread.sleep(500)       // one question at a time
        if (ev.finished || ev.cancelled) return ""
        val o = CardOffer(java.util.UUID.randomUUID().toString().take(8), text, options, false)
        ev.offer = o; Core.tick.value = now()
        Dbg.log("auto", "${ev.title}: asked: $text")
        val show = Proto.obj("t" to "offer_show", "xfer" to ev.xfer, "oid" to o.id, "text" to text, "opts" to JSONArray(options.map { JSONArray(listOf(it.first, it.second)) }))
        var sentOn: Any? = null
        while (!o.answer.isDone && !ev.finished && !ev.cancelled && now() < until) {
            // The other device shows it too, also when it was away for a moment.
            val c = p.control; if (c != null && c !== sentOn) { sentOn = c; Core.send(p, show) }
            try { o.answer.get(500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        }
        val key = o.answer.getNow(""); val there = o.id == lastThere
        ev.offer = null; Core.tick.value = now()
        Core.sendAny(p, Proto.obj("t" to "offer_done", "xfer" to ev.xfer, "oid" to o.id))
        if (key.isNotEmpty()) Dbg.log("auto", "${ev.title}: answered: ${options.firstOrNull { it.first == key }?.second ?: key} · on ${if (there) p.name else Core.myName}")
        return key
    }

    @Volatile private var lastThere = ""
    private fun event(p: Peer, xfer: String) = p.events.value.firstOrNull { it is TransferEvent && it.xfer == xfer } as? TransferEvent

    /** Tapped on this phone's card. */
    fun tap(p: Peer, ev: TransferEvent, key: String) {
        val o = ev.offer ?: return
        if (o.remote) { Core.sendAny(p, Proto.obj("t" to "offer_ans", "xfer" to ev.xfer, "oid" to o.id, "key" to key)); ev.offer = null; Core.tick.value = now() }
        else o.answer.complete(key)
    }

    fun onShow(p: Peer, j: JSONObject) {
        val ev = event(p, j.optString("xfer")) ?: return; val a = j.optJSONArray("opts") ?: return
        ev.offer = CardOffer(j.optString("oid"), j.optString("text"), (0 until a.length()).map { a.getJSONArray(it).let { o -> o.optString(0) to o.optString(1) } }, true); Core.tick.value = now()
    }
    fun onAnswer(p: Peer, j: JSONObject) { event(p, j.optString("xfer"))?.offer?.takeIf { it.id == j.optString("oid") && !it.remote }?.let { lastThere = it.id; it.answer.complete(j.optString("key")) } }
    fun onDone(p: Peer, j: JSONObject) { event(p, j.optString("xfer"))?.let { if (it.offer?.remote == true && it.offer?.id == j.optString("oid")) { it.offer = null; Core.tick.value = now() } } }

    // ---------------- this phone jumps between two channels ----------------
    private val watched = ConcurrentHashMap.newKeySet<String>()

    /** On the PC's hotspot and on the router at once, on two channels, and slow: leaving the router is offered, once. */
    fun watch(p: Peer, ev: TransferEvent) {
        if (p.plat != "windows" || !watched.add(ev.xfer)) return
        thread(isDaemon = true, name = "velox-hop") {
            try {
                while (!ev.finished && !ev.cancelled) {
                    Thread.sleep(2000)
                    if (ev.paused || ev.startMs == 0L || now() - ev.startMs < 8000 || !Hop.hops(p)) continue
                    val v = ev.liveMbps(); val left = (ev.total - ev.shown()).coerceAtLeast(0)
                    if (v <= 0 || v >= 320.0 || left < (1L shl 30) || left * 8.0 / (v * 1e6) < Auto.ASK_MIN_S) continue
                    val r = PhoneSwitch.chan(Hop.routerFreq()); val l = PhoneSwitch.chan(Hop.linkFreq(p))
                    val key = ask(p, ev, "Slow (${SpeedState.mb(v)}): ${Core.myName} is on the router (channel $r) and on the hotspot (channel $l) at once. Leave the router for this file? No internet on the phone until it's done.",
                        listOf("yes" to "Leave the router", "no" to "Stay on both"))
                    if (key == "yes") leave(p, ev, v)
                    return@thread
                }
            } catch (e: Throwable) { Dbg.log("switch", e.toString()) } finally { watched.remove(ev.xfer) }
        }
    }

    private fun leave(p: Peer, ev: TransferEvent, before: Double) {
        var ok = false
        Mover.note(p, ev, "Leaving the router for this file…")
        Mover.around(p, "the hotspot only") { ok = try { RouteSwitch.moveFully(p) } catch (e: Throwable) { Dbg.log("switch", e.toString()); false } }
        if (!ok) { Mover.note(p, ev, "Couldn't leave the router: going on as before"); return }
        Thread.sleep(15_000)
        if (!ev.finished) Mover.note(p, ev, "On the hotspot only · ${SpeedState.fmt(before / 8)} → ${SpeedState.fmt(ev.liveMbps() / 8)} MB/s")
        // The phone's own Wi-Fi went onto the hotspot for this file: back to the router when it's over.
        while (!ev.finished) Thread.sleep(2000)
        Thread.sleep(4_000)
        if (Core.activeBulk.get() == 0 && p.activeRoute == "hotspot") Core.sendAny(p, Proto.obj("t" to "route_close"))
    }
}
