package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * The Auto Governor, phone to phone (v0.2.5.8). Every rule stands in docs/GOVERNOR.md and only there; every number of it stands here and only here.
 * Nothing in [Gov] needs a phone: the rules are tested on made-up speed curves (GovernorTest). [Governor] does it for real.
 * Speeds in Mbit/s as everywhere in Velox, sizes in bytes, times in seconds of a running clock.
 */
object Gov {
    /** Built when it saves this much, and this much is still left on the router once the link is there. */
    const val SAVES = 15.0
    const val LEFT = 20.0
    /** Setting up, when nobody knows better; with a tap; and the moment until the file really flows on the new link. */
    const val SETUP = 8.0
    const val SETUP_TAP = 25.0
    const val FLOW = 3.0
    /** A tap for a speed that's only a hope: from here on. */
    const val SAVES_TAP = 60.0
    const val MB = 8.0

    /** What a phone can do: 0 weak (one antenna), 1 most, 2 strong. The weaker of the two decides. */
    fun hope(a: Int, b: Int) = when (minOf(a, b)) { 0 -> 35.0; 2 -> 90.0; else -> 60.0 } * MB
    fun tooSlow(a: Int, b: Int) = when (minOf(a, b)) { 0 -> 25.0; 2 -> 50.0; else -> 35.0 } * MB
    /** [link] the fastest link it ever showed (Mbit/s), [ax] Wi-Fi 6, [be] Wi-Fi 7, [six] 6 GHz. */
    fun strength(link: Int, ax: Boolean, be: Boolean, six: Boolean) = if (be || ax && six || link >= 1800) 2 else if (link in 1..649) 0 else 1

    class Sum(val stay: Double, val move: Double, val after: Double) { val saves get() = stay - move }
    /** The file runs on over the router during the setup. */
    fun sum(left: Long, router: Double, wd: Double, setup: Double): Sum {
        val bits = left * 8.0; val r = router * 1e6; val stay = bits / r
        return Sum(stay, setup + (bits - r * setup).coerceAtLeast(0.0) / (wd * 1e6) + FLOW, stay - setup)
    }
    class Say(val go: Boolean, val why: String, val sum: Sum?)
    /** The one question: could Wi-Fi Direct save 15 seconds here? [known]: measured between these two; else a hope. */
    fun ask(left: Long, router: Double, wd: Double, known: Boolean, tap: Boolean, setup: Double): Say {
        if (left <= 0) return Say(false, "nothing left", null)
        if (router <= 0) return Say(false, "the router's speed isn't known yet", null)
        val s = sum(left, router, wd, setup)
        return when {
            s.saves < SAVES -> Say(false, "under ${SAVES.toInt()} s to win", s)
            s.after < LEFT -> Say(false, "under ${LEFT.toInt()} s left once it's there", s)
            tap && !known && s.saves < SAVES_TAP -> Say(false, "somebody would have to tap, for under a minute and only a hope", s)
            else -> Say(true, if (known) "known" else "a hope", s)
        }
    }
    /** The usual setup time: the middle one of the good ones. */
    fun middle(l: List<Double>): Double = if (l.isEmpty()) 0.0 else l.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    /**
     * The new link's trial against [router]. One number a second: what it did in that second. Null: goes on. "stay" ends it for good.
     */
    class Trial(val router: Double) {
        private val v = ArrayList<Double>(); private var n = 0; private var watch = false
        var speed = 0.0; private set
        fun tick(mbps: Double, left: Long): String? {
            if (++n <= 3) return null
            v += mbps; speed = v.takeLast(if (watch) 30 else 10).average()
            if (router <= 0) return if (v.size >= 10) "stay" else null
            if (v.size == 5 && speed < router / 2) return "back: under half the router's speed"
            if (v.size < 10) return null
            if (v.size == 10) { if (speed < router * 0.9) return "back: more than 10 % slower than the router"; if (speed >= router * 0.95) return "stay"; watch = true; return null }
            if (v.size < 30) return null
            return if (speed < router * 0.95 && left * 8.0 / (speed * 1e6) - left * 8.0 / (router * 1e6) - FLOW >= 60) "back: a little slower, and with this much left that's over a minute" else "stay"
        }
        val enough get() = v.size >= 5
    }

