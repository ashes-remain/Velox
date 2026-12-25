package com.ashesremain.velox.net

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * The pace of a running transfer: one sample a second (for every decision about moving it), and a log line every 10 s
 * with what could slow it down: the Wi-Fi link's rate, the phone's temperature state, and whether the streams waited
 * for the network or for the storage.
 */
object Pace {
    private val on = ConcurrentHashMap.newKeySet<String>()

    fun start(p: Peer, ev: TransferEvent) {
        if (!on.add(ev.xfer)) return
        thread(isDaemon = true, name = "velox-pace") {
            try {
                var n = 0; var lastBytes = ev.shown(); var lastAt = now(); var net0 = ev.netNs.get(); var disk0 = ev.diskNs.get()
                while (!ev.finished) {
                    Thread.sleep(1000)
                    synchronized(ev.pace) {
                        ev.pace.addLast(longArrayOf(now(), ev.shown())); while (ev.pace.size > 90) ev.pace.removeFirst()
                    }
                    if (ev.paused || ev.startMs == 0L) { n = 0; lastBytes = ev.shown(); lastAt = now(); net0 = ev.netNs.get(); disk0 = ev.diskNs.get(); continue }
                    if (++n < 10) continue
                    n = 0
                    val t = now(); val b = ev.shown(); val dt = (t - lastAt).coerceAtLeast(1)
                    val net = ev.netNs.get() - net0; val disk = ev.diskNs.get() - disk0
                    val all = dt * 1_000_000.0 * ev.streams.coerceAtLeast(1)
                    val l = Platform.linkInfo()
                    Dbg.log("pace", "${SpeedState.mb((b - lastBytes).coerceAtLeast(0) * 8.0 / dt / 1000.0)} over ${Proto.routeLabel(ev.route)} · " +
                        "Wi-Fi link ${l.optInt("linkMbps") / 8} MB/s ${PhoneSwitch.bandText(l.optInt("freq"))} · phone ${heat()} · waiting for the network ${(net * 100 / all).toInt()} %, for the storage ${(disk * 100 / all).toInt()} %")
                    lastBytes = b; lastAt = t; net0 += net; disk0 += disk
                    Core.send(p, Proto.obj("t" to "xfer_disk", "xfer" to ev.xfer, "share" to ev.diskShare()))
                }
            } catch (e: Throwable) { Dbg.log("pace", e.toString()) } finally { on.remove(ev.xfer) }
        }
    }

    private fun heat(): String = if (android.os.Build.VERSION.SDK_INT < 29) "temperature unknown" else try {
        when ((Core.ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus) {
            0 -> "cool"; 1 -> "slightly warm"; 2 -> "warm (Android slows it a little)"; 3 -> "hot (Android slows it)"; else -> "very hot (Android slows it a lot)"
        }
    } catch (_: Exception) { "temperature unknown" }

    /** The speed over the last [ms] (Mbit/s); 0 when there's nothing to go by. */
    fun avg(ev: TransferEvent, ms: Long): Double = synchronized(ev.pace) {
        val last = ev.pace.lastOrNull() ?: return 0.0
        val first = ev.pace.firstOrNull { last[0] - it[0] <= ms } ?: return 0.0
        val dt = last[0] - first[0]
        if (dt < 1500) 0.0 else (last[1] - first[1]).coerceAtLeast(0) * 8.0 / dt / 1000.0
    }
}

/**
 * The file always gets there (v0.2.3). When both devices share a router, a file starts over it at once and the faster
 * link is set up next to it; once that link answers, the rest of the file moves over (about a second). What was picked
 * by hand gets two tries, then the fastest other way that costs nobody the internet, then the router. No question ever
 * holds a file. One round per transfer: after that it doesn't jump again unless the user asks.
 */
object Mover {
    private const val FAST_ENOUGH = 320.0          // 40 MB/s
    private const val BIG = 200L shl 20
    private const val DAY = 86_400_000L
    private val busy = ConcurrentHashMap.newKeySet<String>()
    /** A link is being set up for this transfer, or it's being moved: nothing else asks about it meanwhile. */
    fun busy(xfer: String) = xfer in busy

