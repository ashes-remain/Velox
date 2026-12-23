package com.ashesremain.velox.net

import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** A question in the chat about a running transfer: move it onto a faster link? Nothing changes without a yes. */
class SwitchEvent(val xfer: String, val route: String, val text: String, override val time: Long = now(),
                  val yes: String = "Switch", val no: String = "Keep") : Event() {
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
    private const val FRESH = 7L * 86_400_000L
    private const val AGAIN = 120_000L
    const val LEAVE = "leave_router"
    private val watched = ConcurrentHashMap.newKeySet<String>()
    /** Per transfer: not asked again before this. */
    private val notBefore = ConcurrentHashMap<String, Long>()

    private class Offer(val route: String, val text: String, val yes: String, val no: String)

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
                    val o = offer(p, ev, v) ?: continue
                    p.add(SwitchEvent(ev.xfer, o.route, o.text, yes = o.yes, no = o.no))
                }
            } catch (e: Throwable) { Dbg.log("switch", e.toString()) }
            finally {
                watched.remove(ev.xfer)
                // A question about a transfer that's over means nothing any more.
                for (s in p.events.value.filterIsInstance<SwitchEvent>().filter { it.xfer == ev.xfer }) Core.remove(p, s)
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
                "Usually faster without the router, but there's no internet on the phone until it's done.", "Yes, faster", "Keep the router")
        }
        if (!ev.mine || (ev.route.isNotEmpty() && ev.route != "router")) return null
        val t = if (p.plat == "windows") SpeedState.table(p) else PhoneSwitch.table(p)
        var best: Pair<String, Double>? = null
        for (i in 0 until t.length()) {
            val o = t.optJSONObject(i) ?: continue
            val r = o.optString("route"); val m = o.optDouble("mbps")
            if (r == "router" || r.isEmpty() || !o.optBoolean("ok") || m < v * MIN_GAIN || now() - o.optLong("at") > FRESH) continue
            if (r == "direct" && p.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) continue
            if (best == null || m > best.second) best = r to m
        }
        val (r, m) = best ?: return null
        Dbg.log("switch", "${ev.title}: ${SpeedState.mb(v)} on ${Proto.routeLabel(ev.route)}; ${Proto.routeLabel(r)} measured ${SpeedState.mb(m)}: asking")
        return Offer(r, "${Proto.routeLabel(r)} measured ${SpeedState.mb(m)} last time (${ev.title} is going at ${SpeedState.mb(v)}). Switch? The transfer pauses for a few seconds." +
            if (p.manualRoute != null) " It becomes your chosen route." else "", "Switch", "Keep")
    }

    /** The user answered on this phone. */
    fun answer(p: Peer, s: SwitchEvent, yes: Boolean) {
        if (s.answered) return
        s.answered = true
        notBefore[s.xfer] = now() + AGAIN
        Core.remove(p, s)
        val ev = p.events.value.filterIsInstance<TransferEvent>().firstOrNull { it.xfer == s.xfer } ?: return
        if (ev.finished) return
        val leave = s.route == LEAVE
        val label = if (leave) "the hotspot only" else Proto.routeLabel(s.route)
        if (!yes) { p.add(InfoEvent(if (leave) "Keeping the router for ${ev.title}" else "Keeping ${ev.title} on ${Proto.routeLabel(ev.route)}")); return }
        val before = ev.liveMbps()
        p.add(InfoEvent("Moving ${ev.title} to $label…"))
        Sender.userPause(p, ev, true, moving = label)
        val until = now() + 15_000
        while (!Sender.isParked(ev.xfer) && !Receiver.isParked(ev.xfer) && !ev.finished && now() < until) Thread.sleep(300)
        if (ev.finished) return
        val ok = try {
            when {
                leave -> RouteSwitch.moveFully(p)
                p.plat == "windows" -> RouteSwitch.force(p, s.route)
                s.route == "direct" -> PhoneSwitch.activate(p)
                else -> PhoneSwitch.activateHotspot(p)
            }
        } catch (e: Throwable) { Dbg.log("switch", e.toString()); false }
        // A yes on a hand-picked route: the new route is the pick now, on both devices.
        if (ok && !leave && p.manualRoute != null && p.manualRoute != s.route) { p.manualRoute = s.route; Core.publish() }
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
