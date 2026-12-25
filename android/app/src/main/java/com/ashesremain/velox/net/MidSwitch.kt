package com.ashesremain.velox.net

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * A question in the chat about a running transfer: move it onto a faster link? Nothing changes without a yes, and the
 * file goes on meanwhile. v0.2.3: it shows in both chats; whoever answers first decides for both.
 */
class SwitchEvent(val xfer: String, val route: String, val text: String, override val time: Long = now(),
                  /** key to label, the first one highlighted: "yes", "one" (this transfer only), "auto", "no". */
                  val options: List<Pair<String, String>>, val id: String = java.util.UUID.randomUUID().toString().take(8), val remote: Boolean = false) : Event() {
    @Volatile var answered = false
}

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
 * Faster-link offers during a transfer (v0.2.2 rule: a question isn't forcing, so it may be asked any time, also when
 * the route was picked by hand; the route itself never changes without a yes). Asked when the transfer is under 40 MB/s
 * now, the other way is clearly faster, and enough is left to be worth the few seconds. After "Keep", the same transfer
 * may ask again about 2 minutes later if it's still slow.
 */
object MidSwitch {
    private const val FAST_ENOUGH = 320.0       // Mbit/s = 40 MB/s
    private const val MIN_GAIN = 1.25
    private const val MIN_LEFT_S = 30.0         // a switch costs ~10 s: not worth it near the end
    private const val AGAIN = 120_000L
    const val LEAVE = "leave_router"
    private val watched = ConcurrentHashMap.newKeySet<String>()
    /** Per transfer: not asked again before this. */
    private val notBefore = ConcurrentHashMap<String, Long>()
    /** Transfers already asked about once: the next time makes no sound. */
    private val heard = ConcurrentHashMap.newKeySet<String>()

    private class Offer(val route: String, val text: String, val options: List<Pair<String, String>>, val short: String)

    /** Watches a running transfer (sending: faster routes; sending or receiving: leaving the router while the phone hops). */
    fun watch(p: Peer, ev: TransferEvent) {
        if (!watched.add(ev.xfer)) return
        thread(isDaemon = true, name = "velox-midswitch") {
            try {
                while (!ev.finished && !ev.cancelled) {
                    Thread.sleep(2000)
                    if (ev.paused || ev.moving.isNotEmpty() || ev.startMs == 0L || now() - ev.startMs < 8000) { ev.liveMbps(); continue }
                    val v = ev.liveMbps()
                    if (now() < (notBefore[ev.xfer] ?: 0L) || p.events.value.any { it is SwitchEvent && it.xfer == ev.xfer }) continue
                    // A better link is on its way already, or this one was just made.
                    if (Mover.busy(ev.xfer)) { notBefore[ev.xfer] = now() + 15_000; continue }
                    val o = offer(p, ev, v) ?: continue
                    val s = SwitchEvent(ev.xfer, o.route, o.text, options = o.options)
                    p.add(s)
                    Core.send(p, Proto.obj("t" to "swq_show", "sid" to s.id, "xfer" to ev.xfer, "route" to o.route, "text" to o.text, "short" to o.short,
                        "sound" to (ev.xfer !in heard), "opts" to org.json.JSONArray(o.options.map { org.json.JSONArray(listOf(it.first, it.second)) })))
                    Alerts.question(p, s, o.short, sound = heard.add(ev.xfer))
                }
            } catch (e: Throwable) { Dbg.log("switch", e.toString()) }
            finally {
                watched.remove(ev.xfer)
                // A question about a transfer that's over means nothing any more.
                for (s in p.events.value.filterIsInstance<SwitchEvent>().filter { it.xfer == ev.xfer && !it.remote }) { s.answered = true; close(p, s); Core.send(p, Proto.obj("t" to "swq_done", "sid" to s.id)) }
                heard.remove(ev.xfer)
            }
        }
    }

    private fun offer(p: Peer, ev: TransferEvent, v: Double): Offer? {
        if (v <= 0 || v >= FAST_ENOUGH) return null                            // fast enough: never interrupt
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        if (left * 8.0 / (v * 1_000_000) < MIN_LEFT_S) return null
        if (Hop.hops(p)) {
            if (left < (1L shl 30)) return null
            val r = PhoneSwitch.chan(Hop.routerFreq()); val l = PhoneSwitch.chan(Hop.linkFreq(p))
            Dbg.log("switch", "${ev.title}: ${SpeedState.mb(v)} on the hotspot (channel $l) with the router on channel $r: asking to leave the router")
            return Offer(LEAVE, "Leave your router for this transfer? It's going at ${SpeedState.mb(v)}: this phone is on your router (channel $r) and on the hotspot (channel $l) at once, so it keeps jumping between them. " +
                "Usually faster without the router, but there's no internet on the phone until it's done.", listOf("yes" to "Yes, faster", "no" to "Keep the router"), "Leave your router for this transfer? Usually faster, but no internet on the phone until it's done")
        }
        if (!ev.mine || (ev.route.isNotEmpty() && ev.route != "router")) return null
        val best = Mover.known(p, true).filter { (r, m) -> r != "router" && m >= v * MIN_GAIN && !(r == "direct" && p.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) && !Mover.slowerHere(p, r) }
            .maxByOrNull { it.second } ?: return null
        val (r, m) = best
        val label = Proto.routeLabel(r)
        Dbg.log("switch", "${ev.title}: ${SpeedState.mb(v)} on ${Proto.routeLabel(ev.route)}; $label measured ${SpeedState.mb(m)}: asking")
        val off = if (Mover.costsInternet(p, r)) " ${p.name} is offline while it's on." else ""
        val short = "$label is about ${SpeedState.fmt(m / v).removeSuffix(".0")}× faster (${SpeedState.fmt(m / 8)} against ${SpeedState.fmt(v / 8)} MB/s)"
        val opts = when (p.manualRoute) {
            null -> listOf("yes" to "Switch", "no" to "Keep")
            // Your pick stays your pick: the move is for this transfer, unless you say otherwise.
            else -> listOf("one" to "Move this one", "auto" to "Use Auto from now on", "no" to "Keep the ${Proto.routeLabel(p.manualRoute!!).lowercase()}")
        }
        return Offer(r, "$short. ${ev.title} goes on meanwhile.$off", opts, short + off)
    }