    /** Both devices reach each other through a router right now. */
    fun shared(p: Peer) = p.control != null && p.route == "router" && Proto.routeOf(p.control?.remoteIp) == "router"

    /** Using [route] would take a device off the internet (a PC on Wi-Fi only has to leave its router for Wi-Fi Direct). */
    fun costsInternet(p: Peer, route: String): Boolean = if (p.plat == "windows") route == "direct" && !p.cable else false

    private fun live(ev: TransferEvent) = !ev.finished && !ev.cancelled
    /** Files on their way with [p], or waiting to go on (v0.2.4: they hold the link; a paused one doesn't). */
    fun liveWith(p: Peer) = p.events.value.filterIsInstance<TransferEvent>().filter { live(it) && !(it.paused && it.moving.isEmpty()) }
    /** What the file goes on over right now, and only what's true (v0.2.4). */
    private fun over(p: Peer) = when {
        p.control == null -> "waiting for the connection"
        p.route == "router" -> "sending over the router"
        else -> "sending over ${Proto.routeLabel(p.route)}"
    }

    /**
     * Called before a job's data flows. True: go ahead with what there is (a fast link is up, or the router carries it
     * while a better link is made). False: no shared router; the caller sets the link up first, as before.
     */
    fun begin(p: Peer, job: OutgoingJob, left: Long): Boolean {
        val ev = job.ev
        if (p.control != null) Routes.remoteDone(p, "a new transfer starts")
        if (job.settled) return true
        val pick = p.manualRoute
        if (p.activeRoute != null && (pick == null || pick == p.activeRoute)) { PhoneSwitch.busy(); return true }
        if (p.activeRoute != null && PhoneSwitch.sameRouter(p)) { closeLink(p); Core.awaitControl(p, 10_000) }
        if (!shared(p)) return pick == "router" || (pick == null && p.control != null)
        Tdls.on(p, "sending")
        if (pick == "router") { job.settled = true; return true }
        if (pick == null) {
            if (left < BIG || !Core.ctx.prefs().getBoolean("auto_route", true)) return true
            job.settled = true
            work(ev) { auto(p, job) }
            return true
        }
        if (pick == "direct" && p.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) return true
        job.settled = true
        if (costsInternet(p, pick)) { busy += ev.xfer; try { picked(p, job, pick, left) } finally { busy -= ev.xfer } }   // it has to leave the router: the tries come first
        else work(ev) { picked(p, job, pick, left) }
        return true
    }

    private fun work(ev: TransferEvent, f: () -> Unit) {
        busy += ev.xfer
        thread(isDaemon = true, name = "velox-mover") {
            try { f() } catch (e: Throwable) { Dbg.log("mover", android.util.Log.getStackTraceString(e).take(2000)) } finally { busy -= ev.xfer }
        }
    }

    /** The line on the transfer's card, here and on the other device, with one button here. */
    fun note(p: Peer, ev: TransferEvent, text: String, act: String = "") {
        if (ev.moveNote == text && ev.moveAct == act) return
        ev.moveNote = text; ev.moveAct = act; Core.tick.value = now()
        if (text.isNotEmpty()) Dbg.log("mover", "${ev.title}: $text")
        Core.send(p, Proto.obj("t" to "xfer_note", "xfer" to ev.xfer, "text" to text))
    }

    /** Sets [route] up next to whatever is running. The reason of a failure is in [PhoneSwitch.lastFail]. */
    fun setup(p: Peer, route: String, quiet: Boolean, ev: TransferEvent? = null): Boolean {
        PhoneSwitch.lastFail = ""
        val t0 = now()
        val ok = try {
            if (p.plat == "windows") RouteSwitch.force(p, route, quiet)
            else PhoneSwitch.setUp(p, route, quiet) { ev?.setupRun = it }
        } catch (e: Throwable) { PhoneSwitch.lastFail = e.message ?: e.toString(); false } finally { ev?.setupRun = null }
        if (ok) p.linkMine = true
        Dbg.log("mover", "${Proto.routeLabel(route)} ${if (ok) "ready" else "not ready (${PhoneSwitch.lastFail.ifEmpty { "no reason given" }})"} after ${SpeedState.fmt((now() - t0) / 1000.0)} s")
        return ok
    }