    /** On the router: is it clearly slower than it was? Under 80 % of its best steady 10 s for 15 s; back at 90 % it starts anew; then a minute of rest. */
    class Drop {
        private val v = java.util.ArrayDeque<Double>(); var best = 0.0; private set
        private var low = 0; private var rest = 0
        /** [busy]: a link is being built, or the storage is the slow part: says nothing. */
        fun tick(mbps: Double, busy: Boolean): Boolean {
            if (rest > 0) rest--
            if (busy) { low = 0; v.clear(); return false }
            v.addLast(mbps); while (v.size > 10) v.removeFirst()
            if (v.size == 10) best = maxOf(best, v.average())
            val now = v.toList().takeLast(3).average()
            if (best <= 0) return false
            if (now >= best * 0.9) low = 0 else if (now < best * 0.8) low++
            return low >= 15 && rest == 0
        }
        /** Something was decided: a minute of rest, and from here on this is the level. */
        fun decided() { rest = 60; low = 0; best = 0.0; v.clear() }
    }

    /** A link Auto opened went bad: under "too slow" for 10 s, no slow storage, and the router is known to do over 10 % more. */
    class Sick(private val line: Double) {
        private var low = 0
        fun tick(mbps: Double, slowDisk: Boolean, router: Double): Boolean { low = if (!slowDisk && mbps < line && router > mbps * 1.1) low + 1 else 0; return low >= 10 }
    }

    // ---------------- who hosts ----------------
    /** One of the two as the host. [onCh] 1 on the router's channel, 0 can't, -1 unknown; [way] its speed the way this file goes, [all] both ways. */
    class Host(val id: String, val five: Boolean = true, val onCh: Int = -1, val way: Double = 0.0, val all: Double = 0.0, val tap: Boolean = false, val battery: Int = 100, val charging: Boolean = false, val ownHotspot: Boolean = false, val failedLately: Boolean = false) {
        val empty get() = battery in 1..9 && !charging
    }
    /** From top to bottom; the first line that tells them apart decides. The reason is for the log. */
    fun hosts(a: Host, b: Host): Triple<Host, Host, String> {
        fun t(x: Host, why: String) = Triple(x, if (x === a) b else a, why)
        if (a.ownHotspot != b.ownHotspot) return t(if (a.ownHotspot) b else a, "the other one's own hotspot is on")
        if (a.empty != b.empty) { val (low, ok) = if (a.empty) a to b else b to a; return if (ok.five) t(ok, "the other one is under 10 % battery") else t(low, "under 10 % battery, but the only one with 5 GHz") }
        if (a.failedLately != b.failedLately) return t(if (a.failedLately) b else a, "the other one failed to host a moment ago")
        if (a.five != b.five) return t(if (a.five) a else b, "the only one with 5 GHz")
        if ((a.onCh == 1) != (b.onCh == 1)) return t(if (a.onCh == 1) a else b, "the only one on the router's channel")
        if (a.tap != b.tap) return t(if (a.tap) b else a, "nobody has to tap")
        fun more(x: Double, y: Double) = x > 0 && y > 0 && maxOf(x, y) >= minOf(x, y) * 1.15
        if (more(a.way, b.way)) return t(if (a.way > b.way) a else b, "faster for this way")
        if (more(a.all, b.all)) return t(if (a.all > b.all) a else b, "better both ways")
        if (a.way <= 0 && b.way > 0 || a.way > 0 && b.way <= 0) return t(if (a.way > 0) a else b, "the one with a good result")
        if (a.battery != b.battery) return t(if (a.battery > b.battery) a else b, "about the same: the fuller battery")
        return t(a, "about the same")
    }

