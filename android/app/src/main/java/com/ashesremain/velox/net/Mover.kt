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
                var on = code(ev.route); var onFreq = 0
                var fresh = false; var best = 0.0; var low = 0; val told = HashSet<Long>()
                Dbg.log("pace", "${ev.title}: with ${p.name}, router: ${Beacon.wifiSsid().ifEmpty { if (Home.onRouter()) "name hidden by Android" else "none" }} · ${Platform.shape(Platform.full())}")
                val secs = ArrayList<Pair<Long, Double>>(); var before = ev.shown(); var beforeAt = now()
                var n = 0; var lastBytes = ev.shown(); var lastAt = now(); var net0 = ev.netNs.get(); var disk0 = ev.diskNs.get()
                while (!ev.finished) {
                    Thread.sleep(1000)
                    // The file goes another way now: the route it left gets its own part of it (v0.2.5.3).
                    val r = code(ev.route)
                    if (r != on) { ev.turns++; left(p, ev, on, onFreq); on = r; fresh = true; best = 0.0; low = 0 }
                    (now() to ev.shown()).let { (t, b) -> if (!ev.paused && ev.startMs > 0 && t > beforeAt) secs += r to (b - before).coerceAtLeast(0) / 1000.0 / (t - beforeAt); before = b; beforeAt = t }
                    Hop.linkFreq(p).let { if (it > 0 && r != 0L) onFreq = it }
                    synchronized(ev.pace) {
                        val odd = ev.paused || ev.startMs == 0L || now() < ev.settleAt || ev.setupRun != null
                        ev.pace.addLast(longArrayOf(android.os.SystemClock.elapsedRealtime(), ev.shown(), r, if (odd) 1 else 0)); while (ev.pace.size > 90) ev.pace.removeFirst()
                    }
                    if (ev.paused || ev.startMs == 0L) { n = 0; lastBytes = ev.shown(); lastAt = now(); net0 = ev.netNs.get(); disk0 = ev.diskNs.get(); continue }
                    // A line never spans two routes (v0.2.5.4).
                    if (fresh) { fresh = false; n = 0; lastBytes = ev.shown(); lastAt = now(); net0 = ev.netNs.get(); disk0 = ev.diskNs.get(); continue }
                    // The speed watcher, as a practice run (v0.2.5.4): it only writes down what it would have done.
                    val v5 = avg(ev, 5_000)
                    if (ev.mine && !Governor.on(p) && p.manualRoute == null && now() >= ev.settleAt + 10_000 && now() - ev.startMs > 15_000 && v5 > 0) {
                        best = maxOf(best, avg(ev, 10_000)); low = if (v5 < best * 0.8 && !ev.diskSlow()) low + 1 else 0
                        val rest = (ev.total - ev.shown()).coerceAtLeast(0)
                        if (low == 15 && told.add(r)) {
                            val o = listOfNotNull(Auto.free(p, true, name(r)), if (r != 0L) Auto.know(p, "router", true).takeIf { it > 0 }?.let { Auto.Way("router", it, true, false, 1.0) } else null).filter { it.route != name(r) }.maxByOrNull { it.mbps }
                            Dbg.log("auto", "speed watcher (only noted): ${p.nameOf(name(r))} fell from ${SpeedState.mb(best)} to ${SpeedState.mb(v5)} for 15 s · ${Platform.size(rest)} left · storage ${ev.diskShare()} % · " + (if (o == null) "no other route known" else "would look at ${p.nameOf(o.route)} (${SpeedState.mb(o.mbps)}), saving ${Auto.time(Auto.saves(v5, rest, o.mbps, o.setupS).coerceAtLeast(0.0))}"))
                        }
                    }
                    if (++n < 10) continue
                    n = 0
                    val t = now(); val b = ev.shown(); val dt = (t - lastAt).coerceAtLeast(1)
                    val net = ev.netNs.get() - net0; val disk = ev.diskNs.get() - disk0
                    val all = dt * 1_000_000.0 * ev.streams.coerceAtLeast(1)
                    val l = Platform.linkInfo()
                    Dbg.log("pace", "${SpeedState.mb((b - lastBytes).coerceAtLeast(0) * 8.0 / dt / 1000.0)} over ${ev.via} · " +
                        "${if (ev.route == "router") "Wi-Fi link" else "link to the router"} ${l.optInt("linkMbps") / 8} MB/s ${PhoneSwitch.bandText(l.optInt("freq"))} · phone ${heat()} · waiting for the network ${(net * 100 / all).toInt().coerceAtMost(100)} %, for the storage ${(disk * 100 / all).toInt().coerceAtMost(100)} %" +
                        (if (l.optInt("rssi") != 0) " · signal ${l.optInt("rssi")} dBm" else ""))
                    lastBytes = b; lastAt = t; net0 += net; disk0 += disk
                    Core.send(p, Proto.obj("t" to "xfer_disk", "xfer" to ev.xfer, "share" to ev.diskShare()))
                }
                if (secs.size > 3) Dbg.log("pace", "${ev.title}: ${if (ev.mine) "${Core.myName} → ${p.name}" else "${p.name} → ${Core.myName}"}, ${perSecond(secs) { p.nameOf(name(it)) }} · waiting for the storage ${ev.diskShare()} % here${if (ev.otherDisk > 0) ", ${ev.otherDisk} % there" else ""}")
            } catch (e: Throwable) { Dbg.log("pace", e.toString()) } finally { on.remove(ev.xfer) }
        }
    }

    /** Every second's speed of a run in one line (v0.2.5.5); a long one in steps, so the line stays under 120 numbers. A change of route is named. */
    fun perSecond(l: List<Pair<Long, Double>>, name: (Long) -> String): String {
        val step = (l.size + 119) / 120; val out = StringBuilder(if (step == 1) "MB/s each second:" else "MB/s every $step s:"); var on = -1L
        for (c in l.chunked(step)) { if (c[0].first != on) { on = c[0].first; out.append(" [").append(name(on)).append("]") }; out.append(' ').append(SpeedState.short(c.map { it.second }.average())) }
        return out.toString()
    }

    private fun heat(): String = if (android.os.Build.VERSION.SDK_INT < 29) "temperature unknown" else try {
        when ((Core.ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus) {
            0 -> "cool"; 1 -> "slightly warm"; 2 -> "warm (Android slows it a little)"; 3 -> "hot (Android slows it)"; else -> "very hot (Android slows it a lot)"
        }
    } catch (_: Exception) { "temperature unknown" }

    /** After a move the old link's last pieces and the new one's first seconds say nothing yet. */
    const val SETTLE_MS = 5_000L
    private fun code(route: String) = when (route) { "direct" -> 1L; "hotspot" -> 2L; else -> 0L }
    private fun name(c: Long) = when (c) { 1L -> "direct"; 2L -> "hotspot"; else -> "router" }
    private fun left(p: Peer, ev: TransferEvent, c: Long, freq: Int) {
        if (ev.diskSlow() || !ev.mine) return
        val s = steadyOf(synchronized(ev.pace) { ev.pace.toList() }.filter { it[2] == c })
        if (s.mbps > 0) { Dbg.log("auto", "${ev.title}: ${p.nameOf(name(c))} did ${SpeedState.mb(s.mbps)} before it moved"); if (c == 0L) ev.routerDid = s.mbps; Auto.note(p, if (name(c) == ev.route) ev.learnRoute else name(c), true, s.mbps, if (s.secs >= 10) Auto.Say.ALL else Auto.Say.GAP, freq) }
    }

    /** [mbps] 0: too short to say. [secs]: how much of it ran at that speed. */
    class Steady(val mbps: Double, val secs: Double)
    /**
     * The speed once it was running (Mbit/s), without the slow start (v0.2.5.2): from the first moment near its best on, pauses
     * left out. Only what ran since the last change of route (v0.2.5.3): before, Wi-Fi Direct's speed was put down for the router.
     * A sample: time, bytes there, route, 1 = says nothing (paused, just moved, a link being set up next to it).
     */
    fun steadyOf(a: List<LongArray>): Steady {
        val none = Steady(0.0, 0.0); val on = a.lastOrNull()?.get(2) ?: return none
        val b = a.drop(a.indexOfLast { it[2] != on } + 1)
        val r = b.zipWithNext { x, y -> val dt = y[0] - x[0]; if (dt <= 0 || x[3] + y[3] > 0) null else (y[1] - x[1]).coerceAtLeast(0) * 8.0 / dt / 1000.0 to dt / 1000.0 }.filterNotNull()
        if (r.size < 5) return none
        val w = r.map { it.first }.windowed(3) { it.average() }; val top = w.max(); if (top <= 0) return none
        val k = r.drop(w.indexOfFirst { it >= top * 0.85 }).filter { it.first >= top * 0.5 }
        return if (k.size >= 3) Steady(k.map { it.first }.average(), k.sumOf { it.second }) else none
    }
    fun steady(ev: TransferEvent) = steadyOf(synchronized(ev.pace) { ev.pace.toList() })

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
    private const val BIG = 200L shl 20
    /** Smaller than this, nothing can save 5 seconds. */
    private const val SMALL = 30L shl 20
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
    private fun over(p: Peer, ev: TransferEvent? = null) = when {
        p.control == null -> "waiting for the connection"
        // The route its data really runs on (v0.2.5.5): the connection can still stand on the link that has just failed.
        (ev?.route?.ifEmpty { null } ?: p.route) == "router" -> if (ev != null) "going over the router (slower)" else "sending over the router"
        else -> "sending over ${ev?.via ?: p.linkLabel}"
    }

    /** The second round after three failed tries (v0.2.5.5): this long after them, once per file, when it still saves this many seconds. */
    const val LATER_MS = 120_000L
    const val LATER_SAVES = 60.0
    /** Worth another round? [v] what the file does now, [m] the other route (0: not known, then a usual fast link), Mbit/s. */
    fun worthLater(left: Long, v: Double, m: Double, setupS: Double) = v > 0 && Auto.saves(v, left, if (m > 0) m else Auto.SLOW, setupS) >= LATER_SAVES

    /**
     * [route] failed for [ev]: says so, and what the file goes over meanwhile; two minutes later one more round ([round]), or at
     * once with "Try now". Pause, Cancel, Skip or another pick ends the waiting. True: the round got it onto the link (or it's over).
     */
    private fun later(p: Peer, ev: TransferEvent, route: String, why: String, mbps: Double, pick: String?, prefix: String = "", round: () -> Boolean): Boolean {
        val label = p.nameOf(route)
        fun worth() = live(ev) && worthLater((ev.total - ev.shown()).coerceAtLeast(0), Pace.avg(ev, 8_000), mbps, Auto.start(p, route))
        val failed = prefix + "$label didn't work${if (why.isEmpty()) "" else " ($why)"} · "
        if (!worth()) { if (live(ev)) note(p, ev, failed + over(p, ev), "again:$route"); return false }
        note(p, ev, failed + over(p, ev) + " · trying again in 2 min", "now:$route")
        Dbg.log("mover", "${ev.title}: one more round for $label in 2 min")
        ev.tryNow = false; busy -= ev.xfer
        val until = now() + LATER_MS
        try {
            while (now() < until && !ev.tryNow) {
                Thread.sleep(300)
                if (!live(ev)) return true
                val who = if (ev.byHand) "paused by hand" else if (p.manualRoute != pick) "another route was picked" else if (p.activeRoute != null) "another link is up" else ""
                if (who.isNotEmpty()) { Dbg.log("mover", "${ev.title}: no second round for $label, $who"); if (ev.moveAct == "now:$route") note(p, ev, ""); return true }
            }
        } finally { busy += ev.xfer }
        val byYou = ev.tryNow; ev.tryNow = false
        if (!byYou && !worth()) { Dbg.log("mover", "${ev.title}: no second round for $label, it wouldn't save a minute any more"); note(p, ev, failed + over(p, ev), "again:$route"); return true }
        note(p, ev, "Setting up $label again…", "skip")
        return round()
    }

    /**
     * Called before a job's data flows. True: go ahead with what there is (a fast link is up, or the router carries it
     * while a better link is made). False: no shared router; the caller sets the link up first, as before.
     */
    fun begin(p: Peer, job: OutgoingJob, left: Long): Boolean {
        val ev = job.ev
        if (p.control != null) Routes.remoteDone(p, "a new transfer starts")
        // The link it ran on is gone (v0.2.5.4): the rules start again for the rest of the file, twice at most.
        if (job.settled && job.cuts > job.cutsSeen && p.activeRoute == null && p.manualRoute == null && job.again < 2 && left >= BIG) { job.again++; job.settled = false; Dbg.log("auto", "${ev.title}: its link is gone, so Auto looks again") }
        job.cutsSeen = job.cuts
        if (job.settled) return true
        val pick = p.manualRoute
        val gov = Governor.on(p)
        val auto = (if (gov) Governor.waiting(p, ev) >= SMALL / 3 else left >= SMALL) && Core.ctx.prefs().getBoolean("auto_route", true)
        // Two phones, both with the Governor (v0.2.5.8): one thing looks after the file from its first byte to its last.
        if (gov && pick == null && p.control != null && (p.activeRoute != null || shared(p))) {
            job.settled = true; if (p.activeRoute != null) PhoneSwitch.busy() else Tdls.on(p, "sending")
            if (auto || p.activeRoute != null) thread(isDaemon = true, name = "velox-gov-${ev.xfer.take(4)}") { Dbg.with(p); try { Governor.look(p, job) } catch (e: Throwable) { Dbg.log("auto", android.util.Log.getStackTraceString(e).take(2000)) } }
            return true
        }
        if (pick == null && auto) onceMore(p, job)
        if (p.activeRoute != null && (pick == null || pick == p.activeRoute)) {
            PhoneSwitch.busy()
            if (pick == null && auto) { job.settled = true; work(p, ev) { onLink(p, job) } }
            return true
        }
        if (p.activeRoute != null && PhoneSwitch.sameRouter(p)) { closeLink(p); Core.awaitControl(p, 10_000) }
        if (!shared(p)) return pick == "router" || (pick == null && p.control != null)
        Tdls.on(p, "sending")
        if (pick == "router") {
            // Your pick: Velox only asks, quietly, and not at all when the route is kept for this device.
            job.settled = true
            if (auto && !Visit.isKept(p)) work(p, ev) { look(p, job, mine = true) }
            return true
        }
        if (pick == null) {
            if (!auto) return true
            job.settled = true
            auto(p, job, left)
            return true
        }
        if (pick == "direct" && p.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) return true
        job.settled = true
        if (costsInternet(p, pick)) { busy += ev.xfer; try { picked(p, job, pick, left) } finally { busy -= ev.xfer } }   // it has to leave the router: the tries come first
        else work(p, ev) { picked(p, job, pick, left) }
        return true
    }

    /** The link a file runs on goes away without a break (the file just goes on over the router): Auto looks again too. */
    private fun onceMore(p: Peer, job: OutgoingJob) {
        if (job.watched) return
        job.watched = true
        thread(isDaemon = true, name = "velox-once-more") {
            Dbg.with(p); val ev = job.ev; var was = ""
            while (live(ev)) {
                Thread.sleep(1000)
                val r = if (ev.startMs > 0 && !ev.paused) ev.route else continue
                if (was != "" && was != "router" && r == "router" && p.activeRoute == null && p.manualRoute == null && !busy(ev.xfer) && job.again < 2 && ev.total - ev.shown() >= BIG && !job.home) {
                    job.again++; Dbg.log("auto", "${ev.title}: the ${p.nameOf(was)} link is gone and it runs over the router: Auto looks again")
                    work(p, ev) { look(p, job) }
                }
                was = r
            }
        }
    }

    private fun work(p: Peer, ev: TransferEvent, f: () -> Unit) {
        busy += ev.xfer
        thread(isDaemon = true, name = "velox-mover-${ev.xfer.take(4)}") {
            Dbg.with(p)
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
    fun setup(p: Peer, route: String, quiet: Boolean, ev: TransferEvent? = null, host: String? = null): Boolean {
        PhoneSwitch.lastFail = ""
        val t0 = now()
        Sender.thin(p, true)
        val ok = try {
            if (!Trust.awaitOpen(p, "a faster link", ms = 120_000)) throw IllegalStateException("${p.name} hasn't accepted this phone yet")
            if (p.plat == "windows") RouteSwitch.force(p, route, quiet)
            else PhoneSwitch.setUp(p, route, quiet, ev?.mine, host) { ev?.setupRun = it }
        } catch (e: Throwable) { PhoneSwitch.lastFail = e.message ?: e.toString(); false } finally { ev?.setupRun = null }
        if (ok) p.linkMine = true else Sender.thin(p, false)
        Dbg.log("mover", "${p.nameOf(route)} ${if (ok) "ready" else "not ready (${PhoneSwitch.lastFail.ifEmpty { "no reason given" }})"} after ${SpeedState.fmt((now() - t0) / 1000.0)} s")
        return ok
    }

    private fun closeLink(p: Peer) {
        if (p.plat == "windows") { Core.sendAny(p, Proto.obj("t" to "route_close")); Thread.sleep(500) } else PhoneSwitch.deactivate(p, say = false)
    }

    /** The route picked by hand: two tries (the second from scratch), then the fastest other way, then the router. */
    private fun picked(p: Peer, job: OutgoingJob, pick: String, left: Long, move: Boolean = false) {
        val ev = job.ev
        val label = p.nameOf(pick)
        val beside = !costsInternet(p, pick)
        var why = ""
        // Three tries for Wi-Fi Direct (v0.2.5.5), and a link that comes up and carries nothing is a failed one. A hotspot asks somebody
        // to tap, so it gets two.
        val tries = if (pick == "direct") 3 else 2
        for (n in 1..tries) {
            if (!live(ev)) return
            if (!move && p.manualRoute != null && p.manualRoute != pick) { note(p, ev, ""); return }    // a newer pick counts (v0.2.4)
            note(p, ev, "Setting up $label${if (n == 1) "" else if (n == 2) " (second try)" else " (third try)"}…" + if (beside) " The file is already on its way over the router." else "", "skip")
            why = if (setup(p, pick, quiet = false, ev)) { if (n == 1 && !move) ev.startFor = pick; arrived(p, job, pick, byItself = false) ?: return }
                else PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }
            // A second try can't help: you ended it, or there's no Wi-Fi to try with.
            if (Outcome.byUser(why) || ev.skipSetup || !Radios.wifiOn() || why.contains("no Wi-Fi card") || why.contains("disabled")) break
            if (n < tries) { Dbg.log("mover", "$label: once more, from scratch ($why)"); Thread.sleep(4000) }
        }
        ev.skipSetup = false
        if (why == "stopped" && p.manualRoute != pick) { note(p, ev, ""); return }
        val reason = why.removeSuffix(".")
        if (!live(ev)) return
        Core.awaitControl(p, 10_000)
        // Ended by you, or it would need somebody's tap again: said, and only the button is left.
        if (Outcome.byUser(why) || left < BIG || !(pick == "direct" || quietHotspot(p)) || !Radios.wifiOn()) { note(p, ev, "$label didn't work ($reason) · ${over(p, ev)}", "again:$pick"); return }
        // The route you picked stays your pick (v0.2.5.5): it's tried again by itself, and a faster other one is only offered.
        val o = known(p, ev.mine).filter { it.first != pick && it.first != "router" && !costsInternet(p, it.first) && (it.first == "direct" || quietHotspot(p)) }.maxByOrNull { it.second }
        val router = Pace.avg(ev, 8_000).takeIf { it > 0 } ?: known(p, ev.mine).firstOrNull { it.first == "router" }?.second ?: 0.0
        if (o != null && router > 0 && o.second > router * 1.25) thread(isDaemon = true, name = "velox-offer") { Dbg.with(p); offer(p, job, Auto.Way(o.first, o.second, true, false, Auto.start(p, o.first)), router, mine = true) }
        val m = known(p, ev.mine).firstOrNull { it.first == pick }?.second ?: 0.0
        later(p, ev, pick, reason, m, p.manualRoute) {
            val w = if (setup(p, pick, quiet = false, ev)) arrived(p, job, pick, byItself = false) else PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }
            if (w != null && live(ev)) { Core.awaitControl(p, 10_000); note(p, ev, "$label didn't work (${w.removeSuffix(".")}) · ${over(p, ev)}", "again:$pick") }
            w == null
        }
    }

    // ---------------- Auto, in four steps (see Auto.kt for the numbers) ----------------
    /** Before the first byte: with a history of these two here it's a sum; without one the router shows what it does. */
    private fun auto(p: Peer, job: OutgoingJob, left: Long) {
        val ev = job.ev
        if (left >= Auto.TEST_FIRST && Auto.know(p, "direct", true) <= 0 && Auto.know(p, "hotspot", true) <= 0) {
            work(p, ev) {
                free(ev) {
                    if (MidSwitch.ask(p, ev, "These two haven't been tested here yet. Test first (about 2 minutes)?", listOf("test" to "Test first", "no" to "Just send"), 20_000) == "test") testFirst(p, ev)
                }
                look(p, job)
            }
            return
        }
        val v = Auto.know(p, "router", true); val w = Auto.free(p, true)
        // Two phones, a big file (v0.2.5, the owner's rule): it runs over the router from the first second, and Wi-Fi Direct is
        // made in the same moment. If that fails, nothing was lost.
        if (w?.route == "direct" && left >= BIG && (p.plat != "windows" || p.cable)) {
            val fast = Auto.fastRouter(p, true)
            if (v > 0 && w.known && w.mbps < v * Auto.EQUAL) { job.same = true; Dbg.log("auto", "${ev.title}: the router does ${SpeedState.mb(v)} here, Wi-Fi Direct ${SpeedState.mb(w.mbps)}: about the same, so it stays there") }
            else if (fast > 0 && w.mbps < fast * Auto.EQUAL) Dbg.log("auto", "${ev.title}: the router does ${SpeedState.mb(fast)} here: no Wi-Fi Direct for it")
            else {
                Dbg.log("auto", "${ev.title}: ${Platform.size(left)} · starts over the router${if (v > 0) " (${SpeedState.mb(v)})" else ""}, and ${p.nameOf("direct")} is set up at once${if (w.mbps > 0) " (expected ${SpeedState.mb(w.mbps)}, ${if (w.known) "history" else "guess"})" else ""}")
                work(p, ev) { go(p, job, w, v) }
                return
            }
        }
        if (v > 0 && w != null && w.known && weigh(p, ev, v, w, left, how = "known") == "go") {
            // A PC that has to leave the router ("Always") can't carry the file over it at the same time.
            if (costsInternet(p, w.route)) first(p, job, w, v) else work(p, ev) { go(p, job, w, v) }
            return
        }
        val c = Auto.paid(p, true)
        if (v > 0 && c != null && c.known && !p.stayPicked && weigh(p, ev, v, c, left, how = "known") == "ask") { work(p, ev) { free(ev) { offer(p, job, c, v) } }; return }
        work(p, ev) { look(p, job) }
    }

    /** The fast link first, and the whole file over it: only for one that takes a device off the router ("Always"). */
    private fun first(p: Peer, job: OutgoingJob, w: Auto.Way, v: Double) {
        val ev = job.ev; val ready = java.util.concurrent.CountDownLatch(1)
        work(p, ev) { try { go(p, job, w, v) { ready.countDown() } } finally { ready.countDown() } }
        ready.await(60_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /** Waits until data flows, then 5 s more, and looks until two looks agree (10 s at most). The speed, or 0. */
    private fun watch5(ev: TransferEvent): Double {
        val until = now() + 60_000
        while (live(ev) && (ev.startMs == 0L || ev.paused || ev.shown() <= ev.skipped) && now() < until) Thread.sleep(200)
        val t0 = now(); val looks = ArrayList<Double>()
        Thread.sleep(Auto.LOOK_MS)
        while (live(ev) && !ev.paused) {
            Pace.avg(ev, 2_500).let { if (it > 0) looks += it }
            if (Auto.settled(looks) != null || now() - t0 >= Auto.LOOK_MS + Auto.MORE_MS) break
            Thread.sleep(1000)
        }
        if (!live(ev) || ev.paused || looks.isEmpty()) return 0.0
        val v = Auto.settled(looks) ?: looks.takeLast(2).min()
        Dbg.log("auto", "${ev.title}: ${ev.via} ${SpeedState.mb(v)} (looks: ${looks.joinToString(", ") { Auto.mb(it) }})")
        return v
    }

    /** Step 2 without a history: the router's 5 seconds, then the table. [mine]: Router was picked by hand, so only a question. */
    private fun look(p: Peer, job: OutgoingJob, mine: Boolean = false, skip: String = "", was: Double = 0.0, again: Boolean = true) {
        val ev = job.ev
        val v = watch5(ev)
        if (v <= 0 || ev.route != "router" || p.manualRoute != (if (mine) "router" else null)) return
        // A test of the last hour says the two are about the same (v0.2.5.4; 28 Dec, S9 Ultra → A15: 22 MB/s in the first seconds, 39.8 right
        // before it moved for nothing): one slow look isn't enough. Once more in 5 s, and only what's slow then counts.
        if (!mine && again && job.same && skip.isEmpty()) {
            val k = Auto.know(p, "router", true)
            if (k > 0 && v * Auto.EQUAL < k) { Dbg.log("auto", "${ev.title}: ${SpeedState.mb(v)}, though the router does ${SpeedState.mb(k)} here: looking once more before anything moves"); Thread.sleep(5_000); look(p, job, again = false); return }
        }
        Auto.note(p, "router", true, v, Auto.Say.GAP)
        if (ev.diskSlow()) { Dbg.log("auto", "${ev.title}: ${SpeedState.mb(v)}, and the storage is the slow part: staying"); return }
        // It was better than the router after all: back onto it.
        val no = if (was > v * Auto.EQUAL) "" else skip
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        val w = Auto.free(p, true, no); val c = Auto.paid(p, true, no)
        // Never by the number alone (v0.2.5.2; seen 27 Dec: the hotspot was offered though Wi-Fi Direct did the same and costs nobody
        // the internet): what costs nothing comes first, the other only when it's clearly faster.
        if (mine) {
            val it = if (w != null && (c == null || !Auto.clearly(left, c, w))) w else c ?: return
            if (weigh(p, ev, v, it, left, how = "after 5 s", mine = true) != "stay") free(ev) { offer(p, job, it, v, mine = true) }
            return
        }
        if (w == null && c == null) { Dbg.log("auto", "${ev.title}: router ${SpeedState.mb(v)}, and no other route between these two right now"); return }
        if (w != null && weigh(p, ev, v, w, left, how = "after 5 s") == "go") { go(p, job, w, v); return }
        if (c != null && !p.stayPicked && weigh(p, ev, v, c, left, how = "after 5 s") == "ask") free(ev) { offer(p, job, c, v) }
    }

    /** A link is open already: the file starts on it, and it gets the same 5 seconds. */
    private fun onLink(p: Peer, job: OutgoingJob) {
        val ev = job.ev; val r = p.activeRoute ?: return
        val v = watch5(ev)
        if (v <= 0 || ev.route != r || p.manualRoute != null) return
        Auto.note(p, ev.learnRoute, true, v, Auto.Say.GAP, Hop.linkFreq(p))
        if (ev.diskSlow()) return
        // The user's own link (v0.2.5.4): the router's rules count for it too, but Velox never closes it, and nothing of its own starts
        // clean beside it. So from here there's only the router.
        if (p.linkHow == "external") {
            val rt = Auto.know(p, "router", true); val rest = (ev.total - ev.shown()).coerceAtLeast(0)
            if (v < Auto.SLOW && rt > v * 1.25 && routerThere(p) && rest * 8.0 / (v * 1e6) >= Auto.ASK_MIN_S) {
                Dbg.log("auto", "${ev.title}: only ${SpeedState.mb(v)} on your own Wi-Fi Direct link, the router does ${SpeedState.mb(rt)}: over the router (your link stays open)")
                note(p, ev, "Your own Wi-Fi Direct link is slow here (${Auto.mb(v)} MB/s): going over the router")
                job.home = true; around(p, "the router") { closeLink(p) }
            }
            return
        }
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        val label = p.nameOf(r)
        if (v < Auto.SLOW) {
            // Something is wrong with this link (2.4 GHz, two channels, distance): home, and the normal rules from there.
            val rt = Auto.know(p, "router", true)
            // Once on a fast link a file stays there (the owner's rule, 26 Dec), unless the router is really there for both and
            // was measured clearly faster.
            if (left * 8.0 / (v * 1e6) < Auto.ASK_MIN_S || p.noRouter || rt <= v * 1.25 || !routerThere(p)) return
            Dbg.log("auto", "${ev.title}: only ${SpeedState.mb(v)} on $label: back to the router first")
            note(p, ev, "$label is slow here (${Auto.mb(v)} MB/s): trying the router"); job.home = true
            around(p, "the router") { closeLink(p) }
            look(p, job, skip = r, was = v)
            return
        }
        better(p, job, v, left, r)
    }

    /** On a fast link: is another one worth changing for? Between phones that's only ever a question, and a rare one. */
    private fun better(p: Peer, job: OutgoingJob, v: Double, left: Long, on: String) {
        val ev = job.ev; if (p.stayPicked) return
        val f = Auto.free(p, true, on)?.takeIf { it.known }; val c = Auto.paid(p, true, on)?.takeIf { it.known }
        val w = if (f != null && (c == null || !Auto.clearly(left, c, f))) f else c ?: return
        when (weigh(p, ev, v, w, left, how = "after 5 s", on = p.nameOf(on))) {
            "go" -> pausing(p, job, w.route, v, byItself = true)
            "ask" -> free(ev) { offer(p, job, w, v) }
        }
    }

    /** Both devices are on the router right now, whatever link carries the file. */
    private fun routerThere(p: Peer) = p.addrs["router"]?.let { r -> now() - (p.seen["router"] ?: 0L) < 15_000 && Home.addresses().any { Proto.net(it) == Proto.net(r) } } == true

    /** The sum, and its one line in the log. */
    private fun weigh(p: Peer, ev: TransferEvent, v: Double, w: Auto.Way, left: Long, how: String, on: String = "router", mine: Boolean = false): String {
        // Routes are compared by what they carry; the time by what a file really gets there, storage included (v0.2.5.5).
        val m = Auto.asFile(w.mbps, if (ev.diskSlow()) Auto.storage(p, true) else 0.0)      // only while a storage holds this very file back (v0.2.5.6)
        val what = Auto.decide(v, left, m, w.cost, w.setupS)
        val s = Auto.saves(v, left, m, w.setupS)
        Dbg.log("auto", "${ev.title}: $on ${SpeedState.mb(v)} ($how) · ${Platform.size(left)} left · ${p.nameOf(w.route)} expected ${if (w.mbps > 0) SpeedState.mb(w.mbps) else "faster"} (${if (w.known) "history" else if (w.mbps > 0) "guess" else "never tried"})" +
            (if (w.mbps <= 0) "" else if (s > 0) " · saves ${Auto.time(s)}" else " · would take longer") + " · " + when (what) { "go" -> if (mine) "asking (the route is your pick)" else "moving by itself"; "ask" -> "asking"; else -> "staying" })
        return what
    }

    /** Step 3, nobody loses anything: the faster link next to the running file (or before it), then the file moves. */
    private fun go(p: Peer, job: OutgoingJob, w: Auto.Way, v: Double, ready: () -> Unit = {}) {
        val ev = job.ev; val label = p.nameOf(w.route)
        if (costsInternet(p, w.route) && ev.startMs > 0L) { pausing(p, job, w.route, v, byItself = true); return }
        val s = Auto.saves(v, (ev.total - ev.shown()).coerceAtLeast(0), w.mbps, w.setupS)
        note(p, ev, if (w.mbps > 0 && s >= 1) "$label: saves about ${Auto.time(s)}" else "$label is probably faster: setting it up", "skip")
        // Three tries at most; the file runs all the time (v0.2.5). The second one comes at once (v0.2.5.3), the third after 10 s.
        var fair = ""; var last = ""
        // A PC's hotspot next to its router halves the running file's speed with every try (v0.2.5.2): once is enough.
        val tries = if (p.plat == "windows" && w.route == "hotspot") 1 else 3
        for (n in 1..tries) {
            val ok = setup(p, w.route, quiet = true, ev)
            ready()
            // Up, but nothing gets through (v0.2.5.5): a failed try like any other. It used to end Auto after the first one.
            val why = (if (ok) { if (n == 1) ev.startFor = w.route; arrived(p, job, w.route, byItself = true, was = v) ?: return }
                else PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }).removeSuffix(".")
            last = why
            if (!Bad.unfair(p, why)) fair = why
            if (!live(ev)) break
            if (Outcome.byUser(why) || ev.skipSetup) { note(p, ev, "Skipped · ${over(p, ev)}", "again:${w.route}"); ev.skipSetup = false; return }
            Core.awaitControl(p, 10_000)
            if (n == tries || ev.total - ev.shown() < SMALL) break
            note(p, ev, "$label isn't up yet ($why) · ${over(p, ev)}, ${if (n == 1) "trying again" else "one more try in 10 s"}", "skip")
            // Only while the file really flows: after a break it goes on first.
            val until = now() + 120_000; var flowing = 0
            if (n > 1) Thread.sleep(5_000)
            while (live(ev) && now() < until && flowing < (if (n == 1) 1 else 5)) { Thread.sleep(1000); flowing = if (ev.startMs > 0 && !ev.paused && Pace.avg(ev, 3_000) > 0) flowing + 1 else 0 }
            if (!live(ev) || p.manualRoute != null || ev.skipSetup) { ev.skipSetup = false; note(p, ev, ""); return }
            if (p.activeRoute != null) { arrived(p, job, p.activeRoute!!, byItself = true, was = v); return }
        }
        if (fair.isNotEmpty()) Bad.failed(p, w.route, fair)
        if (!live(ev)) return
        // The same file gets one more round (v0.2.5.5): alone, it rode the router to its end.
        later(p, ev, w.route, last, w.mbps, null) {
            val x = if (setup(p, w.route, quiet = true, ev)) arrived(p, job, w.route, byItself = true, was = Pace.avg(ev, 8_000)) else PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }
            if (x != null && live(ev)) { Core.awaitControl(p, 10_000); note(p, ev, "$label didn't work (${x.removeSuffix(".")}) · ${over(p, ev)}", "again:${w.route}") }
            x == null
        }
    }

    /** Step 3, somebody would lose the internet: a quiet question on the card, and the file goes on meanwhile. */
    private fun offer(p: Peer, job: OutgoingJob, w: Auto.Way, v: Double, mine: Boolean = false) {
        val ev = job.ev; val label = p.nameOf(w.route)
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        val x = if (w.known && v > 0) w.mbps / v else 0.0
        val fast = if (x >= 1.95) "about ${Math.round(x)}× faster" else if (x > 0) "about ${Auto.time(Auto.saves(v, left, w.mbps, w.setupS))} faster" else "probably faster"
        val secs = left * 8.0 / ((if (w.mbps > 0) w.mbps else Auto.SLOW) * 1e6)
        val price = when {
            w.route == "direct" && costsInternet(p, "direct") -> " ${p.name} has no internet while it's on (this file: about ${Auto.time(secs)})."
            w.route == "hotspot" && p.plat != "windows" -> " One phone leaves the router while it's on."
            w.route == "hotspot" && !quietHotspot(p) -> " It may need one tap to join."
            else -> ""
        }
        val stay = "no" to if (ev.route == "router" || ev.route.isEmpty()) "Stay on the router" else "Stay"
        val opts = if (!mine && w.route == "direct" && costsInternet(p, "direct")) listOf("always" to "Always", "one" to "Only this file", stay) else listOf("one" to "Switch", stay)
        if (p.stayPicked || mine && v >= Auto.FINE) return
        val key = MidSwitch.ask(p, ev, (if (mine) "The router does ${Auto.mb(v)} MB/s here. " else "") + "$label is $fast.$price", opts)
        if (key.isEmpty()) return
        if (key == "no") { note(p, ev, ""); p.stayPicked = true; return }       // not asked again in this visit
        if (key == "always") Auto.setAlways(p, true)
        if (mine) { PhoneSwitch.setManual(p, w.route); return }       // as if you had picked it yourself now
        yes(p, ev, w.route)
    }

    /** "Test first": the file waits (it asked for it), the test runs, and the file goes on with what was learned. */
    fun testFirst(p: Peer, ev: TransferEvent) {
        note(p, ev, "Waiting for the speed test…")
        Sender.userPause(p, ev, true, moving = "the fastest route")
        val until = now() + 15_000
        while (!Sender.isParked(ev.xfer) && !ev.finished && now() < until) Thread.sleep(200)
        Turn.pin(ev.xfer, true)
        try { PhoneSwitch.runTestAndWait(p) } catch (e: Exception) { Dbg.log("test", "test first: ${e.message}") }
        Home.await(); Core.awaitControl(p, 15_000)
        note(p, ev, ""); Turn.pin(ev.xfer, false)
        if (!ev.finished) Sender.userPause(p, ev, false)
    }

    /** Nothing else holds this file while a question waits. */
    private fun free(ev: TransferEvent, f: () -> Unit) { busy -= ev.xfer; f(); if (live(ev)) busy += ev.xfer }

    /** A file is done: once per pair, one quiet line that a test would find the fastest route. */
    fun finished(p: Peer, ev: TransferEvent) {
        val pr = Core.ctx.prefs()
        if (!ev.ok || !ev.mine || ev.total < BIG || p.manualRoute != null || Auto.tested(p) || pr.getBoolean("autotest_${p.id}", false)) return
        pr.edit().putBoolean("autotest_${p.id}", true).apply()
        ev.moveNote = (if (ev.moveNote.isEmpty()) "" else ev.moveNote + "\n") + "Find the fastest route between these two? (about 2 minutes)"; ev.moveAct = "test"
        Core.tick.value = now()
    }

    /**
     * The link is up: the rest of the file goes over it. Moved by itself, it has to be faster than the router was. Null: that's settled,
     * one way or the other. Else why the link carried nothing (v0.2.5.5): it's closed again, and the try counts as a failed one.
     */
    private fun arrived(p: Peer, job: OutgoingJob, route: String, byItself: Boolean, prefix: String = "", again: String = "", was: Double = 0.0): String? {
        val ev = job.ev
        val label = if (p.asWifi && route == "direct") "Hotspot" else p.nameOf(route)
        val before = Pace.avg(ev, 10_000).takeIf { it > 0 } ?: was
        if (!live(ev)) return null
        fun flows() = ev.startMs > 0 && !ev.paused
        // Paused by hand (v0.2.5.2; seen 27 Dec: 90 s of waiting, then the hotspot was blamed): it goes on over this link after Resume.
        fun held(): Boolean { if (!ev.byHand) return false; note(p, ev, "Paused · $label is ready for it"); return true }
        if (held()) return null
        // Not a byte on its way yet: it simply starts on the new link.
        var until = now() + 20_000
        while (live(ev) && !flows() && !ev.byHand && p.activeRoute == route && now() < until) Thread.sleep(200)
        if (held()) return null
        if (live(ev) && ev.route != route) when (val r = Sender.shift(p, ev)) {
            "" -> {}                    // it goes on there already, and never stopped
            null -> { note(p, ev, "Moving to $label…"); Sender.move(p, ev, label, route) }
            else -> {
                // Up, and nothing gets through: closed again. The file never noticed.
                Dbg.log("mover", "$label came up but didn't carry the file ($r)"); Sender.thin(p, false)
                if (p.activeRoute == route && ev.route != route) closeLink(p)
                return if (live(ev)) "it came up, but nothing got through" else null
            }
        }
        // Data flowing on the new link.
        until = now() + 40_000
        while (live(ev) && now() < until && !ev.byHand && !(ev.route == route && flows())) Thread.sleep(200)
        if (!live(ev)) { note(p, ev, ""); return null }
        if (held()) return null
        if (ev.route != route) { if (p.activeRoute == route) closeLink(p); return "it came up, but didn't carry the file" }
        val t0 = now(); val left0 = (ev.total - ev.shown()).coerceAtLeast(0)
        if (byItself && was > 0) note(p, ev, "On $label")
        // It broke meanwhile: that says nothing about its speed, and the file is already going on by itself (v0.2.5).
        val br = job.cuts; fun broke() = job.cuts != br || ev.route != route || p.activeRoute != route || !flows()
        // Nothing is judged until 5 s after the old link was let go of (v0.2.5.3).
        while (now() - t0 < 13_000 || now() < ev.settleAt + 8_000) { Thread.sleep(1000); if (!live(ev)) { gain(ev, left0, t0, maxOf(before, ev.routerDid), label); return null }; if (job.cuts != br) return null }
        if (broke()) return null
        val v = Pace.avg(ev, 8_000)
        val line = prefix + if (before > 0) "Moved to $label · ${Auto.mb(before)} → ${Auto.mb(v)} MB/s" else "On $label · ${Auto.mb(v)} MB/s"
        if (!byItself || before <= 0) { note(p, ev, line, if (again.isNotEmpty()) "again:$again" else "back"); return null }
        if (v < before && ev.diskSlow()) { note(p, ev, "On $label · the storage is the slow part here", "back"); return null }
        // Once on a fast link a file stays there, unless the router was clearly faster and is still there for both.
        if (v * 1.25 < before && routerThere(p)) { back(p, ev, route, "Back on the router: $label was slower here (${Auto.mb(v)} against ${Auto.mb(before)} MB/s)"); return null }
        note(p, ev, line, if (again.isNotEmpty()) "again:$again" else "back")
        val r1 = route; thread(isDaemon = true, name = "velox-better") { Dbg.with(p); try { better(p, job, v, (ev.total - ev.shown()).coerceAtLeast(0), r1) } catch (_: Throwable) {} }
        // Good at first, bad later (someone walks away): clearly under the router's speed for 15 s in a row → back, once.
        var low = 0
        while (live(ev) && ev.route == route && p.activeRoute == route) {
            Thread.sleep(1000)
            if (ev.paused) { low = 0; continue }
            if (p.manualRoute != null) return null
            if (ev.diskSlow()) { low = 0; continue }
            low = if (Pace.avg(ev, 5_000) * 1.25 < before) low + 1 else 0
            if (job.cuts != br) return null
            if (low >= 15 && !broke() && routerThere(p)) { back(p, ev, route, "Back on the router: $label got slower than the router was (${Auto.mb(Pace.avg(ev, 5_000))} against ${Auto.mb(before)} MB/s)"); return null }
        }
        if (!live(ev)) gain(ev, left0, t0, maxOf(before, ev.routerDid), label)
        return null
    }

    /** The rest of the file goes over the link that's up now. Null: it does (or there's nothing left to carry); else why not, and the link is closed again. */
    fun carry(p: Peer, job: OutgoingJob, route: String): String? {
        val ev = job.ev; val label = p.nameOf(route)
        fun flows() = ev.startMs > 0 && !ev.paused
        // Paused by hand (v0.2.5.2; seen 27 Dec: 90 s of waiting, then the hotspot was blamed): it goes on over this link after Resume.
        fun held(): Boolean { if (!ev.byHand) return false; note(p, ev, "Paused · $label is ready for it"); return true }
        if (held()) return null
        // Not a byte on its way yet: it simply starts on the new link.
        var until = now() + 20_000
        while (live(ev) && !flows() && !ev.byHand && p.activeRoute == route && now() < until) Thread.sleep(200)
        if (held()) return null
        if (live(ev) && ev.route != route) when (val r = Sender.shift(p, ev)) {
            "" -> {}                    // it goes on there already, and never stopped
            null -> { note(p, ev, "Moving to $label…"); Sender.move(p, ev, label, route) }
            else -> {
                // Up, and nothing gets through: closed again. The file never noticed.
                Dbg.log("mover", "$label came up but didn't carry the file ($r)"); Sender.thin(p, false)
                if (p.activeRoute == route && ev.route != route) closeLink(p)
                return if (live(ev)) "it came up, but nothing got through" else null
            }
        }
        // Data flowing on the new link.
        until = now() + 40_000
        while (live(ev) && now() < until && !ev.byHand && !(ev.route == route && flows())) Thread.sleep(200)
        if (!live(ev)) { note(p, ev, ""); return null }
        if (held()) return null
        if (ev.route != route) { if (p.activeRoute == route) closeLink(p); return "it came up, but didn't carry the file" }
        return null
    }

    /** Wi-Fi Direct that needs a tap: asked on the card, and the file goes on meanwhile. */
    fun offerTap(p: Peer, job: OutgoingJob, m: Double, known: Boolean, v: Double) { if (!p.stayPicked) thread(isDaemon = true) { Dbg.with(p); offer(p, job, Auto.Way("direct", if (known) m else 0.0, known, true, Gov.SETUP_TAP), v) } }

    /** Both hosts of Wi-Fi Direct failed and the router is slow: the hotspot, with its price, as a question. */
    fun offerHotspot(p: Peer, job: OutgoingJob, v: Double) { val c = Auto.paid(p, true) ?: return; if (c.route == "hotspot" && c.known && !p.stayPicked && v < Auto.SLOW && Auto.decide(v, (job.ev.total - job.ev.shown()).coerceAtLeast(0), c.mbps, true, c.setupS) == "ask") thread(isDaemon = true) { Dbg.with(p); offer(p, job, c, v) } }

    /** What moving by itself really brought, in the log. */
    private fun gain(ev: TransferEvent, left: Long, t0: Long, router: Double, label: String) {
        if (!ev.ok && !ev.finished || router <= 0) return
        val took = ((if (ev.endMs > t0) ev.endMs else now()) - t0) / 1000.0
        Dbg.log("auto", "${ev.title}: the last ${Platform.size(left)} took ${Auto.time(took)} on $label; the router would have needed ${Auto.time(left * 8.0 / (router * 1e6))}")
    }

    private fun back(p: Peer, ev: TransferEvent, route: String, line: String) {
        Bad.slow(p, route); Auto.note(p, ev.learnRoute, true, Pace.avg(ev, 10_000), Auto.Say.HALF, Hop.linkFreq(p))
        note(p, ev, line); Sender.jobOf(ev.xfer)?.home = true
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
    fun follow(p: Peer) { if (p.events.value.any { it is TransferEvent && live(it) && it.startMs > 0 && !it.paused && it.route != p.route }) around(p, p.nameOf(p.route)) {} }

    /** A button on the card's line: skip the setup, go back to the router, or try the picked route again. */
    fun act(p: Peer, ev: TransferEvent) {
        val a = ev.moveAct
        when {
            a == "skip" -> { ev.skipSetup = true; note(p, ev, "Skipped · sending over the router"); Budget.stopRun(ev.setupRun); if (p.plat == "windows") Core.send(p, Proto.obj("t" to "route_skip")); Routes.skipJoin() }
            a == "test" -> { ev.moveAct = ""; ev.moveNote = ev.moveNote.substringBeforeLast('\n', ""); Core.tick.value = now(); SpeedState.startTest(p, "all") }
            a == "back" -> { note(p, ev, "Moving to the router…"); PhoneSwitch.setManual(p, "router"); note(p, ev, "On the router (your pick)") }
            a.startsWith("now:") -> { ev.moveAct = ""; ev.tryNow = true; Core.tick.value = now() }
            a.startsWith("again:") -> { val r = a.substringAfter(':'); val job = Sender.jobOf(ev.xfer) ?: return; if (!busy(ev.xfer)) work(p, ev) { picked(p, job, r, (ev.total - ev.shown()).coerceAtLeast(0)) } }
        }
    }

    /** "Yes" to a faster route during a transfer: set up next to it (or first, when that takes a device off its router). */
    fun yes(p: Peer, ev: TransferEvent, route: String) {
        val job = Sender.jobOf(ev.xfer) ?: return
        val left = (ev.total - ev.shown()).coerceAtLeast(0)
        // Between phones a hotspot takes the joining one off its router: the file stops cleanly for it, too.
        if (!costsInternet(p, route) && !(route == "hotspot" && p.plat != "windows")) work(p, ev) { picked(p, job, route, left, move = true) }
        else work(p, ev) { pausing(p, job, route, Pace.avg(ev, 10_000), byItself = false) }
    }

    /** A device has to leave the router for [route]: the file waits a few seconds, then goes on there (or on the router). */
    private fun pausing(p: Peer, job: OutgoingJob, route: String, v: Double, byItself: Boolean) {
        val ev = job.ev; val label = p.nameOf(route); var ok = false
        note(p, ev, "Moving to $label…")
        around(p, label) { ok = setup(p, route, quiet = byItself, ev) }
        if (!ok) {
            if (byItself && !Bad.unfair(p, PhoneSwitch.lastFail)) Bad.failed(p, route, PhoneSwitch.lastFail)
            note(p, ev, "$label didn't work (${PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }}) · ${over(p, ev)}", "again:$route"); return
        }
        arrived(p, job, route, byItself, was = v)?.let { w -> if (byItself) Bad.failed(p, route, w); note(p, ev, "$label didn't work ($w) · ${over(p, ev)}", "again:$route") }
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
    fun quietHotspot(p: Peer) = Core.ctx.prefs().getBoolean("hs_quiet_${p.id}", false)

    /** A test the user started says how it is now: what automatic moves learned about [p] is forgotten. */
    fun forget(p: Peer) = Bad.forget(p)
}