    private fun closeLink(p: Peer) {
        if (p.plat == "windows") { Core.sendAny(p, Proto.obj("t" to "route_close")); Thread.sleep(500) } else PhoneSwitch.deactivate(p, say = false)
    }

    /** The route picked by hand: two tries (the second from scratch), then the fastest other way, then the router. */
    private fun picked(p: Peer, job: OutgoingJob, pick: String, left: Long) {
        val ev = job.ev
        val label = Proto.routeLabel(pick)
        val beside = !costsInternet(p, pick)
        var why = ""
        for (n in 1..2) {
            if (!live(ev)) return
            if (p.manualRoute != null && p.manualRoute != pick) { note(p, ev, ""); return }    // a newer pick counts (v0.2.4)
            note(p, ev, "Setting up $label${if (n == 2) " (second try)" else ""}…" + if (beside) " The file is already on its way over the router." else "", "skip")
            if (setup(p, pick, quiet = false, ev)) { arrived(p, job, pick, byItself = false); return }
            why = PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }
            // A second try can't help: you ended it, or there's no Wi-Fi to try with.
            if (Outcome.byUser(why) || ev.skipSetup || !Radios.wifiOn() || why.contains("no Wi-Fi card") || why.contains("disabled")) break
            if (n == 1) { Dbg.log("mover", "$label: once more, from scratch"); Thread.sleep(4000) }
        }
        ev.skipSetup = false
        if (why == "stopped" && p.manualRoute != pick) { note(p, ev, ""); return }
        val reason = why.removeSuffix(".")
        if (live(ev) && left >= BIG && !Outcome.byUser(why)) {
            // Step 2: the fastest other way Velox knows, if it costs nobody the internet and needs no one's tap.
            val o = known(p, ev.mine).filter { it.first != pick && it.first != "router" && !costsInternet(p, it.first) && (it.first == "direct" || quietHotspot(p)) }.maxByOrNull { it.second }
            val router = Pace.avg(ev, 8_000).takeIf { it > 0 } ?: known(p, ev.mine).firstOrNull { it.first == "router" }?.second ?: 0.0
            if (o != null && o.second > router * 1.25) {
                note(p, ev, "$label didn't work ($reason) · trying ${Proto.routeLabel(o.first)}", "skip")
                if (setup(p, o.first, quiet = true, ev)) {
                    arrived(p, job, o.first, byItself = true, prefix = "$label didn't work ($reason) · ", again = pick); return
                }
            }
        }
        if (!live(ev)) return
        Core.awaitControl(p, 10_000)
        note(p, ev, "$label didn't work ($reason) · ${over(p)}", "again:$pick")
    }

    /** Auto: over the router first; a faster link next to it when that's worth it, costs nobody the internet and needs no tap. */
    private fun auto(p: Peer, job: OutgoingJob) {
        val ev = job.ev
        // The router shows what it can do for about 5 s.
        val until = now() + 60_000
        while (live(ev) && (ev.startMs == 0L || ev.shown() <= ev.skipped) && now() < until) Thread.sleep(500)
        Thread.sleep(5500)
        if (!live(ev) || ev.route != "router" || p.manualRoute != null) return
        val v = Pace.avg(ev, 4_500)
        if (v <= 0 || v >= FAST_ENOUGH) { Dbg.log("mover", "${ev.title}: ${SpeedState.mb(v)} on the router: staying"); return }
        val left = ev.total - ev.shown()
        if (left * 8.0 / (v * 1e6) < 30) return
        val k = known(p, ev.mine).filter { it.first != "router" }
        var cand = k.filter { it.second > v * 1.25 }.maxByOrNull { it.second }?.first
        if (cand == null && k.none { it.first == "direct" } && !failedLately(p, "direct") && left >= BIG) cand = "direct"   // never measured: the transfer measures it
        if (cand == "hotspot" && !quietHotspot(p)) cand = k.firstOrNull { it.first == "direct" && it.second > v * 1.25 }?.first
        if (cand == null || costsInternet(p, cand)) return      // someone would lose the internet or have to tap: that's a question (MidSwitch)
        if (cand == "direct" && p.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) return
        if (slowerHere(p, cand)) { Dbg.log("mover", "${Proto.routeLabel(cand)} was slower than the router here in the last day: staying"); return }
        Dbg.log("mover", "${ev.title}: ${SpeedState.mb(v)} on the router; setting up ${Proto.routeLabel(cand)} next to it")
        if (!setup(p, cand, quiet = true, ev)) { if (!Outcome.byUser(PhoneSwitch.lastFail)) markFailed(p, cand); return }
        arrived(p, job, cand, byItself = true)
    }