    /** Results of one host and way: this session's middle one, else the newest day's. [hot] ones only when there's nothing else. Older than 7 days: nothing. */
    class Result(val mbps: Double, val at: Long, val session: String, val hot: Boolean)
    fun known(l: List<Result>, session: String, t: Long): Double {
        val day = 86_400_000L; val fresh = l.filter { t - it.at < 7 * day }; val ok = fresh.filter { !it.hot }.ifEmpty { fresh }; if (ok.isEmpty()) return 0.0
        val here = ok.filter { it.session == session }.ifEmpty { val d = ok.maxOf { it.at / day }; ok.filter { it.at / day == d } }
        return middle(here.map { it.mbps })
    }

    // ---------------- back to Auto ----------------
    const val IDLE = 5 * 60_000L
    const val SAY_AT = 4 * 60_000L
    /** Inactivity of both, one clock: [last] the last thing either did. */
    fun idle(last: Long, t: Long) = if (t - last >= IDLE) "end" else if (t - last >= SAY_AT) "say" else ""
}

object Governor {
    /** The switch in the settings counts from the next start of Velox, never in the middle of a link (Milo). */
    private val live: Boolean by lazy { Core.ctx.prefs().getBoolean("governor", true) }
    /** Off on one of the two: both follow the rules of before. */
    fun on(p: Peer) = p.plat == "android" && live && p.gov?.optBoolean("on") == true
    private val session = java.util.UUID.randomUUID().toString().take(8)
    private fun up() = android.os.SystemClock.elapsedRealtime()
    private fun log(s: String) = Dbg.log("auto", s)
    private fun mb(x: Double) = Auto.mb(x)