    private fun close(p: Peer, s: SwitchEvent) { Core.remove(p, s); Alerts.doneQuestion(p) }

    /** The other device asks: the same question here; an answer goes back to it. */
    fun onShow(p: Peer, j: JSONObject) {
        val a = j.optJSONArray("opts") ?: return
        val s = SwitchEvent(j.optString("xfer"), j.optString("route"), j.optString("text"), options = (0 until a.length()).map { a.getJSONArray(it).let { o -> o.optString(0) to o.optString(1) } }, id = j.optString("sid"), remote = true)
        p.add(s); Alerts.question(p, s, j.optString("short").ifEmpty { s.text }, sound = j.optBoolean("sound"))
    }

    fun onAnswer(p: Peer, j: JSONObject) {
        val s = p.events.value.filterIsInstance<SwitchEvent>().firstOrNull { it.id == j.optString("sid") && !it.remote } ?: return
        p.add(InfoEvent("Answered on ${p.name}: ${s.options.firstOrNull { it.first == j.optString("key") }?.second ?: j.optString("key")}"))
        answer(p, s, j.optString("key"))
    }

    fun onDone(p: Peer, j: JSONObject) {
        val s = p.events.value.filterIsInstance<SwitchEvent>().firstOrNull { it.id == j.optString("sid") } ?: return
        s.answered = true; close(p, s)
    }

    /** From the notification's buttons. */
    fun answerById(id: String, key: String) {
        for (p in Core.peers.value) p.events.value.filterIsInstance<SwitchEvent>().firstOrNull { it.id == id }?.let { answer(p, it, key); return }
    }

    /** The user answered on this phone. */
    fun answer(p: Peer, s: SwitchEvent, key: String) {
        if (s.answered) return
        s.answered = true
        close(p, s)
        if (s.remote) { Core.sendAny(p, Proto.obj("t" to "swq_answer", "sid" to s.id, "key" to key)); return }
        Core.send(p, Proto.obj("t" to "swq_done", "sid" to s.id))
        // Kept with a pick by hand: not asked again in this transfer.
        notBefore[s.xfer] = if (key == "no" && p.manualRoute != null) Long.MAX_VALUE else now() + AGAIN
        val ev = p.events.value.filterIsInstance<TransferEvent>().firstOrNull { it.xfer == s.xfer } ?: return
        if (ev.finished) return
        val leave = s.route == LEAVE
        val label = if (leave) "the hotspot only" else Proto.routeLabel(s.route)
        if (key == "no") { p.add(InfoEvent(if (leave) "Keeping the router for ${ev.title}" else "Keeping ${ev.title} on ${Proto.routeLabel(ev.route)}")); return }
        if (key == "auto") { PhoneSwitch.setManual(p, "auto") }
        if (!leave) {
            val pick = p.manualRoute
            Mover.yes(p, ev, s.route)
            // "Move this one": when it's over, back to the route you picked.
            if (key == "one" && pick != null) thread(isDaemon = true, name = "velox-moved-one") {
                while (!ev.finished) Thread.sleep(1000)
                Thread.sleep(3000)
                if (p.manualRoute == pick && p.activeRoute == s.route && Core.activeBulk.get() == 0 && p.queue.isEmpty()) { Dbg.log("switch", "back to ${Proto.routeLabel(pick)}: only that transfer was moved"); PhoneSwitch.setManual(p, pick) }
            }
            return
        }
        val before = ev.liveMbps()
        p.add(InfoEvent("Moving ${ev.title} to $label…"))
        Sender.userPause(p, ev, true, moving = label)
        val until = now() + 15_000
        while (!Sender.isParked(ev.xfer) && !Receiver.isParked(ev.xfer) && !ev.finished && now() < until) Thread.sleep(300)
        if (ev.finished) return
        val ok = try {
            when {
                leave -> RouteSwitch.moveFully(p)
                else -> false
            }
        } catch (e: Throwable) { Dbg.log("switch", e.toString()); false }
        p.add(InfoEvent(if (ok) "Moved to $label" else if (leave) "Staying on the router as well" else "Couldn't set up $label; continuing over the router"))
        Core.awaitControl(p, 15_000)
        Sender.userPause(p, ev, false)
        if (ok) thread(isDaemon = true, name = "velox-moved") {
            Thread.sleep(20_000)
            if (!ev.finished && !ev.paused) Dbg.log("switch", "after moving to $label: ${SpeedState.mb(ev.liveMbps())} (before: ${SpeedState.mb(before)})")
            // The phone's own Wi-Fi went onto the hotspot for this transfer: back to the router when it's over.
            if (leave) {
                while (!ev.finished) Thread.sleep(2000)
                Thread.sleep(8_000)
                if (Core.activeBulk.get() == 0 && p.activeRoute == "hotspot") { p.add(InfoEvent("Done: back to your router")); Core.sendAny(p, Proto.obj("t" to "route_close")) }
            }
        }
    }
}