    /** The link is up: the rest of the file goes over it. Moved by itself, it has to be faster than the router was. */
    private fun arrived(p: Peer, job: OutgoingJob, route: String, byItself: Boolean, prefix: String = "", again: String = "") {
        val ev = job.ev
        val label = Proto.routeLabel(route)
        val before = Pace.avg(ev, 10_000)
        if (!live(ev)) return
        note(p, ev, "Moving to $label…")
        Sender.move(p, ev, label, route)
        // Data flowing on the new link.
        val until = now() + 40_000
        while (live(ev) && now() < until && !(ev.route == route && ev.startMs > 0 && !ev.paused)) Thread.sleep(200)
        if (!live(ev)) { note(p, ev, ""); return }
        if (ev.route != route) { note(p, ev, prefix + "$label didn't carry the file · ${over(p)}", "again:$route"); return }
        for (i in 0 until 13) { Thread.sleep(1000); if (!live(ev)) return }
        val v = Pace.avg(ev, 10_000)
        fun mb(x: Double) = SpeedState.fmt(x / 8)
        val line = prefix + if (before > 0) "Moved to $label · ${mb(before)} → ${mb(v)} MB/s" else "On $label · ${mb(v)} MB/s"
        if (!byItself || before <= 0) { note(p, ev, line, if (again.isNotEmpty()) "again:$again" else "back"); return }
        if (v < before && ev.diskSlow()) { note(p, ev, "On $label · the storage is the slow part here", "back"); return }
        if (v < before) { back(p, ev, route, "Back on the router: $label was slower here (${mb(v)} against ${mb(before)} MB/s)"); return }
        note(p, ev, line, if (again.isNotEmpty()) "again:$again" else "back")
        // Good at first, bad later (someone walks away): under the router's speed for 15 s in a row → back, once.
        var low = 0
        while (live(ev) && ev.route == route && p.activeRoute == route) {
            Thread.sleep(1000)
            if (ev.paused) { low = 0; continue }
            if (p.manualRoute != null) return
            if (ev.diskSlow()) { low = 0; continue }
            low = if (Pace.avg(ev, 5_000) < before) low + 1 else 0
            if (low >= 15) { back(p, ev, route, "Back on the router: $label got slower than the router was (${mb(Pace.avg(ev, 5_000))} against ${mb(before)} MB/s)"); return }
        }
    }

    private fun back(p: Peer, ev: TransferEvent, route: String, line: String) {
        slowMark(p, route)
        note(p, ev, line)
        around(p, "the router") { closeLink(p) }
    }

    /**
     * Changes the link while files are on their way: they stop cleanly for a moment, the link changes, they go on over
     * whatever connects the two then.
     */
    fun around(p: Peer, label: String, change: () -> Unit) {
        val evs = p.events.value.filterIsInstance<TransferEvent>().filter { live(it) && it.startMs > 0 && !it.paused }
        for (e in evs) Sender.userPause(p, e, true, moving = label)
        // A file that hasn't moved for 10 s can't stop cleanly: nothing to wait for (v0.2.4).
        val until = now() + if (evs.isNotEmpty() && evs.all { Pace.avg(it, 10_000) <= 0.0 }) 1_500 else 12_000
        while (evs.any { live(it) && !Sender.isParked(it.xfer) && !Receiver.isParked(it.xfer) } && now() < until) Thread.sleep(200)
        try { change() } finally {
            Core.awaitControl(p, 20_000)
            for (e in evs) if (live(e)) Sender.userPause(p, e, false)
        }
    }

    /** Files still on the link that was used before: over to the one that's up now. */
    fun follow(p: Peer) { if (p.events.value.any { it is TransferEvent && live(it) && it.startMs > 0 && !it.paused && it.route != p.route }) around(p, Proto.routeLabel(p.route)) {} }