    // ---------------- what the two tell each other ----------------
    private fun strength(): Int = try {
        val wm = Core.ctx.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val best = maxOf(Core.ctx.prefs().getInt("best_link", 0), Auto.card().optInt("link")); Core.ctx.prefs().edit().putInt("best_link", best).apply()
        val a = android.os.Build.VERSION.SDK_INT
        Gov.strength(best, a >= 30 && wm.isWifiStandardSupported(android.net.wifi.ScanResult.WIFI_STANDARD_11AX), a >= 33 && wm.isWifiStandardSupported(8), a >= 30 && wm.is6GHzBandSupported)
    } catch (_: Throwable) { 1 }
    /** This phone's own hotspot is on (not one of Velox's). */
    private fun ownHotspot(): String = try { Routes.ownApIp() ?: "" } catch (_: Throwable) { "" }
    /** One of the two is on the other's own hotspot: that's a link somebody made by hand, not a router. Nothing is built beside it. */
    private fun onHotspot(p: Peer): Boolean { val r = p.control?.remoteIp ?: return false; val a = ownHotspot(); val b = p.gov?.optString("ap") ?: ""; return a.isNotEmpty() && Proto.net(a) == Proto.net(r) || b.isNotEmpty() && Proto.net(b) == Proto.net(r) }
    private var saidAt = 0L; @Volatile private var said = ""
    private fun mine(): JSONObject { val b = Core.ctx.getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
        return JSONObject().put("on", live).put("cls", strength()).put("bat", b.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("chg", b.isCharging).put("ap", ownHotspot()) }
    private val sentTo = ConcurrentHashMap<String, String>()
    fun onMessage(p: Peer, j: JSONObject) {
        if (j.optBoolean("act")) { touch(p, tell = false); return }
        if (j.optBoolean("end")) { ended(p, "both were inactive for 5 minutes", tell = false); return }
        val g = j.optJSONObject("gov") ?: return; val was = p.gov; p.gov = g; if (!j.optBoolean("seen", true)) sentTo.remove(p.id)
        if (was?.optBoolean("on") != g.optBoolean("on")) log("Governor with ${p.name}: ${if (on(p)) "on" else if (!live) "off (this phone's settings)" else "off on ${p.name}"}")
    }

    // ---------------- one clock for both: back to Auto ----------------
    private val last = ConcurrentHashMap<String, Long>(); private val told = ConcurrentHashMap<String, Long>()
    /** Something was done with [p], on either of the two. */
    fun touch(p: Peer, tell: Boolean = true) {
        if (p.manualRoute == null && p.activeRoute == null) return
        last[p.id] = up()
        if (!tell || !on(p) || up() - (told[p.id] ?: -60_000L) < 20_000) return
        told[p.id] = up(); thread(isDaemon = true) { Core.send(p, Proto.obj("t" to "gov", "act" to true)) }
    }
    /** A touch on the screen: for the chat that's open. */
    fun screen() { if (!Core.ready) return; val id = Visit.inside ?: return; Core.peers.value.firstOrNull { it.id == id && (it.manualRoute != null || it.activeRoute != null) }?.let { touch(it) } }
    /** "Back to Auto in 1 minute", for the tab. */
    fun soon(p: Peer) = on(p) && (p.manualRoute != null && p.manualRoute != Visit.kept(p) || p.activeRoute != null && p.linkHow != "external") && last[p.id]?.let { Gov.idle(it, up()) == "say" } == true
    private val moved = ConcurrentHashMap<String, Long>()
    private fun works(p: Peer): Boolean {
        if (KeepAlive.picking(p) || SpeedState.testingWith() == p.id || PhoneSwitch.settingUp() || p.switching.isNotEmpty()) return true
        val n = p.events.value.filterIsInstance<TransferEvent>().filter { !it.finished && !it.paused }.sumOf { it.done.get() }; val w = moved.put(p.id, n); return w != null && n != w && n > 0
    }
    private fun ended(p: Peer, why: String, tell: Boolean) {
        val hand = p.manualRoute != Visit.kept(p); val link = p.activeRoute != null && p.linkHow != "external"; last.remove(p.id)
        if (!hand && !link) return
        if (tell) Core.sendAny(p, Proto.obj("t" to "gov", "end" to true))
        log("$why: ${if (link) "${p.linkLabel} closes, " else ""}back on ${Visit.kept(p)?.let { p.nameOf(it) } ?: "Auto"} with ${p.name}")
        p.manualRoute = Visit.kept(p); p.pickMine = false
        if (link && tell) { PhoneSwitch.deactivate(p, say = false); p.add(InfoEvent("5 minutes without anything: back on Auto")) } else if (link) p.add(InfoEvent("5 minutes without anything: back on Auto", remote = true))
        Core.publish()
    }
    fun start() = thread(isDaemon = true, name = "velox-governor") {
        log("the Governor is ${if (live) "on" else "off"} on this phone")
        while (true) { Thread.sleep(2_000); try {
            if (up() - saidAt > 30_000 || said.isEmpty()) { saidAt = up(); said = mine().toString() }
            for (p in Core.peers.value) {
                if (p.plat != "android") continue
                if (p.control == null) { sentTo.remove(p.id); continue }
                // Said before the other one had accepted this phone, it was lost there (seen on two virtual phones): while nothing came from there, again.
                val k = said + if (p.gov == null) "|${up() / 30_000}" else ""
                if (sentTo[p.id] != k && !(p.gov == null && Logs.newerThan("0.2.5.8", p.version)) && Core.send(p, Proto.obj("t" to "gov", "gov" to JSONObject(said), "seen" to (p.gov != null)))) sentTo[p.id] = k
                if (!on(p) || p.manualRoute == null && p.activeRoute == null) { last.remove(p.id); continue }
                if (works(p)) { touch(p); continue }
                when (Gov.idle(last.getOrPut(p.id) { up() }, up())) { "end" -> ended(p, "both were inactive for 5 minutes", tell = true); "say" -> Core.tick.value = now() }
            }
        } catch (e: Throwable) { Dbg.log("auto", "governor: $e") } }
    }

    // ---------------- what's known about these two ----------------
    private fun key(p: Peer) = "gk_${p.id}"
    private fun load(k: String) = try { JSONObject(Core.ctx.prefs().getString(k, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    /** Hot, or charging from low: it says less about the host and the route. */
    private fun hot(): Boolean = try { val o = JSONObject(said.ifEmpty { "{}" }); o.optBoolean("chg") && o.optInt("bat", 100) < 30 || android.os.Build.VERSION.SDK_INT >= 29 && (Core.ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus >= 2 } catch (_: Throwable) { false }
    @Synchronized fun note(p: Peer, host: String, out: Boolean, mbps: Double) {
        if (mbps <= 0 || p.plat != "android") return
        val o = load(key(p)); val k = "$host|${if (out) "out" else "in"}"; val a = o.optJSONArray(k) ?: JSONArray(); val n = JSONArray(); for (i in maxOf(0, a.length() - 7) until a.length()) n.put(a.get(i))
        n.put(JSONObject().put("m", mbps).put("at", now()).put("s", session).put("hot", hot())); o.put(k, n); Core.ctx.prefs().edit().putString(key(p), o.toString()).apply()
    }
    private fun know(p: Peer, host: String, out: Boolean): Double {
        val a = load(key(p)).optJSONArray("$host|${if (out) "out" else "in"}")
        if (a != null && a.length() > 0) return Gov.known((0 until a.length()).map { a.getJSONObject(it).let { o -> Gov.Result(o.optDouble("m"), o.optLong("at"), o.optString("s"), o.optBoolean("hot")) } }, session, now())
        val r = Hosts.rec(p, "direct", host) ?: return 0.0       // measured by an older Velox
        return if (now() - r.optLong("lastAt") > 7 * 86_400_000L) 0.0 else r.optDouble(if (out) "lastFwd" else "lastBack", 0.0)
    }
    private fun setups(p: Peer): List<Double> = load("gs_${p.id}").optJSONArray("s")?.let { a -> (0 until a.length()).map { a.getDouble(it) } } ?: emptyList()
    private fun noteSetup(p: Peer, s: Double) { val a = JSONArray(); for (x in (setups(p) + s).takeLast(7)) a.put(x); Core.ctx.prefs().edit().putString("gs_${p.id}", JSONObject().put("s", a).toString()).apply() }
    fun forget(p: Peer) = Core.ctx.prefs().edit().remove(key(p)).remove("gs_${p.id}").apply()

    private fun cls(p: Peer) = (p.gov?.optInt("cls", 1) ?: 1) to JSONObject(said.ifEmpty { "{}" }).optInt("cls", 1)
    private fun order(p: Peer, out: Boolean): Pair<List<Gov.Host>, String> {
        val rf = Platform.linkInfo().optInt("freq"); val me = JSONObject(said.ifEmpty { "{}" }); val it = p.gov ?: JSONObject()
        fun host(h: String): Gov.Host {
            val g = if (h == "us") me else it; val band = Hosts.band(p, "direct", h); val rec = Hosts.rec(p, "direct", h)
            val ch = if (h == "us") Prep.canHostOnRouter(rf) else p.card?.takeIf { c -> rf > 0 && c.optInt("rf") == rf }?.optInt("dRouter", -1) ?: -1
            val a = know(p, h, true); val b = know(p, h, false)
            return Gov.Host(h, band == 0 || band >= 4900, ch, if (out) a else b, if (a > 0 && b > 0) FastMetric.score(a, b) else 0.0, Hosts.tapped(p, h), g.optInt("bat", 100), g.optBoolean("chg"), g.optString("ap").isNotEmpty(),
                rec != null && rec.optInt("fails") > 0 && now() - rec.optLong("failAt") < 600_000L)
        }
        val (x, y, why) = Gov.hosts(host("us"), host("them")); return listOf(x, y) to why
    }

    // ---------------- a file ----------------
    /** One attempt per pair: a late one never changes the route. */
    private val attempt = ConcurrentHashMap<String, Int>()
    /** The links Auto opened itself: only those it may leave by itself. */
    private val opened = ConcurrentHashMap<String, Long>()
    private fun left(p: Peer, ev: TransferEvent): Long = (ev.total - ev.shown()).coerceAtLeast(0) + p.queue.sumOf { j -> if (j.ev.xfer == ev.xfer || j.ev.finished || j.ev.cancelled) 0L else (j.ev.total - j.ev.shown()).coerceAtLeast(0) }
    fun waiting(p: Peer, ev: TransferEvent) = left(p, ev)

    /** What the last second brought, Mbit/s; -1: it says nothing (paused, just moved). */
    private class Meter(val ev: TransferEvent) { var b = ev.shown(); var t = up()
        fun tick(): Double { val n = ev.shown(); val u = up(); val ok = !ev.paused && ev.startMs > 0 && u > t; val v = (n - b).coerceAtLeast(0) * 8.0 / 1000.0 / (u - t).coerceAtLeast(1); b = n; t = u; return if (ok) v else -1.0 } }

    /** The file is on the router (or on a link that's open already), and this looks after it until it's done. */
    fun look(p: Peer, job: OutgoingJob) {
        val ev = job.ev; val no = (attempt[p.id] ?: 0) + 1; attempt[p.id] = no
        fun going() = !ev.finished && !ev.cancelled && attempt[p.id] == no
        while (going() && (ev.startMs == 0L || ev.paused || ev.shown() <= ev.skipped)) Thread.sleep(200)
        var sec = 0; var ask = false; val drop = Gov.Drop(); val m = Meter(ev); val secs = ArrayList<Double>(); var failed = 0; var skip = ""
        val (ca, cb) = cls(p); var sick = Gov.Sick(Gov.tooSlow(ca, cb)); var routerDid = 0.0
        while (going()) {
            Thread.sleep(1000); val v = m.tick(); if (v < 0) continue
            if (p.manualRoute != null) { Thread.sleep(1000); m.tick(); secs.clear(); sec = 0; continue }          // what you picked only you change
            if (ev.route != "router") {
                // A link that's open: files of every size use it. Only one that Auto opened itself is left when it goes bad.
                if (ev.route == "direct" && opened[p.id] == p.linkNo && routerBoth(p)) {
                    val r = maxOf(routerDid, Auto.know(p, "router", true))
                    if (sick.tick(v, ev.diskSlow(), r) && !nearly(p, ev, v)) { home(p, job, "Wi-Fi Direct got slow (${mb(v)} MB/s, the router did ${mb(r)})"); sick = Gov.Sick(Gov.tooSlow(ca, cb)); drop.decided(); secs.clear() }
                }
                continue
            }
            secs += v; if (secs.size > 10) secs.removeAt(0)
            if (++sec == 5) ask = true
            if (drop.tick(v, ev.diskSlow())) { log("${ev.title}: the router fell from ${mb(drop.best)} to ${mb(secs.takeLast(5).average())} MB/s for 15 s: the sum again"); ask = true; drop.decided() }
            if (!ask || p.activeRoute != null || !Mover.shared(p) || p.stayPicked && failed > 0) continue
            ask = false
            if (onHotspot(p)) { log("${ev.title}: one phone is on the other's own hotspot: a link made by hand, so nothing is built beside it"); return }
            val steady = Pace.steady(ev).mbps; val router = secs.takeLast(5).average(); routerDid = router
            if (router > 0) Auto.note(p, "router", true, router, Auto.Say.GAP)
            if (ev.diskSlow()) { log("${ev.title}: ${mb(router)} MB/s, and a storage is the slow part (${ev.diskShare()} % here, ${ev.otherDisk} % there): no link is built"); drop.decided(); continue }
            val r = build(p, job, no, router, if (steady > 0) steady else secs.takeLast(3).average()) { going() }
            if (r == "no") failed++ else if (r == "skipped") { skip = "skipped"; p.stayPicked = true; failed++ }
            m.tick(); secs.clear(); drop.decided(); sick = Gov.Sick(Gov.tooSlow(ca, cb))
        }
    }
    private fun routerBoth(p: Peer) = !p.noRouter && Home.onRouter()

    /** Up to three tries: the other host next, then the first one once more. Each one asks the sum again. "" not worth it, "up", "no", "skipped". */
    private fun build(p: Peer, job: OutgoingJob, no: Int, read: Double, steady: Double, going: () -> Boolean): String {
        val ev = job.ev; val out = true; var lastWhy = ""; var last1 = ""; var router = read; var tried = 0
        fun free() = going() && p.manualRoute == null && p.activeRoute == null && !ev.skipSetup
        for (n in 0..2) {
            if (n == 2) { var w = 0; while (w++ < 12 && free()) Thread.sleep(1000) }
            if (!free()) { ev.skipSetup = false; return if (tried > 0) "no" else "" }
            if (n > 0) Pace.avg(ev, 5_000).let { if (it > 0) router = it }
            val (hs, why) = order(p, out); val h = if (n == 1 && tried > 0) hs[1].takeIf { it.id != last1 } ?: hs[0] else hs[0]
            val tap = h.tap
            val known = h.way; val (a, b) = cls(p); val wd = if (known > 0) known else Gov.hope(a, b)
            val usual = setups(p); val setup = if (tap) Gov.SETUP_TAP else if (usual.isEmpty()) Gov.SETUP else Gov.middle(usual)
            val rest = left(p, ev); val s = Gov.ask(rest, router, wd, known > 0, tap, setup)
            log("${ev.title}: ${Platform.size(rest)} left${if (p.queue.isNotEmpty()) " with the queue" else ""} · router ${mb(router)} MB/s · Wi-Fi Direct ${mb(wd)} (${if (known > 0) "known" else "a hope"}), ${Hosts.name(p, h.id)} hosts ($why) · setup ${Math.round(setup)} s${if (tap) " with a tap" else if (usual.isEmpty()) "" else ", the usual"} · " +
                "${s.sum?.let { "saves ${Math.round(it.saves)} s, ${Math.round(it.after)} s left after it · " } ?: ""}${if (s.go) "building it" else "staying: ${s.why}"}${if (n > 0) " · try ${n + 1}" else ""}")
            if (!s.go) { if (tried > 0) Mover.note(p, ev, ""); return if (tried > 0) "no" else "" }
            // With either host somebody has to tap, or a phone would leave its router: then it's a question, never done by itself.
            if (tap) { Mover.note(p, ev, ""); Mover.offerTap(p, job, wd, known > 0, router); return "no" }
            Mover.note(p, ev, "Wi-Fi Direct: could save about ${Auto.time(s.sum!!.saves)}", "skip")
            tried++; last1 = h.id; val t0 = up()
            // It ends at once when it isn't worth it any more, when you pick something, or when the connection is gone.
            val watching = java.util.concurrent.atomic.AtomicBoolean(true); var ended = ""
            thread(isDaemon = true, name = "velox-gov-watch") { var gone = 0
                while (watching.get()) { Thread.sleep(500); val v = Pace.avg(ev, 4_000).takeIf { it > 0 } ?: router; gone = if (p.control == null) gone + 1 else 0
                    val x = if (!going()) "the file is done" else if (p.manualRoute != null) "you picked a route" else if (left(p, ev) * 8.0 / (v * 1e6) < Gov.LEFT) "under 20 s left" else if (gone > 20) "the connection is gone" else ""
                    if (x.isNotEmpty() && watching.get()) { ended = x; log("${ev.title}: the build ends, $x"); Budget.stopRun(ev.setupRun); return@thread } } }
            val ok = try { Mover.setup(p, "direct", quiet = true, ev, host = h.id) } finally { watching.set(false) }
            val took = (up() - t0) / 1000.0
            if (ended.isNotEmpty() || attempt[p.id] != no) { if (ok && p.activeRoute == "direct" && p.manualRoute != "direct") PhoneSwitch.deactivate(p, say = false); if (going()) Mover.note(p, ev, ""); return "" }
            if (!ok) {
                lastWhy = PhoneSwitch.lastFail.ifEmpty { "it didn't come up" }.removeSuffix(".")
                if (ev.skipSetup || Outcome.byUser(lastWhy)) { ev.skipSetup = false; Mover.note(p, ev, "Skipped · sending over the router"); return "skipped" }
                Core.awaitControl(p, 10_000); Mover.note(p, ev, "Wi-Fi Direct isn't up yet · sending over the router", "skip"); continue
            }
            noteSetup(p, took)
            // Ready: the sum once more, with what the router does now.
            val nowDoes = Pace.avg(ev, 4_000).takeIf { it > 0 } ?: router; val ch = Routes.routerFreq(); val side = p.linkFreq > 0 && ch > 0 && PhoneSwitch.chan(p.linkFreq) != PhoneSwitch.chan(ch)
            val wd2 = if (known > 0 || !side) wd else wd / 2; val rest2 = left(p, ev); val s2 = Gov.ask(rest2, nowDoes, wd2, known > 0, false, 0.0)
            log("${ev.title}: ready after ${SpeedState.fmt(took)} s · router now ${mb(nowDoes)} MB/s · ${Platform.size(rest2)} left · Wi-Fi Direct ${mb(wd2)}${if (wd2 < wd) " (half the hope: not on the router's channel)" else ""} · ${s2.sum?.let { "saves ${Math.round(it.saves)} s · " } ?: ""}${if (s2.go) "moving over" else "closing it again: ${s2.why}"}")
            if (!s2.go) { Sender.thin(p, false); PhoneSwitch.deactivate(p, say = false); Mover.note(p, ev, ""); return "" }
            // The router's steady seconds before the build, or what it did when the link was ready, if that was more.
            val against = maxOf(if (steady > 0) steady else nowDoes, nowDoes); opened[p.id] = p.linkNo
            val w = Mover.carry(p, job, "direct")
            if (w != null) { lastWhy = w; Hosts.failed(p, "direct", h.id); Core.awaitControl(p, 10_000); if (going()) Mover.note(p, ev, "Wi-Fi Direct didn't carry the file · sending over the router"); continue }
            trial(p, job, h.id, against, going); return "up"
        }
        log("${ev.title}: no Wi-Fi Direct after three tries ($lastWhy)"); if (going()) { Mover.note(p, ev, "Wi-Fi Direct didn't work ($lastWhy) · sending over the router", "again:direct"); Mover.offerHotspot(p, job, router) }
        return "no"
    }

    private fun trial(p: Peer, job: OutgoingJob, host: String, router: Double, going: () -> Boolean) {
        val ev = job.ev; val t = Gov.Trial(router); val m = Meter(ev); val cuts = job.cuts; var odd = 0
        while (going()) {
            Thread.sleep(1000); val v = m.tick()
            if (job.cuts != cuts || ev.route != "direct" || p.activeRoute != "direct" || p.manualRoute != null) { log("${ev.title}: no verdict on Wi-Fi Direct, the route changed"); return }
            if (v < 0) { if (++odd > 60) return; continue }
            val x = t.tick(v, left(p, ev)) ?: continue
            val learn = !ev.diskSlow() && !tiny(ev); if (learn) { note(p, host, true, t.speed); Auto.note(p, ev.learnRoute, true, t.speed, Auto.Say.HALF, Hop.linkFreq(p)) }
            log("${ev.title}: trial of Wi-Fi Direct: ${mb(t.speed)} MB/s against the router's ${mb(router)} · $x${if (learn) "" else " · not learned: the storage or the many files are the slow part"}")
            // Going back costs a moment as well: not for a file that's nearly done (two virtual phones: back with one second left).
            if (x != "stay" && nearly(p, ev, t.speed)) { log("${ev.title}: under ${Gov.LEFT.toInt()} s left, so it ends where it is"); return }
            if (x != "stay") { if (ev.diskSlow()) { log("${ev.title}: the storage is the slow part, so it stays"); return }; home(p, job, "Wi-Fi Direct was slower here (${mb(t.speed)} against ${mb(router)} MB/s)") }
            else Mover.note(p, ev, "Moved to Wi-Fi Direct · ${mb(router)} → ${mb(t.speed)} MB/s", "back")
            return
        }
        log("${ev.title}: done before Wi-Fi Direct could be judged: nothing recorded")
    }
    /** Opening and saving thousands of small files says nothing about the link. */
    private fun tiny(ev: TransferEvent) = ev.files > 50 && ev.total / ev.files < (1L shl 20)

    private fun nearly(p: Peer, ev: TransferEvent, v: Double) = v > 0 && left(p, ev) * 8.0 / (v * 1e6) < Gov.LEFT

    private fun home(p: Peer, job: OutgoingJob, why: String) {
        log("${job.ev.title}: back to the router: $why"); opened.remove(p.id); job.home = true
        Mover.note(p, job.ev, "Back on the router: $why"); Mover.around(p, "the router") { PhoneSwitch.deactivate(p, say = false) }
    }
}
