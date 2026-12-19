package com.ashesremain.velox.net

import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** A question in the chat: move this transfer onto a faster link? (Switch / Keep) */
class SwitchEvent(val xfer: String, val route: String, val text: String, override val time: Long = now()) : Event() {
    @Volatile var answered = false
}

/**
 * Moving a running transfer onto a faster link (the agreed rule): only when it's slower than 40 MB/s now, the
 * other route measured clearly faster before (25% or more), and enough is left to be worth the switch. It asks
 * first, on the device that started the transfer; no answer means it carries on as it is.
 */
object MidSwitch {
    private const val FAST_ENOUGH = 320.0       // Mbit/s = 40 MB/s
    private const val MIN_GAIN = 1.25
    private const val MIN_LEFT_S = 30.0         // a switch costs ~15 s: not worth it near the end
    private const val FRESH = 7L * 86_400_000L
    private val watched = ConcurrentHashMap.newKeySet<String>()
    /** Transfers already asked about: asked once, never again (also after Keep). */
    private val asked = ConcurrentHashMap.newKeySet<String>()

    /** Watches a transfer this device is sending; asks once if a switch would clearly pay off. */
    fun watch(p: Peer, ev: TransferEvent) {
        if (ev.xfer in asked || !watched.add(ev.xfer)) return
        thread(isDaemon = true, name = "velox-midswitch") {
            try {
                while (!ev.finished && !ev.cancelled) {
                    Thread.sleep(2000)
                    if (ev.paused || ev.startMs == 0L || now() - ev.startMs < 8000) continue
                    val (route, mbps) = candidate(p, ev) ?: continue
                    asked.add(ev.xfer)
                    Dbg.log("switch", "${ev.title}: ${SpeedState.mb(ev.mbps())} on ${Proto.routeLabel(ev.route)}; ${Proto.routeLabel(route)} measured ${SpeedState.mb(mbps)}: asking")
                    p.add(SwitchEvent(ev.xfer, route,
                        "${Proto.routeLabel(route)} measured ${SpeedState.mb(mbps)} last time (${ev.title} is going at ${SpeedState.mb(ev.mbps())}). Switch? The transfer pauses for a few seconds."))
                    break
                }
            } catch (e: Throwable) { Dbg.log("switch", e.toString()) }
            finally { watched.remove(ev.xfer) }
        }
    }

    private fun candidate(p: Peer, ev: TransferEvent): Pair<String, Double>? {
        // A route picked by hand is never second-guessed (the golden rule).
        if (p.manualRoute != null) return null
        if (ev.route.isNotEmpty() && ev.route != "router") return null        // already on a fast link
        val v = ev.mbps()
        if (v <= 0 || v >= FAST_ENOUGH) return null                            // fast enough: never interrupt
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        if (left * 8.0 / (v * 1_000_000) < MIN_LEFT_S) return null
        val t = if (p.plat == "windows") SpeedState.table(p) else PhoneSwitch.table(p)
        var best: Pair<String, Double>? = null
        for (i in 0 until t.length()) {
            val o = t.optJSONObject(i) ?: continue
            val r = o.optString("route"); val m = o.optDouble("mbps")
            if (r == "router" || r.isEmpty() || !o.optBoolean("ok") || m < v * MIN_GAIN || now() - o.optLong("at") > FRESH) continue
            if (r == "direct" && p.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) continue
            if (best == null || m > best.second) best = r to m
        }
        return best
    }

    /** The user answered on this phone. */
    fun answer(p: Peer, s: SwitchEvent, yes: Boolean) {
        if (s.answered) return
        s.answered = true
        Core.remove(p, s)
        val ev = p.events.value.filterIsInstance<TransferEvent>().firstOrNull { it.xfer == s.xfer } ?: return
        if (ev.finished) return
        val label = Proto.routeLabel(s.route)
        if (!yes) { p.add(InfoEvent("Keeping ${ev.title} on the router")); return }
        p.add(InfoEvent("Moving ${ev.title} to $label…"))
        Sender.userPause(p, ev, true)
        val until = now() + 15_000
        while (!Sender.isParked(ev.xfer) && !ev.finished && now() < until) Thread.sleep(300)
        if (ev.finished) return
        val ok = try {
            when {
                p.plat == "windows" -> RouteSwitch.force(p, s.route)
                s.route == "direct" -> PhoneSwitch.activate(p)
                else -> PhoneSwitch.activateHotspot(p)
            }
        } catch (e: Throwable) { Dbg.log("switch", e.toString()); false }
        p.add(InfoEvent(if (ok) "Moved to $label" else "Couldn't set up $label; continuing over the router"))
        Sender.userPause(p, ev, false)
    }
}