    /** A button on the card's line: skip the setup, go back to the router, or try the picked route again. */
    fun act(p: Peer, ev: TransferEvent) {
        val a = ev.moveAct
        when {
            a == "skip" -> { ev.skipSetup = true; note(p, ev, "Skipped · sending over the router"); Budget.stopRun(ev.setupRun); if (p.plat == "windows") Core.send(p, Proto.obj("t" to "route_skip")); Routes.skipJoin() }
            a == "back" -> { note(p, ev, "Moving to the router…"); PhoneSwitch.setManual(p, "router"); note(p, ev, "On the router (your pick)") }
            a.startsWith("again:") -> { val r = a.substringAfter(':'); val job = Sender.jobOf(ev.xfer) ?: return; if (!busy(ev.xfer)) work(ev) { picked(p, job, r, (ev.total - ev.shown()).coerceAtLeast(0)) } }
        }
    }

    /** "Yes" to a faster route during a transfer: set up next to it (or first, when that takes a device off its router). */
    fun yes(p: Peer, ev: TransferEvent, route: String) {
        val job = Sender.jobOf(ev.xfer) ?: return
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        if (!costsInternet(p, route)) { work(ev) { picked(p, job, route, left) }; return }
        busy += ev.xfer
        try {
            val label = Proto.routeLabel(route); val before = Pace.avg(ev, 10_000)
            var ok = false
            note(p, ev, "Moving to $label…")
            around(p, label) { ok = setup(p, route, quiet = false, ev) }
            if (!ok) { note(p, ev, "$label didn't work (${PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }}) · ${over(p)}", "again:$route"); return }
            for (i in 0 until 14) { Thread.sleep(1000); if (!live(ev)) return }
            note(p, ev, "Moved to $label · ${SpeedState.fmt(before / 8)} → ${SpeedState.fmt(Pace.avg(ev, 10_000) / 8)} MB/s", "back")
        } finally { busy -= ev.xfer }
    }

    // ---------------- what's known ----------------
    /** Good results no older than 7 days, in this transfer's direction where that's known: route to Mbit/s. */
    fun known(p: Peer, mine: Boolean): List<Pair<String, Double>> {
        val t = if (p.plat == "windows") SpeedState.table(p) else PhoneSwitch.table(p)
        val out = ArrayList<Pair<String, Double>>()
        for (i in 0 until t.length()) {
            val o = t.optJSONObject(i) ?: continue
            if (!o.optBoolean("ok") || now() - o.optLong("at") > 7 * DAY) continue
            val r = o.optString("route")
            val dir = if (p.plat == "windows") o.optDouble(if (mine) "phoneToPc" else "pcToPhone", 0.0) else Hosts.dir(p, r, mine)
            out += r to (if (dir > 0) dir else o.optDouble("mbps"))
        }
        return out.filter { it.second > 0 }
    }

    /** This phone gets onto that PC's hotspot (or that phone's) without anyone's tap: it did so last time. */
    private fun quietHotspot(p: Peer) = Core.ctx.prefs().getBoolean("hs_quiet_${p.id}", false)

    private fun key(p: Peer, r: String, k: String) = "${k}_${p.id}_${r}_${Beacon.wifiSsid()}"
    private fun slowMark(p: Peer, r: String) = Core.ctx.prefs().edit().putLong(key(p, r, "mvslow"), now()).apply()
    fun slowerHere(p: Peer, r: String) = now() - Core.ctx.prefs().getLong(key(p, r, "mvslow"), 0) < DAY
    private fun markFailed(p: Peer, r: String) = Core.ctx.prefs().edit().putLong(key(p, r, "mvfail"), now()).apply()
    private fun failedLately(p: Peer, r: String) = now() - Core.ctx.prefs().getLong(key(p, r, "mvfail"), 0) < DAY
    /** A test the user started says how it is now: what automatic moves learned about [p] is forgotten. */
    fun forget(p: Peer) { val pr = Core.ctx.prefs(); val e = pr.edit(); for (k in pr.all.keys) if (k.startsWith("mvslow_${p.id}") || k.startsWith("mvfail_${p.id}")) e.remove(k); e.apply() }
}
