package com.ashesremain.velox.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

/**
 * Phone ↔ phone fast routes, next to the shared router:
 *  - Wi-Fi Direct: one phone hosts a group, the other joins with Android's Wi-Fi Direct connect. Both stay on Wi-Fi.
 *  - Hotspot: the other phone joins as ordinary Wi-Fi (the way Feem and Zapya do it), in this order:
 *      1. a Wi-Fi Direct group used as a hotspot (works on nearly every phone, keeps the host on its Wi-Fi),
 *      2. Android's local-only hotspot (when a group can't be made).
 *    The host's address always comes from the joined network's gateway; sockets are bound to that network.
 * Either phone can host. v0.2.0: who hosts comes from both phones' report cards and per-host records ([Hosts]), never
 * from "the way that worked last time". Setups run inside the time budget (tests wait while progress shows).
 */
object PhoneSwitch {
    /** About how long a test's parts take, for "about N min left" (s). */
    /** About how long the router and one host of a fast route take: 20 s of copying, and setting it up (only for the time left, in words). */
    private const val ROUTER_S = 30
    private const val WAY_S = 45
    @Volatile private var restWays = 0
    private const val SLOW = 160.0                 // Mbit/s = 20 MB/s
    private const val ROUTER_FRESH = 3_600_000L
    private const val FAST_FRESH = 7L * 86_400_000L
    private val COST = mapOf("direct" to 12.0, "hotspot" to 10.0)   // seconds to set each up
    @Volatile private var lastBusy = 0L
    @Volatile private var watching = false
    /** Set up with no shared router (Bluetooth or QR): nothing to go back to, so it's held 5 minutes when idle. */
    /** The peer a setup is running with (one setup at a time). */
    @Volatile private var setupWith: String? = null
    /** "All routes" is running: never wait for the user (no join-by-hand). */
    @Volatile var allRace = false

    private fun prefs() = Core.ctx.prefs()
    private fun load(key: String) = try { JSONObject(prefs().getString(key, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun routerKey(p: Peer) = "rt_${p.id}_${Beacon.wifiSsid().ifEmpty { "none" }}"

    /** A tiny speed history per route: the last 3 good results (speed and date), nothing older than 30 days. */
    const val HIST_DAYS = 30
    fun hist(prev: JSONObject?, ok: Boolean, mbps: Double): JSONArray {
        val out = JSONArray()
        val keep = ArrayList<JSONObject>()
        prev?.optJSONArray("hist")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (now() - it.optLong("at") < HIST_DAYS * 86400_000L) keep += it } }
        if (ok && mbps > 0) keep += JSONObject().put("m", mbps).put("at", now())
        keep.takeLast(3).forEach { out.put(it) }
        return out
    }

    /** [out]: this phone → the other, [back]: the other way (0: not known). */
    fun saveRouter(p: Peer, mbps: Double, out: Double = 0.0, back: Double = 0.0) =
        prefs().edit().putString(routerKey(p), JSONObject().put("score", mbps).put("at", now()).put("out", out).put("in", back)
            .put("hist", hist(load(routerKey(p)), true, mbps)).toString()).apply()

    fun saveRoute(p: Peer, route: String, ok: Boolean, mbps: Double) {
        val all = load("rs_${p.id}")
        val prev = all.optJSONObject(route)
        all.put(route, JSONObject().put("ok", ok).put("score", mbps).put("at", now())
            .put("everOk", ok || prev?.optBoolean("everOk") == true)
            .put("lastOk", if (ok) mbps else prev?.optDouble("lastOk", 0.0) ?: 0.0)
            .put("hist", hist(prev, ok, mbps)))
        val e = prefs().edit().putString("rs_${p.id}", all.toString())
        if (ok) e.remove("rf_${p.id}_$route") else e.putLong("rf_${p.id}_$route", now())
        e.apply()
    }

    fun saveDirect(p: Peer, ok: Boolean, mbps: Double) = saveRoute(p, "direct", ok, mbps)

    /** Both phones clean up, and the background connection goes back to the router (when they share one). Returns what's still open. */
    private fun cleanBoth(p: Peer): String {
        val left = Clean.both(p, "a speed test with ${p.name}", test = true)
        rehome(p)
        return left
    }

    /** The background connection rides the router again (not a link a test just closed). */
    private fun rehome(p: Peer) {
        if (viaRouter(p)) return
        val rip = routerIpOf(p) ?: return
        Dbg.log("route", "moving the connection with ${p.name} back to the router ($rip)")
        Core.dial(p, rip)
        val until = now() + 5_000
        while (now() < until && !viaRouter(p) && !Budget.stopped) Thread.sleep(200)
    }

    /** The other phone's address on our router, if it's really there (seen lately and on our router's network). */
    private fun routerIpOf(p: Peer): String? {
        if (viaRouter(p)) return p.control?.remoteIp
        val theirs = p.addrs["router"] ?: return null
        if (now() - (p.seen["router"] ?: 0L) > 90_000) return null
        val mine = ownRouterIps()
        return theirs.takeIf { t -> mine.any { Proto.net(it) == Proto.net(t) } }
    }

    private fun ownRouterIps(): List<String> = Home.addresses()

    /**
     * Both phones really are on the same router: decided from the router itself (their address on our router's
     * network answers), not from which path the background connection happens to use right now.
     */
    fun sameRouter(p: Peer): Boolean {
        if (viaRouter(p)) return true
        val rip = routerIpOf(p) ?: return false
        return Speed.probe(rip) == null
    }

    /** This phone's latest result per route with another phone (the same table the other phone builds). */
    fun table(p: Peer): JSONArray {
        val out = JSONArray()
        val r = load(routerKey(p))
        if (r.has("score")) out.put(JSONObject().put("route", "router").put("mbps", r.optDouble("score")).put("ok", true).put("at", r.optLong("at")).put("hist", earlier(r)).put("out", r.optDouble("out", 0.0)).put("in", r.optDouble("in", 0.0)))
        val all = load("rs_${p.id}")
        for (k in listOf("direct", "hotspot")) all.optJSONObject(k)?.let {
            out.put(JSONObject().put("route", k).put("mbps", it.optDouble("score")).put("ok", it.optBoolean("ok")).put("at", it.optLong("at")).put("hist", earlier(it)).put("out", Hosts.dir(p, k, true)).put("in", Hosts.dir(p, k, false)))
        }
        return out
    }

    /** The earlier results (not the latest), in Mbit/s, for the "before:" hint. */
    private fun earlier(o: JSONObject): JSONArray {
        val a = o.optJSONArray("hist") ?: return JSONArray()
        val out = JSONArray()
        val n = a.length() - (if (o.optBoolean("ok", true)) 1 else 0)
        for (i in 0 until n.coerceAtLeast(0)) a.optJSONObject(i)?.let { if (now() - it.optLong("at") < HIST_DAYS * 86400_000L) out.put(it.optDouble("m")) }
        return out
    }

    /** Forgets every speed result and learned setting with this device (Clear chat's checkbox). */
    fun forget(p: Peer) {
        val e = prefs().edit()
        for (k in prefs().all.keys) if (k.contains(p.id) && listOf("rs_", "rt_", "bs2_", "bs_", "way_", "rf_", "tbl_", "tdls_", "fm_").any { k.startsWith(it) }) e.remove(k)
        e.apply()
        Hosts.forget(p)
        Dbg.log("route", "forgot speed results with ${p.name}")
    }

    /** A method that just failed isn't repeated straight away (v0.2.0): e.g. no group-as-hotspot from a group that failed. */
    private val justFailed = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun failedNow(key: String) = now() - (justFailed[key] ?: 0L) < 3 * 60_000L

    /** A test the user started tries everything, whatever failed before (v0.2.3). */
    private fun handTest() = SpeedState.running.value

    /** Two "joined but no address" failures in a row: the hint that fixed it on 22 Dec. */
    private fun noAddress(p: Peer, e: Exception) {
        if (e.message?.contains("no address") != true) return
        val n = prefs().getInt("p2p_noaddr", 0) + 1
        prefs().edit().putInt("p2p_noaddr", n).apply()
        if (n >= 2) p.add(InfoEvent("Wi-Fi Direct looks stuck: turn Wi-Fi off and on"))
    }

    /** Every finished transfer is also a measurement of the route it used. */
    fun record(p: Peer, on: String, bytes: Long, ms: Long, out: Boolean, slowDisk: Boolean, ev: TransferEvent) {
        if (on == Wfd.KEY) { Dbg.log("wfd", "a file ${if (out) "to" else "from"} ${p.name}: ${Platform.size(bytes)} in ${SpeedState.fmt(ms / 1000.0)} s, ${SpeedState.mb(if (ms > 0) bytes * 8.0 / ms / 1000.0 else 0.0)}${if (slowDisk) ", held back by a storage" else ""} (Auto learns nothing from it)"); return }
        val route = if (on == ev.route) ev.learnRoute else on       // joined as ordinary Wi-Fi: a hotspot's number (v0.2.5.5)
        // Full speed and the slow start are two things (v0.2.5.2): the start goes down as seconds.
        // On more than one route (v0.2.5.3): only the part since the last change belongs to this one.
        val s = Pace.steady(ev); val full = s.mbps; val r0 = route.ifEmpty { "router" }
        val all = if (ms > 0 && ev.turns == 0) bytes * 8.0 / ms / 1000.0 else 0.0
        if (ms > 0 && !slowDisk && maxOf(all, full) > 0) {
            // Too short to have a full speed: it only counts when it did better than what's known.
            if (s.secs >= 10) Auto.note(p, r0, out, maxOf(all, full), Auto.Say.ALL, Hop.linkFreq(p))
            else if (bytes >= (200L shl 20) && (full > 0 || all > Auto.know(p, r0, out))) Auto.note(p, r0, out, maxOf(all, full), Auto.Say.HALF, Hop.linkFreq(p))
            // A link's start: only one that was made for this file, came up at the first try and carried it to the end.
            if (full > 0 && ev.startFor == r0 && ev.turns <= 1 && ms < 85_000 && bytes >= (200L shl 20)) Auto.noteStart(p, r0, ms / 1000.0 - bytes * 8.0 / (full * 1e6))
        }
        if (!slowDisk && bytes >= (200L shl 20)) Auto.clearStorage(p, out, maxOf(all, full))
        if (slowDisk && bytes >= (200L shl 20)) Auto.noteStorage(p, out, maxOf(full, if (ms > 0) bytes * 8.0 / ms / 1000.0 else 0.0), bytes, "file over ${ev.via}")
        // Only big transfers count (short ones never reach full speed), averaged with what's saved.
        if (p.plat != "android" || bytes < (1L shl 30) || ms <= 0) return
        run {
            if (ev.diskSlow()) { Dbg.log("route", "${p.nameOf(route)} with ${p.name}: the storage was the slow part (${ev.diskShare()} % / ${ev.otherDisk} %), so nothing is learned about the route"); return }
        }
        val mbps = maxOf(all, full); if (mbps <= 0) return
        if (route == "direct" || route == "hotspot") {
            // v0.2.0: the transfer refines the host's record too (this phone's direction only).
            val host = if (p.linkHow.startsWith("us")) "us" else if (p.linkHow.startsWith("them")) "them" else ""
            if (host.isNotEmpty()) {
                if (ev.mine) Hosts.measured(p, route, host, mbps, 0.0, p.linkFreq) else Hosts.measured(p, route, host, 0.0, mbps, p.linkFreq) }
            val old = load("rs_${p.id}").optJSONObject(route)
            val v = if (old != null && old.optBoolean("ok") && old.optDouble("score") > 0) (old.optDouble("score") + mbps) / 2 else mbps
            saveRoute(p, route, true, v)
        } else if (route == "router" || route.isEmpty()) {
            val old = load(routerKey(p))
            saveRouter(p, if (old.has("score") && now() - old.optLong("at") < ROUTER_FRESH) (old.optDouble("score") + mbps) / 2 else mbps)
        }
    }

    /** Saved figures for the speed screen: route to (Mbit/s, ok, when). */
    fun summary(p: Peer): Map<String, Triple<Double, Boolean, Long>> {
        val m = LinkedHashMap<String, Triple<Double, Boolean, Long>>()
        val rs = load("rs_${p.id}")
        for (r in listOf("hotspot", "direct")) rs.optJSONObject(r)?.let { m[r] = Triple(it.optDouble("score"), it.optBoolean("ok"), it.optLong("at")) }
        load(routerKey(p)).takeIf { it.has("score") }?.let { m["router"] = Triple(it.optDouble("score"), true, it.optLong("at")) }
        return m
    }

    fun busy() { lastBusy = now() }

    private fun viaRouter(p: Peer) = p.control != null && Proto.routeOf(p.control?.remoteIp) == "router"

    /** Another phone asks us to host or join: refused while we test, or while we set something up ourselves. */
    fun refuse(p: Peer): Boolean {
        // A test is running: only the device it's with may set things up (it leads the test). Earlier this
        // turned the PC down in a test the phone itself had asked the PC to run.
        if (SpeedState.running.value && SpeedState.peer?.id != p.id) return true
        // A file or a test with a third device has this phone (v0.2.5.4).
        if (Turn.others(p)) return true
        val w = setupWith ?: return false
        return !(w == p.id && Core.myId > p.id)   // both started at once with each other: the higher id gives way
    }

    /** A link is being set up right now, here or with this phone's help. */
    fun settingUp() = setupWith != null || Budget.anyActive()

    /** One setup per phone at a time (v0.2.4): two at once made two groups, and the file fell to 0 MB/s (25 Dec). */
    private val setupLock = java.util.concurrent.locks.ReentrantLock()
    @Volatile private var curRun: Any? = null
    /** Counts the picks by hand: an older one that's still being set up never wins over a newer one (v0.2.4). */
    private val pickNo = java.util.concurrent.atomic.AtomicInteger()

    private fun takeTurn() {
        val t0 = now(); var said = false
        while (!setupLock.tryLock(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (!said) { said = true; Dbg.log("route", "another setup is still running: waiting for its end") }
            Budget.hold()
            if (Budget.stopped) throw IllegalStateException("stopped")
            if (now() - t0 > 80_000) throw IllegalStateException("another setup is still running")
        }
    }

    private inline fun <T> setup(p: Peer, block: () -> T): T {
        try { takeTurn() } catch (e: IllegalStateException) { lastFail = e.message ?: ""; throw e }
        val prev = setupWith; val prevRun = curRun
        setupWith = p.id; curRun = Budget.handle() ?: prevRun
        try { return block() } finally { setupWith = prev; curRun = prevRun; setupLock.unlock() }
    }

    /** Your pick ends whatever Velox is setting up by itself, and waits until that has cleaned up. */
    private fun stopSetup(why: String) {
        val r = curRun ?: return
        Dbg.log("route", "$why: the setup that's still running stops")
        Budget.stopRun(r); Routes.stopJoin()
        val until = now() + 12_000
        while (setupLock.isLocked && !setupLock.isHeldByCurrentThread && now() < until) Thread.sleep(200)
    }

    /** Runs [block] with its own time limit unless a test (or another caller) already set one. */
    private inline fun <T> limited(ms: Long, block: () -> T): T {
        if (Budget.active) return block()
        Budget.start(ms)
        try { return block() } finally { Budget.finish() }
    }

    /** Asks [p] something over the control link and waits for the reply (within the budget). */
    @Volatile private var unsent = ""        // why the last question never left this phone: that's no "no answer"
    private fun ask(p: Peer, key: String, msg: JSONObject, ms: Long): JSONObject? {
        // Home on its Wi-Fi isn't connected yet (v0.2.5.1; seen 26 Dec: asked 0.4 s after coming home, "no answer" at once).
        if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, minOf(10_000L, Budget.left())) }
        val f = CompletableFuture<JSONObject>()
        // A question gets a receipt, and is asked again after 3 s without one (v0.2.5.4; 27 Dec: one got lost while the other phone
        // was reconnecting, and 15 s went by). It counts once there, however often it arrives.
        val sure = Turn.knows(p); val rid = if (sure) java.util.UUID.randomUUID().toString().take(12) else ""; val got = CompletableFuture<JSONObject>()
        if (sure) { msg.put("rid", rid); Core.pending["got:$rid"] = got }
        Core.pending[key] = f; unsent = ""
        try {
            if (!Core.send(p, msg)) { unsent = if (p.control != null && !Trust.isOpen(p)) "${p.name} isn't accepted" else "the devices weren't connected yet"; return null }
            return try {
                val t0 = now(); var r: JSONObject? = null; var n = 0
                while (sure && r == null && !got.isDone && n < 4 && now() - t0 < ms && !Budget.stopped) {
                    r = Budget.await(f, 3_000)
                    if (r == null && !got.isDone && !Budget.stopped) { n++; Dbg.log("net", "no receipt from ${p.name} for ${msg.optString("t")}: asked again"); if (p.control == null) Core.awaitControl(p, 3_000); Core.send(p, msg) }
                }
                // The question arrived. The answer can get lost as well (v0.2.5.6; 30 Dec: 15 s lost): asked again, and the same answer comes.
                while (r == null && Turn.knows6(p) && now() - t0 < ms - 7_000 && !Budget.stopped) {
                    r = Budget.await(f, 7_000)
                    if (r == null && !Budget.stopped && p.control != null) Core.send(p, msg)
                }
                r ?: Budget.await(f, (ms - (now() - t0)).coerceAtLeast(500))
            } catch (_: Exception) { null }
        } finally { Core.pending.remove(key); if (sure) Core.pending.remove("got:$rid") }
    }

    /** Is [p]'s hotspot [ssid] still open? Null: no answer. */
    fun askOpen(p: Peer, ssid: String): Boolean? {
        val f = CompletableFuture<JSONObject>(); Core.pending["hsq:" + p.id] = f
        try { return if (!Core.send(p, Proto.obj("t" to "hs_q", "ssid" to ssid))) null else try { f.get(3, java.util.concurrent.TimeUnit.SECONDS).optBoolean("up") } catch (_: Exception) { null } }
        finally { Core.pending.remove("hsq:" + p.id, f) }
    }
    /** The joining phone gave a sign of life in the last [ms]: it still looks for this phone's hotspot, or its question is open. */
    private fun stillJoining(p: Peer, ms: Long = 10_000) = now() - Routes.lookedAt < ms || Routes.remoteJoin.value?.first == p.id

    /** Points transfers to [p] at [ip] and checks it answers there (2 s). */
    private fun useLink(p: Peer, ip: String, route: String, factory: javax.net.SocketFactory?, how: String = ""): Boolean {
        Proto.learn(ip, route)
        // How it's joined first, then the route: for a second a phone called its hotspot link Wi-Fi Direct (v0.2.5.6).
        if (how.isNotEmpty()) p.linkHow = how
        p.routeFactory = factory; p.routeIp = ip; p.activeRoute = route
        // A freshly made link can need a few seconds before it carries traffic.
        repeat(4) { if (Core.reachable(p)) return true; if (Budget.over()) return@repeat; Budget.sleep(1000) }
        Dbg.log("route", "$route link to ${p.name} at $ip doesn't answer")
        p.routeIp = null; p.routeFactory = null; p.activeRoute = null
        return false
    }

    // ---------------- Wi-Fi Direct ----------------
    /**
     * Sets up Wi-Fi Direct with [p], within the budget. Who hosts: [Hosts.order] (report cards, then records); [only]
     * forces one host (a deep test measures each). With no record, the group's band is checked the moment it opens:
     * 2.4 GHz → the other phone tries once and the better band stays.
     */
    fun activate(p: Peer, only: String? = null, home: Boolean = true): Boolean = setup(p) {
        busy()
        try {
            if (p.activeRoute == "direct" && only == null) { if (Core.reachable(p)) return true; p.routeIp = null; p.activeRoute = null }
            // Every change of route goes home first (v0.2.4): the old link closes, both are back on the router, then the new one.
            if (p.activeRoute != null) deactivate(p, say = false)
            if (home) { Home.await(5_000); Home.both(p, "before Wi-Fi Direct", 5_000) }
            startClean(p, "Wi-Fi Direct with ${p.name}")
            if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Wi-Fi Direct between phones needs Android 10 or newer")
            if (!Radios.wifiOn() && !Radios.needWifi(30_000, "the connection with ${p.name}")) throw IllegalStateException("${Core.myName}'s Wi-Fi is off (it wasn't turned on in 30 s)")
            // v0.2.0: any working connection can set it up (not only "both on the same Wi-Fi").
            val shared = sameRouter(p) || p.control != null
            p.noRouter = !sameRouter(p)
            if (!shared) {
                // Over Bluetooth the other phone always hosts: that's no answer to "this phone hosts" (a test named the wrong host).
                if (only == "us") throw IllegalStateException("the devices weren't connected yet")
                try { return activateOverBt(p) }
                catch (e: BackAgain) { Dbg.log("route", "${p.name} is back on the router: no need to wait for Bluetooth any longer"); p.noRouter = false }
            }
            // For a file that's running, a way that's known to need a tap isn't tried at all (v0.2.5.3): it can't work, and costs time.
            val plans = if (only != null) listOf(only) else Hosts.order(p, "direct").let { l -> if (Routes.quietJoin.get() != true) l else l.filter { !Hosts.tapped(p, it) }.ifEmpty { l.take(1) } }
            var why = ""
            fun attempt(plan: String, share: Long): Boolean = try {
                Budget.step(share) { if (plan == "them") directThem(p) else directUs(p) }
            } catch (e: Exception) {
                why = e.message ?: e.toString(); Dbg.log("route", "direct, ${Hosts.name(p, plan)} hosting, failed: $why")
                // Skipped or stopped by you: not a failure of the route (v0.2.2).
                if (why.contains("your tap")) Hosts.needsTap(p, "direct", plan) else if (why.contains("off the router")) Hosts.notByItself(p, "direct", plan)
                else if (!Outcome.byUser(why) && !Budget.stopped && !Bad.unfair(p, why)) { if (why.contains("couldn't host")) justFailed["direct:$plan"] = now(); Hosts.failed(p, "direct", plan); noAddress(p, e) }
                false
            }
            // Picked by hand, both on a router: each host once with real Wi-Fi Direct, then the first one again, any way there is.
            val gentle = only == null && !handTest() && plans.size > 1 && Home.onRouter() && Routes.quietJoin.get() != true
            val tries = if (gentle) plans + plans.first() else plans
            for ((i, plan) in tries.withIndex()) {
                keepHome.set(gentle && i < plans.size)
                if (Budget.over()) { if (why.isEmpty()) why = "not in time"; break }
                // The joining phone always gets its full time (at least ~20 s for its address, v0.2.0), and the
                // other way round still has a fair share after it.
                val share = if (i == tries.size - 1) Budget.left() else if (gentle) minOf(26_000L, Budget.left()) else minOf(34_000L, Budget.left() - 26_000L).coerceAtLeast(26_000L)
                if (!attempt(plan, share)) continue
                prefs().edit().remove("p2p_noaddr").apply()
                Hosts.up(p, "direct", plan, p.linkFreq)
                // No record of the other host's band and this group is on 2.4 GHz: the other phone tries once.
                val other = Hosts.other(plan)
                if (only == null && i == 0 && p.linkFreq in 1..4899 && Hosts.band(p, "direct", other) == 0 && !Budget.over() && Budget.left() > 25_000) {
                    SpeedState.line("Wi-Fi Direct came up on 2.4 GHz with ${Hosts.name(p, plan)} hosting: trying ${Hosts.name(p, other)} once")
                    Dbg.log("route", "group on 2.4 GHz (${p.linkFreq} MHz): trying the other host once")
                    deactivate(p, say = false); Budget.sleep(1500)
                    if (attempt(other, Budget.left() - 2_000)) {
                        Hosts.up(p, "direct", other, p.linkFreq)
                        val better = p.linkFreq >= 4900
                        Dbg.log("route", "with ${Hosts.name(p, other)} hosting: ${p.linkFreq} MHz, ${if (better) "better: kept" else "no better: kept anyway (same band)"}")
                        announce(p, other); return true
                    }
                    // The other way didn't come up: back to the first one.
                    if (!Budget.over() && attempt(plan, Budget.left())) { announce(p, plan); return true }
                    break
                }
                announce(p, plan)
                return true
            }
            throw IllegalStateException(why.ifEmpty { "couldn't connect" })
        } catch (e: Exception) {
            keepHome.set(false); lastFail = e.message ?: ""
            p.add(InfoEvent("Wi-Fi Direct failed: ${e.message ?: e}"))
            Routes.leaveP2p()
            p.routeIp = null; p.routeFactory = null; if (p.activeRoute == "direct") p.activeRoute = null
            return false
        }
    }

    /** Nothing old open on either device before anything new (v0.2.5.4). What can't be closed blocks this route, and only this one. */
    private fun startClean(p: Peer, why: String) {
        val byHand = Routes.quietJoin.get() != true && !handTest()
        val left = Clean.both(p, why, byHand, test = handTest())
        if (left.isNotEmpty()) throw IllegalStateException(left)
    }

    private fun announce(p: Peer, plan: String) {
        keepHome.set(false)
        p.add(InfoEvent("Now on ${if (p.asWifi) "the hotspot" else "Wi-Fi Direct"} (${if (plan == "them") "${p.name} hosts" else "this phone hosts"})" + if (p.asWifi) ": Wi-Fi Direct couldn't join, ordinary Wi-Fi did" else ""))
        Core.publish(); watch(p)
    }

    /** The group we joined as ordinary Wi-Fi (the second way), while it carries a Wi-Fi Direct route. */
    @Volatile private var groupWifi: Pair<Peer, Routes.Joined>? = null
    private fun leaveGroupWifi() { val g = groupWifi; groupWifi = null; g?.second?.leave?.invoke() }
    fun dropGroupWifi() = leaveGroupWifi()

    /** Android dropped a network Velox joined. */
    fun groupLost(n: android.net.Network) {
        val (p, jn) = groupWifi ?: return
        if (jn.network != n) return
        groupWifi = null; jn.leave()
        if (p.activeRoute == "direct") { p.routeIp = null; p.routeFactory = null; p.activeRoute = null; p.linkHow = ""; p.lostAt = 0; p.add(InfoEvent("The hotspot link ended")); Core.publish() }
    }

    /**
     * v0.2.3, into [p]'s group: Android's Wi-Fi Direct connect first; if this phone never gets in (the Red Magic with
     * the S9's group, every time), the same group as ordinary Wi-Fi, which worked in under a second. A phone whose
     * connect failed twice starts with Wi-Fi, except in a test started by hand (that tries everything).
     */
    private fun enterGroup(p: Peer, ssid: String, pass: String, freq: Int, sec: String = "", reopen: (() -> JSONObject?)? = null): Triple<String, String?, Routes.Joined?> {
        fun asWifi(jn: Routes.Joined): Triple<String, String?, Routes.Joined?> {
            val host = jn.gateway ?: run { jn.leave(); throw IllegalStateException("joined, but found no host address") }
            groupWifi = p to jn
            return Triple(host, jn.myIp, jn)
        }
        var notSeen = Routes.connectBroken()
        Routes.onGroupAsWifi(ssid)?.let { Dbg.log("p2p", "already on $ssid as ordinary Wi-Fi: using that link (no second join)"); return asWifi(it) }
        if (Build.VERSION.SDK_INT >= 29 && (!Routes.connectBroken() || handTest())) try {
            val gip = Routes.joinP2p(ssid, pass, freq)
            return Triple(gip, Routes.ipNear(gip), null)
        } catch (e: Exception) {
            if (Budget.stopped || Outcome.byUser(e.message ?: "")) throw e
            Dbg.log("p2p", "Wi-Fi Direct connect didn't get in (${e.message})")
            if (SpeedState.running.value) SpeedState.line("Joining ${p.name} as ordinary Wi-Fi…")
            notSeen = !Routes.sawGroup
        } else Dbg.log("p2p", "this phone's Wi-Fi Direct connect fails: joining $ssid as Wi-Fi right away")
        // By itself, Velox never takes a phone off the router for this (v0.2.5): the file is running over it.
        if ((Routes.quietJoin.get() == true || keepHome.get() == true) && Home.onRouter()) throw IllegalStateException("that would take ${Core.myName} off the router")
        Budget.atLeast(20_000)
        // As ordinary Wi-Fi the group has to speak plain WPA2 (v0.2.4): the Red Magic never got into one that offers WPA2
        // and WPA3 together (Android 16+). The host opens it again that way; if it can't, it's tried as it is.
        var s = ssid; var pw = pass
        if (sec == "mix" && reopen != null) {
            Dbg.log("p2p", "$ssid offers WPA2 and WPA3 together: asking ${p.name} to open it with WPA2 only")
            reopen()?.takeIf { it.optString("t") == "p2p_ready" }?.let { s = it.getString("ssid"); pw = it.getString("pass") }
        }
        if (Hosts.locked(p, "them")) throw IllegalStateException("${Core.myName} can't open the lock of ${p.name}'s group as ordinary Wi-Fi")
        Routes.joinPeer = p.id
        if (notSeen) Routes.lastTry.set(freq)
        return try { asWifi(Routes.joinWifi(s, pw, pc = false)) }
            catch (e: Routes.InByDirect) { Triple(e.gip, Routes.ipNear(e.gip), null) }
            catch (e: LockRefused) { Hosts.lockRefused(p, "them"); throw e }
            finally { Routes.joinPeer = null; Routes.lastTry.set(null) }
    }

    /** They host, we join with Wi-Fi Direct connect (or as Wi-Fi). */
    private fun directThem(p: Peer): Boolean {
        // Just home, or just cut off: nobody to ask yet. That says nothing about who can host (v0.2.5).
        if (p.control == null && !Core.awaitControl(p, minOf(10_000L, Budget.left()))) throw IllegalStateException("the devices weren't connected yet")
        p.add(InfoEvent("Asking ${p.name} to host Wi-Fi Direct…"))
        val creds = ask(p, "p2p:" + p.id, Proto.obj("t" to "p2p_create"), 22_000)
        if (creds == null && unsent.isNotEmpty()) throw IllegalStateException(unsent)
        if (creds == null && p.control == null) throw IllegalStateException("${p.name} couldn't be asked: the connection was just gone")
        if (creds?.optString("t") != "p2p_ready") throw IllegalStateException("${p.name} couldn't host (${creds?.optString("reason") ?: "no answer"})")
        p.add(InfoEvent("Joining ${creds.optString("ssid")} (both phones keep their Wi-Fi)…"))
        val (gip, my, jn) = try { enterGroup(p, creds.getString("ssid"), creds.getString("pass"), creds.optInt("freq"), creds.optString("sec")) { ask(p, "p2p:" + p.id, Proto.obj("t" to "p2p_create", "wpa2" to true), 20_000) } }
        catch (e: Exception) { Core.sendAny(p, Proto.obj("t" to "p2p_end")); throw e }
        if (!useLink(p, gip, "direct", jn?.factory, if (jn != null) "them_group" else "them")) {
            leaveGroupWifi(); Routes.leaveP2p(); Core.sendAny(p, Proto.obj("t" to "p2p_end"))
            throw IllegalStateException("joined, but ${p.name} doesn't answer on it")
        }
        // Joining as Wi-Fi may have cost this phone its router: the control link comes back over the group.
        if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8_000) }
        // Tell the host our address in its group, so it sends to us that way too.
        (my ?: Routes.ipNear(gip))?.let { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to it, "wifi" to (jn != null))) }
        p.linkHow = if (jn != null) "them_group" else "them"; p.linkFreq = creds.optInt("freq"); p.linkNo = creds.optLong("no")
        val band = bandText(creds.optInt("freq"))
        if (band.isNotEmpty()) p.add(InfoEvent("Wi-Fi Direct group on $band"))
        return true
    }

    /** We host, they join with Wi-Fi Direct connect. */
    /** First both hosts with real Wi-Fi Direct, and only then the way that takes a phone off its router (v0.2.5.6). */
    private val keepHome = object : ThreadLocal<Boolean>() { override fun initialValue() = false }
    private fun directUs(p: Peer): Boolean {
        p.add(InfoEvent("Trying Wi-Fi Direct the other way round (this phone hosts)…"))
        Routes.leaveP2p()
        val f = CompletableFuture<JSONObject>()
        Routes.hostP2p { f.complete(it) }
        val mine = f.getNow(null) ?: Budget.await(f, 20_000)
        if (mine?.optString("t") != "p2p_ready") throw IllegalStateException("this phone couldn't host (${mine?.optString("reason") ?: "no group"})")
        Budget.onStop { Routes.removeP2p() }
        if (p.control == null && !Core.awaitControl(p, minOf(10_000L, Budget.left()))) { Routes.removeP2p(); throw IllegalStateException("the devices weren't connected yet") }
        // The other phone gets our remaining time minus a margin, so it always answers (joined or not) before we
        // give up; we keep the group open until it does.
        // v0.2.1: the joiner waits up to ~34 s (connect + at least 20 s for an address): the group stays open longer.
        // v0.2.3: 14 s to see that Wi-Fi Direct doesn't get in, then the same group as Wi-Fi.
        Budget.atLeast(62_000)
        val ans = ask(p, "p2pjoin:" + p.id, Proto.obj("t" to "p2p_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass"), "freq" to mine.optInt("freq"), "sec" to mine.optString("sec"), "no" to mine.optLong("no"), "quiet" to (Routes.quietJoin.get() == true || keepHome.get() == true), "ms" to (Budget.left() - 2_500).coerceAtLeast(50_000)), 60_000)
        val ip = ans?.optString("ip") ?: ""
        if (ip.isEmpty() || !useLink(p, ip, "direct", null, if (ans?.optBoolean("wifi") == true) "us_group" else "us")) {
            Routes.removeP2p()
            if (ans == null && unsent.isNotEmpty()) throw IllegalStateException(unsent)
            throw IllegalStateException("${p.name} couldn't join this phone's group (${ans?.optString("reason")?.ifEmpty { null } ?: if (ip.isEmpty()) "no answer" else "no reply on it"})")
        }
        p.noRouter = false
        p.linkHow = if (ans?.optBoolean("wifi") == true) "us_group" else "us"; p.linkFreq = Routes.groupFreq().takeIf { it > 0 } ?: mine.optInt("freq"); p.linkNo = mine.optLong("no")
        return true
    }

    /** The other phone can be reached over the router again, while this one was still waiting for its answer over Bluetooth. */
    private class BackAgain : Exception("back on the router")
    /** [ask] over Bluetooth, until it answers, the two meet on the router again, or a newer pick ends it (v0.2.5.5; 29 Dec: 24 s for nothing). */
    private fun overBt(p: Peer, ask: () -> JSONObject): JSONObject {
        val f = CompletableFuture<JSONObject>()
        thread(isDaemon = true, name = "velox-bt-ask") { Dbg.with(p); try { f.complete(ask()) } catch (e: Throwable) { f.completeExceptionally(e) } }
        while (!f.isDone) {
            if (Budget.stopped) throw IllegalStateException("stopped")
            if (viaRouter(p)) throw BackAgain()
            Thread.sleep(200)
        }
        return try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
    }
    /** No shared router: ask over Bluetooth for a group and join it (Wi-Fi Direct connect, else as Wi-Fi). */
    private fun activateOverBt(p: Peer): Boolean {
        if (!p.btHeard) throw IllegalStateException("not reachable (no shared Wi-Fi, not heard over Bluetooth)")
        p.add(InfoEvent("Asking ${p.name} over Bluetooth to create a Wi-Fi Direct group…"))
        val creds = overBt(p) { Beacon.askPhoneGroup(p) }
        if (creds.optString("t") != "p2p_ready") throw IllegalStateException(creds.optString("reason", "group creation failed"))
        val real = if (creds.optString("id").isNotEmpty()) Core.peerFor(creds.optString("id")) else p
        val (ip, _, jn) = enterGroup(real, creds.getString("ssid"), creds.getString("pass"), creds.optInt("freq"))
        real.routeFactory = jn?.factory
        real.linkHow = if (jn != null) "them_group" else "them"; real.linkFreq = creds.optInt("freq")
        real.routeIp = ip; real.activeRoute = "direct"; real.bt = p.bt
        if (real !== p) Beacon.redirect.value = p.id to real.id
        real.lostAt = 0
        Core.dial(real, ip)
        if (!Core.awaitControl(real, 10_000)) {
            leaveGroupWifi(); Routes.leaveP2p(); real.routeIp = null; real.routeFactory = null; real.activeRoute = null
            throw IllegalStateException("joined, but ${p.name} doesn't answer on it")
        }
        p.add(InfoEvent("Now on ${if (real.asWifi) "the hotspot of ${p.name}" else "Wi-Fi Direct"}"))
        Core.publish(); watch(real)
        return true
    }

    /** The other phone asks us to join its group with Wi-Fi Direct connect. Replies with our address in it. */
    fun onJoinRequest(p: Peer, j: JSONObject) {
        if (refuse(p)) { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to "", "swap" to true, "reason" to "busy")); return }
        limited(j.optLong("ms", 25_000).coerceIn(5_000, 90_000)) {
            Routes.quietJoin.set(j.optBoolean("quiet"))
            try {
                val (gip, my, jn) = enterGroup(p, j.getString("ssid"), j.getString("pass"), j.optInt("freq"), j.optString("sec")) { ask(p, "p2p:" + p.id, Proto.obj("t" to "p2p_create", "wpa2" to true), 20_000) }
                Proto.learn(gip, "direct")
                p.linkHow = if (jn != null) "them_group" else "them"
                p.routeIp = gip; p.routeFactory = jn?.factory; p.activeRoute = "direct"; p.linkNo = j.optLong("no")
                if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8_000) }
                Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to (my ?: Routes.ipNear(gip) ?: ""), "swap" to true, "wifi" to (jn != null)))
            } catch (e: Exception) { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to "", "swap" to true, "reason" to (e.message ?: "join failed"))) }
            finally { Routes.quietJoin.set(false) }
        }
    }

    /** The other phone closed its group (or left ours): out of it on this side too, however we were in it. */
    fun onGroupEnd(p: Peer, no: Long = 0L) {
        // It's about an older link than the one that's up now (v0.2.5.4): that one stays.
        if (no > 0 && p.linkNo > 0 && no != p.linkNo && p.activeRoute == "direct") { Dbg.log("p2p", "${p.name} says an older Wi-Fi Direct link ended: ignored"); return }
        if (Turn.live()?.let { it.kind == "file" && it.peer != p.id } == true && p.activeRoute == null) { Dbg.log("p2p", "${p.name} closes a link that isn't there: another device's file keeps this one"); return }
        if (Routes.joinedP2p || groupWifi?.first === p) deactivateQuietly(p) else { if (p.linkHow == "us_group") Thread.sleep(900); Routes.removeP2p() }
        if (Proto.routeOf(p.routeIp) == "direct") { p.routeIp = null; p.routeFactory = null }
        if (p.activeRoute == "direct") p.activeRoute = null
        // This link's number is over with it (v0.2.5.5; 29 Dec: it stayed, and the next link's goodbye was taken for an old one's).
        if (p.activeRoute == null) p.linkNo = 0
        Core.publish()
    }
    private fun deactivateQuietly(p: Peer) { leaveGroupWifi(); if (Routes.joinedP2p) Routes.leaveP2p(); if (p.activeRoute == "direct") { p.routeIp = null; p.routeFactory = null; p.activeRoute = null; p.linkHow = ""; p.linkFreq = 0; p.lostAt = 0 } }

    /** A QR code's group: joined with Wi-Fi Direct, else as Wi-Fi, and held like any other link. */
    fun joinFromQr(p: Peer, ssid: String, pass: String, freq: Int) {
        val (gip, my, jn) = limitedJoin { enterGroup(p, ssid, pass, freq) }
        adopt(p, gip); p.routeFactory = jn?.factory; p.linkHow = if (jn != null) "them_group" else "them"; p.linkFreq = freq
        p.lostAt = 0
        if (p.control == null) Core.dial(p, gip)
        else (my ?: Routes.ipNear(gip))?.let { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to it)) }
    }
    private fun <T> limitedJoin(block: () -> T): T = limited(60_000) { block() }

    /** A link made from a QR code (we already joined): use it and hold it like any other. */
    fun adopt(p: Peer, gip: String) {
        p.noRouter = !viaRouter(p)
        Proto.learn(gip, "direct")
        p.routeIp = gip; p.routeFactory = null; p.activeRoute = "direct"; busy(); watch(p)
    }

    // ---------------- hotspot ----------------
    /**
     * Sets up a hotspot link with [p]: host first by [Hosts.order] (a 5 GHz hotspot first), each host with a group as a
     * hotspot, then Android's local hotspot. [onlyHost] forces one host (a deep test measures each). A method that just
     * failed (a group that failed for Wi-Fi Direct) isn't repeated.
     */
    fun activateHotspot(p: Peer, onlyHost: String? = null, relay: Boolean = false): Boolean = setup(p) {
        busy()
        try {
            if (p.activeRoute == "hotspot" && onlyHost == null) { if (Core.reachable(p)) return true; PhoneHotspot.end(p) }
            if (p.activeRoute != null) deactivate(p, say = false)
            Home.await(); if (!relay) Home.both(p, "before the hotspot")
            // In a test the way home isn't on the clock (v0.2.5): the last part was given up while the phone was still looking for its router.
            if (handTest() && p.control == null) {
                val until = now() + 120_000; var said = false; var wrong = false
                while (p.control == null && now() < until && !Budget.stopped) {
                    // On another network than the other phone: said, with Android's Wi-Fi window, not two minutes of silence (v0.2.5.2).
                    val on = Home.elsewhere.value
                    if (on != null && !wrong) { wrong = true; said = true; SpeedState.line("${Core.myName} is on ${on.ifEmpty { "another Wi-Fi network" }}: tap ${Home.stuck.value?.ifEmpty { null } ?: "your own network"} in the list to go on"); if (Alerts.foreground) Routes.wifiPanel(Home.stuck.value ?: "") }
                    if (!said) { said = true; SpeedState.line(if (Home.onRouter()) "Waiting for ${p.name} to be back on its Wi-Fi…" else "Waiting for ${Core.myName} to be back on its Wi-Fi…") }
                    Budget.hold(); Core.awaitControl(p, 1_000)
                }
            }
            if (!Radios.wifiOn() && !Radios.needWifi(30_000, "the connection with ${p.name}")) throw IllegalStateException("${Core.myName}'s Wi-Fi is off (it wasn't turned on in 30 s)")
            // Any working connection can set it up (v0.2.0); the router is only needed when there's no other.
            // After a leg that changed networks the phones need a while to find each other again: 20 s (v0.2.3; was 6).
            if (p.control == null) Core.awaitControl(p, 20_000)
            if (p.control == null) throw IllegalStateException(if (handTest()) "the devices weren't connected yet" else "no connection to ${p.name} to set the hotspot up (use Scan ▸ QR)")
            p.noRouter = !sameRouter(p)
            startClean(p, "the hotspot with ${p.name}")
            val hosts = if (onlyHost != null) listOf(onlyHost) else Hosts.order(p, "hotspot")
            val plans = hosts.flatMap { h -> listOf("${h}_group", "${h}_lohs") }.filter { pl ->
                // Only when that phone couldn't make its group: a join that failed says nothing about the group (v0.2.3).
                val skip = !handTest() && pl.endsWith("_group") && failedNow("direct:" + pl.substringBefore('_'))
                if (skip) Dbg.log("route", "hotspot: not trying ${Hosts.name(p, pl.substringBefore('_'))}'s group as a hotspot (it couldn't make one a moment ago)")
                val lock = pl.endsWith("_group") && Hosts.locked(p, pl.substringBefore('_'))
                if (lock) Dbg.log("route", "hotspot: ${Hosts.name(p, pl.substringBefore('_'))}'s group has a lock ${if (pl.startsWith("us")) p.name else "this phone"} can't open: not tried")
                !skip && !lock
            }
            if (plans.isEmpty()) throw IllegalStateException("every way was just tried")
            var why = ""; var skipHost = ""
            for ((i, plan) in plans.withIndex()) {
                if (plan.substringBefore('_') == skipHost) continue
                if (Budget.over()) { if (why.isEmpty()) why = "not in time"; break }
                if (!handTest() && failedNow("hotspot:$plan") && plans.size > 1 && i < plans.size - 1) { Dbg.log("route", "hotspot $plan failed a moment ago: skipped"); continue }
                val share = if (i == plans.size - 1) Budget.left() else maxOf(Budget.left() / (plans.size - i), 24_000)
                val ok = try { Budget.step(share) { hotspotPlan(p, plan) } }
                    catch (e: Exception) { why = e.message ?: e.toString(); Dbg.log("route", "hotspot $plan failed: $why"); if (e is LockRefused) { val h = plan.substringBefore('_'); Hosts.lockRefused(p, h); if (onlyHost == null) skipHost = h
                        val next = plans.drop(i + 1).firstOrNull { it.substringBefore('_') != skipHost }
                        if (next != null) p.add(InfoEvent("${Hosts.name(p, h)}'s hotspot has a lock ${Hosts.name(p, Hosts.other(h))} can't open: trying ${if (next.startsWith(h)) "Android's own hotspot on it" else "${Hosts.name(p, Hosts.other(h))}'s hotspot"}"))
                        continue }; if (!Outcome.byUser(why)) justFailed["hotspot:$plan"] = now(); false }
                val host = plan.substringBefore('_')
                if (ok) {
                    Hosts.up(p, "hotspot", host, p.linkFreq)
                    Core.publish(); watch(p)
                    return true
                }
                // Both kinds failed with this host: that's one failure for the host.
                // Skip means "not this one" (v0.2.4): the other phone hosts next. Cancel and Stop end it all.
                if (why.contains("skipped by") && !Budget.stopped && hosts.size > 1 && host == hosts[0]) { skipHost = host; Dbg.log("route", "skipped: now with ${Hosts.name(p, hosts[1])} hosting"); continue }
                if (Outcome.byUser(why) || Budget.stopped) throw IllegalStateException(why.ifEmpty { "stopped" })
                if (plan.endsWith("_lohs") || plans.getOrNull(i + 1)?.startsWith(host) != true) Hosts.failed(p, "hotspot", host)
            }
            throw IllegalStateException(why.ifEmpty { "couldn't connect" })
        } catch (e: Exception) {
            lastFail = e.message ?: ""
            p.add(InfoEvent("Hotspot failed: ${e.message ?: e}"))
            PhoneHotspot.end(p, tell = true)
            return false
        }
    }

    private fun hotspotPlan(p: Peer, plan: String): Boolean {
        val kind = plan.substringAfter('_')          // "group" or "lohs"
        // What the user picked is what it's called everywhere (v0.2.5.4); how it's made stands in the log only.
        val how = if (kind == "group") "made as a group" else "Android's own"
        if (plan.startsWith("them")) {
            p.add(InfoEvent("Asking ${p.name} to open its hotspot…")); Dbg.log("hotspot", "${p.name}'s hotspot: $how")
            val creds = ask(p, "lohs:" + p.id, Proto.obj("t" to "lohs_create", "kind" to kind), 22_000)
            if (creds == null && unsent.isNotEmpty()) throw IllegalStateException(unsent)
            if (creds?.optString("t") != "lohs_ready") throw IllegalStateException("${p.name} couldn't open its hotspot (${creds?.optString("reason") ?: "no answer"})")
            try {
                p.add(InfoEvent("Joining ${p.name}'s hotspot (${creds.optString("ssid")})…"))
                PhoneHotspot.joinAndUse(p, creds, allowManual = true)
            } catch (e: Exception) { Core.sendAny(p, Proto.obj("t" to "lohs_end", "host" to creds.optLong("no"), "lock" to (e is LockRefused), "pass" to Routes.print(creds.optString("pass")))); throw e }
            p.linkHow = plan
            p.add(InfoEvent("Now on ${p.name}'s hotspot${chanNote(p.linkFreq)}"))
            return true
        }
        p.add(InfoEvent("Opening the hotspot on this phone…")); Dbg.log("hotspot", "this phone's hotspot: $how")
        val mf = CompletableFuture<JSONObject>()
        PhoneHotspot.host(kind) { mf.complete(it) }
        val mine = mf.getNow(null) ?: Budget.await(mf, 20_000)
        if (mine?.optString("t") != "lohs_ready") throw IllegalStateException("this phone couldn't open its hotspot (${mine?.optString("reason") ?: "no answer"})")
        Budget.onStop { PhoneHotspot.end(p, tell = true) }
        val ans = ask(p, "lohsjoin:" + p.id, Proto.obj("t" to "lohs_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass"),
            "ip" to mine.optString("ip"), "no" to mine.optLong("no"), "manual" to true, "quiet" to (Routes.quietJoin.get() == true), "ms" to Budget.left()), maxOf(40_000L, Budget.left() + 5_000))
        val ip = ans?.optString("ip") ?: ""
        if (ip.isEmpty() || !useLink(p, ip, "hotspot", null)) {
            if (ans?.optBoolean("lock") == true) PhoneHotspot.sayPass(mine.optString("pass"))
            PhoneHotspot.stopHosting()
            if (ans == null && unsent.isNotEmpty()) throw IllegalStateException(unsent)
            if (ans?.optBoolean("lock") == true) throw LockRefused(ans.optString("reason"))
            throw IllegalStateException("${p.name} couldn't join this phone's hotspot (${ans?.optString("reason")?.ifEmpty { null } ?: if (ip.isEmpty()) "no answer" else "no reply on it"})")
        }
        // The joining phone says which channel it found us on (Android doesn't tell the host its hotspot's channel).
        // Its word counts (v0.2.5.6): Android may have moved the group since it opened.
        p.linkHow = plan; p.linkFreq = ans?.optInt("freq")?.takeIf { it > 0 } ?: Routes.groupFreq().takeIf { it > 0 && kind == "group" } ?: mine.optInt("freq")
        if (kind == "lohs") Prep.sawHotspot(ans?.optInt("freq") ?: 0)
        p.add(InfoEvent("Now on this phone's hotspot (${p.name} joined)${chanNote(p.linkFreq)}"))
        return true
    }

    fun deactivate(p: Peer, say: Boolean = true) {
        if (p.plat == "android" && Home.onRouter() && (p.linkHow == "us_group" || p.activeRoute == "hotspot" && p.linkHow.startsWith("us"))) p.awayAt = now()
        when (p.activeRoute) {
            "hotspot" -> {
                PhoneHotspot.end(p)
                if (say) p.add(InfoEvent("Hotspot closed; back on the router"))
            }
            "direct" -> {
                if (p.linkHow == "external") {
                    // Not ours (made in Android's settings): just stop using it.
                    p.routeIp = null; p.routeFactory = null; p.activeRoute = null; p.linkHow = ""; p.linkFreq = 0
                    Core.publish(); return
                }
                val what = p.linkLabel
                val sent = Core.sendAny(p, Proto.obj("t" to "p2p_end", "no" to p.linkNo))
                Dbg.log("route", "$what with ${p.name} closed · by Velox")
                // The one who joined leaves first, then the host closes (v0.2.4): a phone whose network is pulled away finds home badly.
                if (sent && p.linkHow == "us_group") Thread.sleep(900)
                if (groupWifi != null) leaveGroupWifi()
                if (Routes.joinedP2p) Routes.leaveP2p() else if (Routes.hosting) Routes.removeP2p()
                if (!sent && p.btNearby) thread(isDaemon = true) { Beacon.endPhoneGroup(p) }
                p.routeIp = null; p.routeFactory = null; p.activeRoute = null
                p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
                if (say) p.add(InfoEvent("$what closed; back on the router"))
            }
            else -> return
        }
        p.linkHow = ""; p.linkFreq = 0; p.linkNo = 0; p.noRouter = false
        p.lostAt = 0
        Core.publish()
    }

    // ---------------- channels ----------------
    /** Radar-shared 5 GHz channels (52–144): no phone or PC may host a group or hotspot there. */
    fun isDfs(f: Int) = f in 5250..5730
    fun chan(f: Int) = when { f >= 5925 -> (f - 5950) / 5; f >= 4900 -> (f - 5000) / 5; f == 2484 -> 14; f > 0 -> (f - 2407) / 5; else -> 0 }
    private fun chanNote(f: Int) = if (f > 0) " (${bandText(f)})" else ""

    /**
     * What the channels mean for speed: a device on the router and on a link at once must hop between the two
     * channels when they differ (that's what slowed tonight's tests by up to 10×).
     */
    fun channelVerdict(routerFreq: Int, linkFreq: Int): String = when {
        routerFreq <= 0 || linkFreq <= 0 -> ""
        chan(routerFreq) == chan(linkFreq) && (routerFreq >= 4900) == (linkFreq >= 4900) -> "same channel as the router (${chan(linkFreq)}): no hopping"
        isDfs(routerFreq) -> "router on channel ${chan(routerFreq)} (radar), link on ${chan(linkFreq)}: the radio hops. Set the router to channel 36 for full speed"
        else -> "router on channel ${chan(routerFreq)}, link on ${chan(linkFreq)}: the radio hops between them"
    }

    /** Stop pressed: undo everything a setup may have left, whatever state it was in. */
    fun abortAll(p: Peer) {
        try { deactivate(p, say = false) } catch (_: Exception) {}
        try { PhoneHotspot.end(p, tell = true) } catch (_: Exception) {}
        try { Core.send(p, Proto.obj("t" to "p2p_end")) } catch (_: Exception) {}
        try { leaveGroupWifi(); Routes.leaveP2p(); if (Routes.hosting) Routes.removeP2p() } catch (_: Exception) {}
        p.routeIp = null; p.routeFactory = null; p.activeRoute = null
        Core.publish()
    }

    /** A real call to [p] over the router, whatever link is open. */
    private fun throughRouter(p: Peer): Boolean {
        val ip = p.addrs["router"] ?: return false
        val f = Home.addresses().firstOrNull { Proto.net(it) == Proto.net(ip) }?.let { Routes.factoryOf(it) } ?: return false
        return Speed.probe(ip, f) == null
    }

    private fun watch(p: Peer) {
        KeepAlive.ready(p)
        if (watching) return
        watching = true
        thread(isDaemon = true, name = "route-watch") {
            try {
                var n = 0; var misses = 0
                var bytes = -1L; var movedAt = now(); var homeN = 0; var saidDeaf = false
                while (p.activeRoute != null) {
                    Thread.sleep(1000)
                    val files = Mover.liveWith(p)
                    val sum = files.sumOf { it.done.get() }
                    if (sum != bytes) { bytes = sum; movedAt = now() }
                    if (files.isNotEmpty() && !Governor.on(p)) KeepAlive.touch(p)          // a file on its way, or waiting to go on, holds the link
                    if (SpeedState.running.value || (Core.activeBulk.get() > 0 || p.queue.isNotEmpty()) && now() - movedAt < 30_000) { busy(); KeepAlive.touch(p); misses = 0; continue }
                    // Made only because there was no router (v0.2.4): both are back on one, so it isn't needed any more.
                    if (p.noRouter && files.isEmpty() && p.manualRoute == null && p.linkHow != "external" && p.addrs["router"]?.let { r -> now() - (p.seen["router"] ?: 0L) < 10_000 && Home.addresses().any { Proto.net(it) == Proto.net(r) } } == true) {
                        // Hearing each other isn't reaching each other (v0.2.5.3; 27 Dec: the only link that worked was closed 3 s after it
                        // came up, because the router passed broadcasts and nothing else). A call has to get through first.
                        if (++homeN >= 3 && !throughRouter(p)) { homeN = -30; if (!saidDeaf) { saidDeaf = true; Dbg.log("home", "${p.name} is heard over the router, but a call doesn't get through: the ${p.linkLabel} link stays") } }
                        if (homeN >= 3) { Dbg.log("home", "both are on the router again: the ${p.linkLabel} link made without it closes"); deactivate(p); break }
                    } else homeN = 0
                    // (Two phones with the Governor have one clock for both: it closes there.)
                    if (Governor.on(p)) { } else
                    // Closed 5 min after the last file or message (v0.2.3: one rule for every link).
                    if (KeepAlive.check(p) { deactivate(p, say = false) }) break
                    // An open fast link stays open while Velox runs (like Feem/SHAREit): "Back to router" ends it.
                    // Every 10 s it's checked: if it really died, both phones go back to the router together.
                    if (++n % 10 != 0) continue
                    if (Core.reachable(p, 3000)) { misses = 0; continue }
                    if (++misses >= 2) {
                        p.add(InfoEvent("The ${p.linkLabel} link stopped answering; back on the router"))
                        deactivate(p, say = false); break
                    }
                }
            } finally { watching = false }
        }
    }

    private fun label(r: String) = if (r == "hotspot") "the hotspot" else Proto.routeLabel(r)
    /** "Route: Wi-Fi Direct (chosen)", or what runs instead of it (v0.2.5.6). */
    private fun chosen(p: Peer, r: String) = if (r == "direct" && p.asWifi) "Hotspot now · Wi-Fi Direct chosen" else "Route: ${p.nameOf(r)} (chosen)"

    /** Why the last setup of a route failed, in plain words ("" if unknown). */
    @Volatile var lastFail = ""

    /**
     * Sets [route] up next to a running transfer (v0.2.3). [quiet]: only if nobody has to tap anything, here or there.
     * [run]: gets the handle to stop it with (Skip on the card).
     */
    fun setUp(p: Peer, route: String, quiet: Boolean, out: Boolean? = null, host: String? = null, run: (Any?) -> Unit): Boolean {
        if (p.activeRoute == route && Core.reachable(p)) return true
        Budget.start(if (host != null) 45_000 else 60_000); run(Budget.handle())
        Routes.quietJoin.set(quiet); Hosts.toward.set(out)
        try { return if (route == "direct") activate(p, only = host) else activateHotspot(p) }
        finally { Routes.quietJoin.set(false); Hosts.toward.set(null); Budget.finish() }
    }

    /** Runs the whole test here (as the Test button does) and waits for it to end. */
    /** (For a file that waits for it: a tap it needs is waited for, however long it takes.) */
    fun runTestAndWait(p: Peer) {
        SpeedState.startTest(p, "all", nested = true)
        val until = now() + SpeedState.DEEP_MS + 30_000
        Thread.sleep(500)
        while (SpeedState.running.value && (now() < until || Routes.waitingForUser())) Thread.sleep(500)
    }

    // ---------------- the route picked by hand ----------------
    /** Velox is closing: every open link goes back to how it was (PCs are told to close theirs). */
    fun closeAll() {
        for (q in Core.peers.value) {
            if (q.activeRoute == null) continue
            if (q.plat == "windows") Core.sendAny(q, Proto.obj("t" to "route_close")) else deactivate(q, say = false)
        }
        RouteSwitch.leaveLeftovers()
        Routes.unbind()
        if (PhoneHotspot.hosting) PhoneHotspot.stopHosting()
        if (Routes.hosting) Routes.removeP2p()
    }

    /** A test runs here or on the other device: routes stay as they are until it ends. */
    fun testBusy(p: Peer): Boolean {
        val busy = SpeedState.testingWith() != null
        if (busy) p.add(InfoEvent("A speed test is running: change the route when it ends"))
        return busy
    }

    /** Only the pick (from "Send to"): the link itself is made when the file starts. */
    fun pickOnly(p: Peer, route: String) {
        val want = route.takeIf { it != "auto" }
        if (p.manualRoute == want) return
        p.manualRoute = want; p.pickMine = true; Core.publish()
        // From "Send to": for these files only (v0.2.4).
        if (want != null) thread(isDaemon = true, name = "velox-pick-once") {
            Thread.sleep(10_000); while (Mover.liveWith(p).isNotEmpty()) Thread.sleep(1000)
            if (p.manualRoute == want && p.activeRoute == null) { p.manualRoute = Visit.kept(p); Core.publish() }
        }
        p.add(InfoEvent(if (want == null) "Route: Auto" else chosen(p, want)))
    }

    fun setManual(p: Peer, route: String) {
        if (p.plat == "windows" && !Turn.knows(p) && testBusy(p)) return
        val no = pickNo.incrementAndGet()
        Dbg.with(p); p.pickMine = true
        if (route != "auto" && p.control == null && p.online) { p.switching = "Connecting…"; Core.publish(); Core.awaitControl(p, 5_000); p.switching = ""; Core.publish() }
        if (route != "auto" && !Trust.isOpen(p)) {
            p.switching = if (p.control?.gate == "open") "Connecting…" else "Waiting for ${p.name} to accept…"; Core.publish()
            val ok = Trust.awaitOpen(p, "a route change", { pickNo.get() == no }, 120_000) { p.switching = it; Core.publish() }
            p.switching = ""; Core.publish()
            if (!ok) { p.add(InfoEvent("${p.name} hasn't accepted this phone yet")); return }
        }
        // One thing at a time (v0.2.5.4): a file or a test that isn't this pair's file runs to its end first. The pick is kept.
        var turn = ""; val own = Turn.live()?.let { it.peer == p.id && it.kind == "file" } == true
        if (p.plat != "windows" && !own && route != "auto" && (route == "direct" || route == "hotspot" || Turn.live() != null)) {
            turn = java.util.UUID.randomUUID().toString()
            if (route != "auto" && route != "router") p.manualRoute = route
            Core.publish()
            val got = Turn.take(p, "pick", turn, now(), "${p.nameOf(route)} with ${p.name}", { pickNo.get() == no }) { p.switching = it; Core.publish() }
            p.switching = ""; Core.publish()
            if (got == "no") return
        }
        try { pickNow(p, route, no) } finally { if (turn.isNotEmpty()) Turn.done(p, turn) }
    }

    private fun pickNow(p: Peer, route: String, no: Int) {
        if (p.plat != "windows") stopSetup("you picked $route for ${p.name}")
        if (route != "router" && route != "auto") Visit.only(p)
        if (route == "router" && (p.activeRoute != null || p.route != "router")) {
            p.switching = "Moving to the router…"; Core.publish()
            kotlin.concurrent.thread(isDaemon = true) {
                val t0 = now(); Thread.sleep(800)
                while (now() - t0 < 20_000 && !(p.control != null && p.route == "router")) Thread.sleep(300)
                val back = p.control != null && p.route == "router"
                Dbg.log("route", if (back) "back on the router with ${p.name} after ${(now() - t0) / 1000} s" else "not on the router with ${p.name} 20 s after the pick")
                p.switching = ""; Core.publish()
            }
        }
        if (p.plat == "windows") {
            // The PC decides and sets it up; we only ask (over the link, or Bluetooth when there is none).
            p.manualRoute = route.takeIf { it != "auto" }
            if (p.control != null) Core.send(p, Proto.obj("t" to "route_set", "route" to route))
            else if (p.btNearby) when (route) {
                "hotspot" -> Beacon.connectToPc(p, 1)
                "direct" -> Beacon.connectToPc(p, 2)
                else -> p.add(InfoEvent("${p.name} is only nearby over Bluetooth: pick Hotspot or Wi-Fi Direct to connect"))
            } else p.add(InfoEvent("${p.name} is not reachable right now"))
            Core.publish(); return
        }
        Dbg.log("route", "$route picked for ${p.name} · by you")
        when (route) {
            "auto" -> { p.manualRoute = null; p.add(InfoEvent("Route: Auto")) }
            "router" -> {
                // Never refused (v0.2.3): the pick is kept, whatever fast link there is closes, and both fall back on their own Wi-Fi.
                p.manualRoute = "router"; Core.publish()
                Routes.dropLinkless(p)
                if (p.activeRoute != null) Mover.around(p, "the router") { deactivate(p, say = false); Home.await(); Home.both(p, "Router picked") }
                p.add(InfoEvent(if (viaRouter(p) || Core.awaitControl(p, 5_000)) "Route: Router (chosen)" else "Route: Router (chosen). It's used as soon as both phones are on the same Wi-Fi"))
            }
            "direct", "hotspot" -> {
                if (route == "direct" && Build.VERSION.SDK_INT < 29) { p.add(InfoEvent("Wi-Fi Direct between phones needs Android 10 or newer")); return }
                p.manualRoute = route
                Core.publish()   // the other phone's menu shows the pick right away
                var ok = p.activeRoute == route && Core.reachable(p)
                if (!ok) {
                    // A file on its way goes on: over the router while the link is made next to it, or stopped for a moment.
                    // From one fast link to Wi-Fi Direct (v0.2.5.2): back onto the router first, so the file runs while the new one is made.
                    if (p.activeRoute != null && route == "direct" && Mover.liveWith(p).isNotEmpty() && !p.noRouter && Home.expected(p)) {
                        Mover.around(p, "the router") { deactivate(p, say = false); Home.await(); Home.both(p, "the router carries the file meanwhile") }
                        if (pickNo.get() != no) return
                    }
                    if (p.activeRoute != null) Mover.around(p, p.nameOf(route)) { ok = limited(if (route == "direct") 85_000 else 60_000) { if (route == "direct") activate(p) else activateHotspot(p) } }
                    else { ok = limited(if (route == "direct") 85_000 else 60_000) { if (route == "direct") activate(p) else activateHotspot(p) }; if (ok) Mover.follow(p) }
                }
                // Picked something else meanwhile, here or on the other phone: that one counts, and this link goes again.
                if (pickNo.get() != no || p.manualRoute != route) {
                    Dbg.log("route", "${p.nameOf(route)} came ${if (ok) "up" else "to nothing"}, but a newer pick counts (${p.manualRoute ?: "auto"})")
                    if (ok && pickNo.get() == no && p.manualRoute != null) Mover.around(p, "the router") { deactivate(p, say = false) }
                    return
                }
                if (ok) p.linkMine = true
                if (ok) p.add(InfoEvent(chosen(p, route)))
                else p.add(InfoEvent("Couldn't set up ${p.nameOf(route)} right now. It stays chosen: the next file tries it again and goes over the router if it can't."))
            }
            else -> p.add(InfoEvent("Unknown route $route"))
        }
        Core.publish()
    }

    // ---------------- the speed test between two phones ----------------
    private fun entry(route: String, ok: Boolean, up: Double = 0.0, down: Double = 0.0, rtt: Double = -1.0, note: String = "", streams: Int = 0, state: String = Outcome.of(ok, note)) =
        Proto.obj("route" to route, "ok" to ok, "up" to up, "down" to down, "rtt" to rtt, "note" to note, "streams" to streams, "state" to state)

    fun bandText(freq: Int): String = when {
        freq <= 0 -> ""
        freq >= 5925 -> "6 GHz, channel ${(freq - 5950) / 5}"
        freq >= 4900 -> "5 GHz, channel ${(freq - 5000) / 5}"
        else -> "2.4 GHz, channel ${if (freq == 2484) 14 else (freq - 2407) / 5}"
    }

    private fun linkText(o: JSONObject?): String {
        if (o == null || o.optInt("linkMbps") <= 0) return "not on Wi-Fi"
        return listOf(bandText(o.optInt("freq")).ifEmpty { o.optString("band") }, SpeedState.link(o.optInt("linkMbps")), o.optString("standard")).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** A link that came up a moment ago (Wi-Fi reconnecting) gives fake low numbers: wait for it to settle (~15 s). */
    private fun settle() {
        val since = now() - Platform.wifiUpAt
        if (Platform.wifiUpAt == 0L || since >= 15_000) return
        SpeedState.line("Wi-Fi just reconnected: waiting ${(15_000 - since + 999) / 1000} s for it to settle…")
        Budget.sleep(15_000 - since)
    }

    /** "A → B 85 MB/s · B → A 90 MB/s", with this phone's and the other's names (the same text on both phones). */
    private fun dirs(p: Peer, up: Double, down: Double) = "${Core.myName} → ${p.name} ${SpeedState.mb(up)} · ${p.name} → ${Core.myName} ${SpeedState.mb(down)}"

    /**
     * Sets one fast route up and measures it, with each host in turn (a deep test tries every host); the best host
     * is the result, named ("Wi-Fi Direct · S9 hosts"), the other stays in the log. Closed after unless picked by hand.
     */
    private fun testFast(p: Peer, route: String, noRouter: Boolean, routes: JSONArray, next: String) {
        val label = Proto.routeLabel(route)
        val was = p.activeRoute == route
        val hosts = when {
            was -> listOf(if (p.linkHow.startsWith("us")) "us" else "them")
            // Without a router the two only find each other again over Bluetooth, and there the other phone always hosts (v0.2.5.5): this
            // one hosts first, while they're still connected, then the other one. Where that can't be done, it's said.
            noRouter && route == "direct" && p.btHeard && p.control != null -> listOf("us", "them")
            noRouter -> Hosts.order(p, route).take(1)
            else -> Hosts.order(p, route)
        }
        var lastWhy = ""; var state = "not_set_up"; var next2: (() -> Boolean)? = null
        val ways = JSONArray()
        val tapped = HashSet<String>(); val got = LinkedHashMap<String, JSONObject>()
        fun way(h: String, ok: Boolean, u: Double, d: Double, why: String, st: String) { ways.put(JSONObject().put("tap", h in tapped).put("host", Hosts.name(p, h)).put("ok", ok).put("up", u).put("down", d).put("why", why).put("state", st).also { e -> if (ok) Speed.tag(e) }) }
        if (noRouter && !was && hosts.size == 1) { val h = Hosts.other(hosts[0]); val w = if (p.btHeard) "without a router the two can be brought together only once for it" else "without a router and without Bluetooth the two couldn't find each other again"
            way(h, false, 0.0, 0.0, "not measured: $w", "not_tried"); SpeedState.line("$label · ${Hosts.name(p, h)} hosts: not measured ($w)") }
        for ((i, h) in hosts.withIndex()) {
            if (Budget.stopped) break
            val hn = Hosts.name(p, h)
            // Wi-Fi Direct couldn't get into this phone's group a moment ago, ordinary Wi-Fi did, and it was measured there: that is
            // this hotspot (v0.2.5.5). Measured once, in this test, and it stands here and nowhere else.
            val had = asWifi[h]?.takeIf { route == "hotspot" }
            if (had != null) {
                SpeedState.line("$label · $hn hosts: measured a moment ago, when ${if (h == "us") p.name else Core.myName} joined it as ordinary Wi-Fi")
                SpeedState.line("$label · $hn hosts: ${dirs(p, had.optDouble("up"), had.optDouble("down"))} · ${had.optString("note")}")
                ways.put(JSONObject().put("tap", true).put("host", hn).put("ok", true).put("up", had.optDouble("up")).put("down", had.optDouble("down")).put("why", had.optString("note")).put("state", "ok")
                    .also { e -> for (k in listOf("odd_up", "odd_down")) if (had.has(k)) e.put(k, had.optString(k)) })
                got[h] = had
                continue
            }
            // The second hotspot follows the first without anybody going home in between (v0.2.5.4).
            val relayed = next2; next2 = null
            if (i > 0 && relayed == null) { cleanBoth(p); settle() }
            SpeedState.eta((hosts.size - i) * WAY_S + restWays * WAY_S)
            SpeedState.line("$label · $hn hosts: setting up…")
            lastFail = ""; lastWhy = ""
            val setAt = now(); val tap0 = SpeedState.waitMs
            val up = was || relayed?.let { r -> try { Budget.step(75_000) { r() } } catch (e: Exception) { if (Budget.stopped) throw e; Dbg.log("test", "straight on to $hn's hotspot didn't work (${e.message}): once more from the router"); PhoneHotspot.end(p, tell = true); Home.release("going straight on didn't work"); cleanBoth(p); false } } == true || try {
                Budget.step(if (i == hosts.size - 1) Budget.left() else maxOf(Budget.left() / 2, 60_000)) {
                    if (route == "direct") activate(p, only = h) else activateHotspot(p, onlyHost = h)
                }
            } catch (e: OutOfTime) { if (Budget.stopped) throw e; lastWhy = if (e.message == "stalled") "nothing happened for 20 s" else "not in time"; false }
            // Every failure says what comes next (v0.2.2).
            val then = if (i < hosts.size - 1) " · now with ${Hosts.name(p, hosts[i + 1])} hosting" else ""
            if (!up) {
                if (lastWhy.isEmpty()) lastWhy = lastFail.ifEmpty { "couldn't set it up" }
                state = if (lastWhy.contains("weren't connected yet")) "not_tried" else Outcome.of(false, lastWhy)
                way(h, false, 0.0, 0.0, lastWhy, state)
                if (state == "not_tried") { SpeedState.line("$label · $hn hosts: not tried ($lastWhy)$then"); continue }
                if (state == "skipped") { SpeedState.line("$label · $hn hosts: skipped ($lastWhy)$then"); continue }
                SpeedState.line("$label · $hn hosts: didn't work ($lastWhy)$then")
                continue
            }
            Budget.progress()
            // How long the link took, without the time somebody needed for a tap (v0.2.5.4): that's what a file has to reckon with.
            if (!was && SpeedState.waitMs == tap0 && !Routes.waitingForUser()) Auto.noteStart(p, route, (now() - setAt) / 1000.0 + 1.0)
            val ip = p.ip ?: continue
            val f = p.factory()
            val rtt = Speed.tcpRttMs(ip, f)
            val (u, d, n) = try { Speed.measure(ip, if (route == "direct" && p.asWifi) "hotspot" else route, "$label · $hn hosts", f, p.id) }
                catch (e: OutOfTime) { if (Budget.stopped) throw e; Triple(0.0, 0.0, 8) }
            if (route == "hotspot") Dbg.log("test", "$label · $hn hosts: ${if (p.linkHow.endsWith("lohs")) "Android's own hotspot" else "made as a group"}")
            // Only ordinary Wi-Fi got in: that's no Wi-Fi Direct (v0.2.5.5, the owner's rule).
            val wifi = route == "direct" && p.asWifi
            val slow24 = if ((route == "hotspot" || wifi) && p.linkFreq in 1..4899) "2.4 GHz, slow" else ""
            val ch = listOf(slow24.ifEmpty { bandText(p.linkFreq) }, hopText(p)).filter { it.isNotEmpty() }.joinToString(" · ")
            val ok = u > 0 || d > 0
            if (wifi) {
                lastWhy = "couldn't join"; state = "not_set_up"
                way(h, false, 0.0, 0.0, lastWhy, state)
                SpeedState.line("$label · $hn hosts: didn't work (couldn't join)$then")
                if (ok) {
                    Hosts.measured(p, "hotspot", h, u, d, p.linkFreq, odd = Speed.odd)
                    asWifi[h] = entry("hotspot", true, u, d, rtt, ch, n).put("tap", true).put("host", hn).put("hostKey", h).put("freq", p.linkFreq).also { e -> Speed.tag(e) }
                    SpeedState.line("Ordinary Wi-Fi got into $hn's network: that counts as its hotspot, ${dirs(p, u, d)}")
                }
            } else if (ok) {
                Hosts.measured(p, route, h, u, d, p.linkFreq, odd = Speed.odd); if (!allRace && single == route) byTest(p, route); way(h, true, u, d, ch, "ok")
                SpeedState.line("$label · $hn hosts: ${dirs(p, u, d)}${if (ch.isNotEmpty()) " · $ch" else ""}")
                got[h] = entry(route, true, u, d, rtt, ch, n).put("tap", h in tapped).put("host", hn).put("hostKey", h).put("freq", p.linkFreq).also { e -> Speed.tag(e) }
            } else if (Speed.thrownOut.isNotEmpty()) { lastWhy = Speed.thrownOut; state = "impossible"; way(h, false, 0.0, 0.0, lastWhy, state) }
            else { lastWhy = "no data got through"; state = "no_data"; way(h, false, 0.0, 0.0, lastWhy, state); SpeedState.line("$label · $hn hosts: didn't work (no data got through)$then") }
            if (route == "hotspot" && !was && !noRouter && i == 0 && hosts.size > 1 && ok && p.manualRoute != route) next2 = relay(p, hosts[1])
            if (!was && p.manualRoute != route && next2 == null && (!noRouter || i < hosts.size - 1)) deactivate(p, say = false)
        }
        // The result is what a file gets (v0.2.5.2): with the host Auto takes, not with a faster one that needs somebody's tap.
        val b = if (got.size < 2) got.values.firstOrNull() else got[Hosts.auto(p, route)] ?: got.values.first()
        if (b != null && got.size > 1) got.values.firstOrNull { it !== b && FastMetric.score(it.optDouble("up"), it.optDouble("down")) > FastMetric.score(b.optDouble("up"), b.optDouble("down")) }?.let {
            Dbg.log("test", "$label: ${it.optString("host")} hosting was faster, but Auto lets ${b.optString("host")} host${if (it.optBoolean("tap")) " (the other one needs a tap)" else ""}: that one is the result") }
        if (b != null) {
            // The one line the panel reads (best host only).
            SpeedState.line("$label (${b.optString("host")} hosts): up ${SpeedState.fmt(b.optDouble("up") / 8)} MB/s / down ${SpeedState.fmt(b.optDouble("down") / 8)} MB/s")
            routes.put(b.put("ways", ways))
            saveRoute(p, route, true, minOf(b.optDouble("up"), b.optDouble("down")))
        } else {
            val why = lastWhy.ifEmpty { "couldn't set it up" }
            SpeedState.line(when (state) {
                "skipped" -> "$label: skipped ($why)"
                "impossible" -> "$label: $why"
                "not_tried" -> "$label: skipped (not tried: $why)"
                else -> "$label: didn't work ($why)"
            } + next)
            routes.put(entry(route, false, note = why, state = state).put("ways", ways))
            // Auto learns only from a route that was really tried and really failed.
            if (Outcome.counts(state)) saveRoute(p, route, false, 0.0) else Dbg.log("route", "$label with ${p.name}: $state, so nothing is learned from it")
        }
    }

    /**
     * From one hotspot straight to the other one's (v0.2.5.4): name and password go over the link that's still up, so nobody needs
     * the router in between (on 27 Dec that cost the P30 Pro a tap every time). Gives what sets the next one up, or null.
     */
    private fun relay(p: Peer, next: String): (() -> Boolean)? {
        // An older Velox doesn't say when its hotspot is open: with that one the test goes by the router (v0.2.5.5).
        if (!Turn.knows5(p) || p.control == null || Hosts.locked(p, next)) return null
        val mine = if (next == "us") Routes.creds() else null
        val a = ask(p, "next:" + p.id, Proto.obj("t" to "lohs_next", "host" to (next == "them")).also { j -> mine?.let { j.put("ssid", it.first).put("pass", it.second) } }, 6_000) ?: return null
        if (!a.optBoolean("ok")) return null
        Dbg.log("test", "straight on to ${Hosts.name(p, next)}'s hotspot")
        Home.hold(); val near = p.linkFreq
        if (next == "them") Routes.forgetTold(a.getString("ssid"))
        return {
            PhoneHotspot.end(p, tell = true)
            if (next == "them") {
                // It opens its hotspot as soon as it's out of this one, and says so. Nobody looks or asks before that.
                Routes.later.set(true)
                try { PhoneHotspot.joinAndUse(p, Proto.obj("ssid" to a.getString("ssid"), "pass" to a.getString("pass"), "ip" to ""), allowManual = true) } catch (e: LockRefused) { Hosts.lockRefused(p, next); throw e } finally { Routes.later.set(false); Home.release("the join is over") }
                p.linkHow = "them_group"
            } else {
                Routes.nearFreq = near
                val wait = CompletableFuture<JSONObject>(); Core.pending["lohsjoin:" + p.id] = wait
                try {
                    val mf = CompletableFuture<JSONObject>()
                    Routes.brief.set(true)
                    try { PhoneHotspot.host("group") { mf.complete(it) } } finally { Routes.brief.set(false) }
                    val h = mf.getNow(null) ?: Budget.await(mf, 15_000)
                    val open = h?.optString("t") == "lohs_ready"
                    PhoneHotspot.announce(p, mine!!.first, open)
                    if (!open) throw IllegalStateException("this phone couldn't open its hotspot (${h?.optString("reason") ?: "no answer"})")
                    Budget.onStop { PhoneHotspot.end(p, tell = true) }
                    // Open for at least a minute, and as long as the other phone looks for it or its question is open there (v0.2.5.5;
                    // 29 Dec: closed after 20 s, while the user was in the Wi-Fi settings: a network that was only a name in a list).
                    val t0 = now(); var r: JSONObject? = null
                    while (r == null && !Budget.stopped && (now() - t0 < 60_000 || stillJoining(p))) { Budget.hold(); r = try { wait.get(500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) { null } }
                    val ip = r?.optString("ip") ?: ""
                    if (r?.optBoolean("lock") == true) { Hosts.lockRefused(p, next); throw LockRefused(r.optString("reason")) }
                    if (ip.isEmpty() || !useLink(p, ip, "hotspot", null)) throw IllegalStateException("${p.name} couldn't join this phone's hotspot (${r?.optString("reason")?.ifEmpty { null } ?: "no answer"})")
                    p.linkHow = "us_group"; p.linkFreq = r?.optInt("freq") ?: 0
                Home.hold()
                } finally { Core.pending.remove("lohsjoin:" + p.id, wait); Routes.nearFreq = 0 }
            }
            Hosts.up(p, "hotspot", next, p.linkFreq); Core.publish(); watch(p)
            p.add(InfoEvent("Now on ${if (next == "us") "this phone's hotspot (${p.name} joined)" else "${p.name}'s hotspot"}${chanNote(p.linkFreq)}"))
            true
        }
    }
    /** The other phone leads the test and goes straight on: this one hosts next, or joins next. */
    fun onNext(p: Peer, j: JSONObject) {
        val host = j.optBoolean("host"); val c = if (host) Routes.creds() else null
        Home.hold(); val near = p.linkFreq
        if (!host) Routes.forgetTold(j.optString("ssid"))
        Core.send(p, Proto.obj("t" to "lohs_next_a", "ok" to true).also { a -> c?.let { a.put("ssid", it.first).put("pass", it.second) } })
        thread(isDaemon = true, name = "velox-next-leg") {
            Dbg.with(p)
            // The link that's still up closes first ("lohs_end" from the other phone).
            val until = now() + 12_000
            while (p.activeRoute == "hotspot" && now() < until) Thread.sleep(150)
            Thread.sleep(400)
            Budget.start(80_000)
            try {
                if (host) {
                    Routes.nearFreq = near; Routes.brief.set(true)
                    try { PhoneHotspot.host("group") { a ->
                        val open = a.optString("t") == "lohs_ready"
                        if (!open) Home.release("its hotspot didn't open") else Home.hold()
                        if (!open) Dbg.log("hotspot", "couldn't open the next one: ${a.optString("reason")}")
                        PhoneHotspot.announce(p, c!!.first, open)
                    } } finally { Routes.brief.set(false) }
                    Routes.nearFreq = 0
                } else try { PhoneHotspot.onJoinRequest(p, Proto.obj("ssid" to j.optString("ssid"), "pass" to j.optString("pass"), "ip" to "", "manual" to true, "later" to true, "ms" to 75_000L)) } finally { Home.release("the join is over") }
            } finally { Budget.finish() }
        }
    }

    /**
     * Is a router result really going through the router? Through it every byte is on the air twice, so about a third of
     * the link's rate is all it can reach; well above that, the two phones are talking to each other directly (TDLS).
     */
    private fun viaText(p: Peer, mbps: Double, mine: JSONObject, theirs: JSONObject?): String {
        // [mbps] is the faster direction (v0.2.5.4): one slow way back says nothing about the way it went.
        // "Direct" only when both can do it (v0.2.4: the P30 Pro can't, and 10 MB/s didn't look like it either).
        if (!Tdls.supported() || p.card?.optInt("tdls", -1) == 0) return "through the router"
        val l = listOf(mine.optInt("linkMbps"), theirs?.optInt("linkMbps") ?: 0).filter { it > 0 }.minOrNull() ?: return ""
        return if (mbps > l * 0.45) "direct" else "through the router"
    }

    /** This test's Wi-Fi Direct parts where only ordinary Wi-Fi got in: host → its hotspot's result. */
    private val asWifi = HashMap<String, JSONObject>()
    @Volatile private var theirRf = 0

    /** Who has to jump between two channels while this link is open, in words ("" when nobody). */
    private fun hopText(p: Peer): String {
        val l = p.linkFreq; if (l <= 0) return ""
        val mine = Routes.routerFreq()
        val who = listOf(Core.myName to mine, p.name to theirRf).filter { it.second > 0 && chan(it.second) != chan(l) }
        if (who.isEmpty()) return if (mine > 0 || theirRf > 0) "same channel as the router (${chan(l)}): no hopping" else ""
        return who.joinToString(" and ") { it.first } + " hop${if (who.size == 1) "s" else ""} between the router (channel ${chan(who[0].second)}) and this link (${chan(l)})"
    }

    /**
     * Runs the test on this phone (v0.2.0: every test the user starts is a deep test: it aims to finish, waits while
     * progress shows, gives up only after ~20 s with nothing happening). [route]: "all", "router", "direct", "hotspot".
     * Every route is tested fresh: nothing is skipped because it failed before (a test is a manual override).
     */
    fun runTest(p: Peer, route: String) {
        if (route == "current") { runCurrent(p); return }
        // The self-check makes groups of its own: it ends first (v0.2.3).
        if (Prep.running.value) {
            SpeedState.line("Waiting for this phone's self-check to finish…")
            while (Prep.running.value && !Budget.stopped) { Budget.hold(); Thread.sleep(500) }
        }
        asWifi.clear(); theirRf = 0; Speed.newTest(); Routes.remoteDone(p, "a new test starts"); SpeedState.waitMs = 0
        // What's known now, in case this test turns out to be worth nothing (stopped, or something else ran meanwhile).
        val before = Unclean.keep(p); val clean = Unclean.watch(p); Clean.fresh()
        // Every test starts from zero on both phones, with the connection back on the router.
        val left0 = cleanBoth(p)
        if (left0.isNotEmpty()) SpeedState.line("Still open: $left0. What it blocks isn't measured")
        allRace = false; single = route
        val started = now()
        val routes = JSONArray()
        val noRouter = !sameRouter(p)
        val list = listOf("router", "direct", "hotspot").filter { route == "all" || route == it }
        fun ways(l: List<String>) = l.sumOf { if (it == "router") 0 else if (noRouter) 1 else 2 as Int }
        SpeedState.eta((if ("router" in list) ROUTER_S else 0) + ways(list) * WAY_S)
        try {
            SpeedState.line("This can take a few minutes")
            // Both phones' Wi-Fi links: the usual reason the router route is slow.
            val mine = Platform.linkInfo()
            val theirs = if (p.control != null) Speed.peerLink(p) else null
            Speed.peerStrong = Speed.strongLink(theirs); theirRf = theirs?.optInt("freq") ?: 0
            SpeedState.line("This phone: ${linkText(mine)}")
            SpeedState.line("${p.name}: ${linkText(theirs)}")
            // Which router, and how the two phones are off (v0.2.5.4): results from two places can't be compared.
            Dbg.log("test", "router: ${Beacon.wifiSsid().ifEmpty { "name hidden by Android" }} · ${Core.myName}: ${Platform.shape(Platform.full())} · ${p.name}: ${Platform.shape(theirs)}")
            p.card?.let { SpeedState.line("${p.name}: " + Prep.describe(p.name, it)) }
            SpeedState.line("This phone: " + Prep.describe(Core.myName, Prep.card()))
            val rf = mine.optInt("freq")
            if (isDfs(rf)) SpeedState.line("Router is on channel ${chan(rf)} (radar): groups and hotspots can't use it, so fast routes will hop. Channel 36 is best.")
            for ((i, r) in list.withIndex()) {
                if (Budget.stopped) break
                // The time limit never cuts a route out silently (v0.2.5.5).
                if (Budget.over()) { SpeedState.line("${Proto.routeLabel(r)}: skipped (not measured: the test ran out of time)"); routes.put(entry(r, false, note = "not measured: the test ran out of time", state = "not_tried")); continue }
                val name = Proto.routeLabel(r)
                val next = if (i < list.size - 1) " · going on to ${label(list[i + 1])}" else ""
                SpeedState.line("Route ${i + 1}/${list.size}: $name")
                restWays = ways(list.drop(i + 1))
                if (r == "router") {
                    try {
                        Budget.step(90_000) {
                            settle()
                            // Measured on the router address itself, never over another link.
                            val ip = routerIpOf(p)
                            if (!noRouter && ip != null) {
                                // What transfers use (v0.2.3): with the direct link (TDLS) asked for, measured once.
                                if (p.plat == "android") Tdls.before(p)
                                val rtt = Speed.tcpRttMs(ip)
                                val (u, d, n) = Speed.measure(ip, "router", "Router", peerId = p.id)
                                var note = Beacon.wifiSsid()
                                val via = if (p.plat == "android") viaText(p, maxOf(u, d), mine, theirs) else ""
                                if (via.isNotEmpty()) note = listOf(note, if (via == "direct") "straight between the two" else via).filter { it.isNotEmpty() }.joinToString(" · ")
                                if (u > 0 || d > 0) {
                                    SpeedState.line("Router: ${dirs(p, u, d)}${if (via.isNotEmpty()) " · $via" else ""}")
                                    SpeedState.line("Router: up ${SpeedState.fmt(u / 8)} MB/s / down ${SpeedState.fmt(d / 8)} MB/s")
                                    saveRouter(p, minOf(u, d), u, d); if (route == "router") byTest(p, "router")
                                    RouterLimit.note(p, FastMetric.score(u, d), minOf(mine.optInt("linkMbps"), theirs?.optInt("linkMbps") ?: 0).takeIf { it > 0 } ?: 0)
                                    routes.put(entry("router", true, u, d, rtt, note, n).also { e -> Speed.tag(e) })
                                } else if (Speed.thrownOut.isNotEmpty()) { SpeedState.line("Router: ${Speed.thrownOut}$next"); routes.put(entry("router", false, note = Speed.thrownOut, state = "impossible")) }
                                else { SpeedState.line("Router: didn't work (no data got through)$next"); routes.put(entry("router", false, note = "no data got through", state = "no_data")) }
                            } else {
                                val why = if (p.addrs["router"] == null) "${p.name} isn't seen on this Wi-Fi" else "${p.name} doesn't answer on this Wi-Fi"
                                SpeedState.line("Router: skipped ($why)$next")
                                routes.put(entry("router", false, note = why, state = "skipped"))
                            }
                        }
                    } catch (e: OutOfTime) {
                        if (Budget.stopped) throw e
                        SpeedState.line("Router: didn't work (${if (e.message == "stalled") "nothing happened for 20 s" else "not in time"})")
                        routes.put(entry("router", false, note = "not in time"))
                    }
                    continue
                }
                when {
                    r == "direct" && Build.VERSION.SDK_INT < 29 -> { SpeedState.line("$name: didn't work (needs Android 10 or newer on this phone)"); routes.put(entry(r, false, note = "needs Android 10 or newer on this phone")) }
                    else -> {
                        // Start from zero: nothing the previous route opened may change this one's channel.
                        if (i > 0) { cleanBoth(p); settle() }
                        try { testFast(p, r, noRouter, routes, next) }
                        catch (e: OutOfTime) {
                            if (Budget.stopped) throw e
                            SpeedState.line("$name: didn't work (${if (e.message == "stalled") "nothing happened for 20 s" else "not in time"})")
                            routes.put(entry(r, false, note = "not in time")); saveRoute(p, r, false, 0.0)
                            if (!noRouter && p.manualRoute != r) deactivate(p, say = false)
                        }
                    }
                }
            }
            // Only Wi-Fi Direct was asked for, and only ordinary Wi-Fi got in: what was measured isn't thrown away, it's the hotspot's.
            if ("hotspot" !in list) asWifi.values.firstOrNull()?.let { first ->
                routes.put(JSONObject(first.toString()).put("ways", JSONArray().also { a -> for (x in asWifi.values) a.put(JSONObject(x.toString()).put("why", x.optString("note")).put("state", "ok")) }))
            }
            // Stopped by hand: no result. Out of time (v0.2.5.3): what was measured is shown all the same.
            if (Budget.stopped) throw OutOfTime("stopped")
            // Something else ran meanwhile, here or there: shown, and never learned from (v0.2.5.4).
            val dirty = clean.end().ifEmpty { Clean.dirty.let { if (it.isEmpty()) "" else "$it didn't answer when both had to start clean" } }; if (dirty.isNotEmpty()) { Unclean.back(p, before); SpeedState.line("Not measured cleanly: $dirty. These numbers aren't kept") }
            if (Budget.over() && !Budget.stalled()) SpeedState.line("The test reached its 10-minute safety limit: here is what it measured")
            var best = 0.0
            val streams = JSONObject()
            for (i in 0 until routes.length()) {
                val o = routes.getJSONObject(i)
                if (!o.optBoolean("ok")) continue
                val sc = FastMetric.score(o.optDouble("up"), o.optDouble("down"))
                best = maxOf(best, sc)
                if (o.optInt("streams") > 0) { streams.put(o.optString("route"), o.optInt("streams")); prefs().edit().putInt("bs2_${p.id}_" + o.optString("route"), o.optInt("streams")).apply() }
            }
            // Each way by itself, and less than 15 % apart is the same (v0.2.4).
            val win = Auto.verdict(p, routes, "up", "down"); val winner = win.winner
            (0 until routes.length()).map { routes.getJSONObject(it) }.firstOrNull { it.optString("route") == winner }?.let { best = FastMetric.score(it.optDouble("up"), it.optDouble("down")) }
            val dfs = isDfs(mine.optInt("freq"))
            val limit = RouterLimit.line()
            val verdict = when {
                winner.isEmpty() -> ""
                dirty.isNotEmpty() -> "Auto keeps what it knew before"
                dfs && winner == "router" -> "Best: Router at ${SpeedState.short(best / 8)} MB/s. Your router's channel ${chan(mine.optInt("freq"))} (radar) slows the fast routes: set it to 36"
                win.line.isNotEmpty() -> win.line
                else -> "Best: ${Proto.routeLabel(winner)} at ${SpeedState.short(best / 8)} MB/s (${FastMetric.label(FastMetric.mode).lowercase()})" + if (limit.isNotEmpty() && winner != "router") " · $limit" else ""
            }
            val res = Proto.obj("t" to "race_result", "routes" to routes, "winner" to winner, "streams" to streams,
                "secs" to (now() - started) / 1000, "tap" to SpeedState.waitMs / 1000, "verdict" to verdict, "a" to Core.myName, "b" to p.name,
                "links" to JSONObject().put("mine", mine).put("theirs", theirs ?: JSONObject()))
            if (dirty.isNotEmpty()) res.put("unclean", dirty)
            val tapped = SpeedState.waitMs
            // Over means: both back where they were. The test doesn't wait for it, it says it (v0.2.5.6).
            SpeedState.line("Done in ${SpeedState.dur(now() - started)}" + (if (tapped >= 5_000) ", up to ${SpeedState.dur(tapped)} of it waiting for a tap" else ""))
            if (!noRouter) thread(isDaemon = true) {
                Dbg.with(p); val until = now() + 12_000
                while (now() < until && (p.control == null || !Home.isHome())) Thread.sleep(300)
                if (!Home.isHome()) p.add(InfoEvent("Done · ${Core.myName} isn't back on its Wi-Fi yet")) else if (p.control == null) p.add(InfoEvent("Done · ${p.name} isn't back on its Wi-Fi yet"))
            }
            // One shared result: this phone measured, built it once, and sends it; both phones show the same numbers.
            Core.mirrorMsg(p, Proto.obj("t" to "race_share", "routes" to routes, "streams" to streams, "hosts" to Hosts.all(p),
                "winner" to winner, "verdict" to verdict, "secs" to (now() - started) / 1000, "tap" to SpeedState.waitMs / 1000, "a" to Core.myName, "b" to p.name).also { if (dirty.isNotEmpty()) it.put("unclean", dirty) })
            SpeedState.onRaceResult(p, res)
        } catch (e: Throwable) { Unclean.back(p, before); throw e }
        finally { single = ""; allRace = false; clean.end(); Home.release("the test is over") }
    }

    @Volatile private var single = ""
    /** A test of one route counts as picked by hand (v0.2.5.8): the tab moves on both phones as soon as it works. */
    private fun byTest(p: Peer, route: String) {
        if (!Governor.on(p) || p.manualRoute == route) return
        pickNo.incrementAndGet(); p.manualRoute = route; p.pickMine = true; p.linkMine = true
        p.add(InfoEvent("Route: ${p.nameOf(route)} (tested alone, so it counts as your pick)")); Core.publish()
    }

    /** "Current link": measures whatever the two phones are connected by right now (~10 s), sets nothing up. */
    private fun runCurrent(p: Peer) {
        val started = now()
        val ip = p.ip ?: throw IllegalStateException("${p.name} isn't connected")
        val r = p.route
        SpeedState.line("Current link: ${if (p.asWifi) "Hotspot" else p.nameOf(r)} at $ip${chanNote(p.linkFreq)}")
        val mine = Platform.linkInfo()
        SpeedState.line("This phone: ${linkText(mine)}")
        val f = p.factory()
        val rtt = Speed.tcpRttMs(ip, f)
        val (u, d, n) = Speed.measure(ip, if (p.asWifi) "hotspot" else r, if (p.asWifi) "Hotspot" else p.nameOf(r), f, p.id)
        val v = if (r != "router") channelVerdict(mine.optInt("freq"), p.linkFreq) else ""
        if (v.isNotEmpty()) SpeedState.line(v)
        val routes = JSONArray().put(entry(r, u > 0 || d > 0, u, d, rtt, v, n))
        if (n > 0 && (u > 0 || d > 0)) prefs().edit().putInt("bs2_${p.id}_$r", n).apply()
        SpeedState.line("Done in ${(now() - started) / 1000} s")
        SpeedState.onRaceResult(p, Proto.obj("t" to "race_result", "routes" to routes, "winner" to if (u > 0 || d > 0) r else "",
            "streams" to JSONObject().put(r, n), "secs" to (now() - started) / 1000,
            "verdict" to if (u > 0 || d > 0) "Current link (${if (p.asWifi) "Hotspot" else p.nameOf(r)}): ${SpeedState.short(minOf(u, d) / 8)} MB/s" else ""))
    }

    /** The other phone ran a test with us: keep its results as ours (its "they host" is our "we host"). */
    fun onRaceShare(p: Peer, j: JSONObject) {
        SpeedState.remoteEnded(p)
        val routes = j.optJSONArray("routes") ?: return
        // Measured the old way, in bursts: not shown and not kept (v0.2.5.5).
        if (!Turn.knows5(p)) { p.add(InfoEvent("${p.name}'s speed test isn't shown: update Velox on ${p.name} first")); LiveTest.end(); Home.release("the test is over"); return }
        val card = ResultEvent.from(j, SpeedState.lines.value, p, there = true)
        p.add(card); LiveTest.end(); Home.release("the test is over")
        if (j.optString("unclean").isNotEmpty()) { Dbg.log("route", "${p.name}'s test wasn't measured cleanly (${j.optString("unclean")}): nothing of it is kept"); return }
        Auto.learn(p, card.data); Mover.forget(p)
        for (i in 0 until routes.length()) {
            val o = routes.getJSONObject(i)
            val r = o.optString("route"); val ok = o.optBoolean("ok"); val sc = minOf(o.optDouble("up"), o.optDouble("down"))
            val st = o.optString("state").ifEmpty { Outcome.of(ok, o.optString("note")) }
            if (r == "router") { if (ok) saveRouter(p, sc, o.optDouble("down"), o.optDouble("up")) } else if (ok || Outcome.counts(st)) saveRoute(p, r, ok, if (ok) sc else 0.0)
        }
        j.optJSONObject("streams")?.let { st -> val e = prefs().edit(); for (k in st.keys()) e.putInt("bs2_${p.id}_$k", st.optInt(k)); e.apply() }
        Hosts.adoptFrom(p, j.optJSONObject("hosts"))
        Dbg.log("route", "saved ${p.name}'s test results")
    }
}

/**
 * The hotspot link between two phones: a Wi-Fi Direct group used as a hotspot, or Android's local-only hotspot
 * (no internet shared, random name). The joining phone treats it as ordinary Wi-Fi.
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
object PhoneHotspot {
    @Volatile private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    /** Android's local-only hotspot is on. */
    @Volatile var hosting = false
    /** The name of the hotspot this phone has open for a link, and its number (a late "it's closed" about an older one doesn't count). */
    @Volatile private var openSsid = ""
    @Volatile private var openNo = 0L
    fun isOpen(ssid: String) = ssid.isNotEmpty() && ssid == openSsid && (if (hostingGroup) Routes.groupOpen(ssid) else reservation != null)
    /** Our Wi-Fi Direct group is serving as the hotspot. */
    @Volatile private var hostingGroup = false
    @Volatile private var joined: Routes.Joined? = null
    @Volatile private var joinedPeer: Peer? = null

    private fun v4s(): List<Pair<String, String>> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().mapNotNull { a -> a.hostAddress?.let { ni.name to it } } }
    } catch (_: Exception) { emptyList() }

    /** Addresses that belong to Android networks (Wi-Fi, mobile data, VPN): never the hotspot's own. */
    private fun networkIps(): Set<String> = try {
        val cm = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.allNetworks.flatMap { n -> cm.getLinkProperties(n)?.linkAddresses?.mapNotNull { it.address?.hostAddress } ?: emptyList() }.toSet()
    } catch (_: Exception) { emptySet() }

    /** Host side: opens [kind] ("group" or "lohs") and reports lohs_ready {ssid, pass, ip, kind} or lohs_failed. */
    fun host(kind: String, out: (JSONObject) -> Unit) {
        if (kind == "group") {
            if (hosting) stopLohs()
            Routes.hostP2p(wpa2 = true) { j ->      // always joined as ordinary Wi-Fi: plain WPA2 (v0.2.4)
                if (j.optString("t") == "p2p_ready") {
                    hostingGroup = true; openSsid = j.optString("ssid"); openNo = j.optLong("no")
                    out(Proto.obj("t" to "lohs_ready", "ssid" to j.optString("ssid"), "pass" to j.optString("pass"), "ip" to j.optString("ip"), "kind" to "group", "no" to openNo, "freq" to j.optInt("freq")))
                } else out(Proto.obj("t" to "lohs_failed", "reason" to j.optString("reason", "no group")))
            }
            return
        }
        hostLohs(out)
    }

    /**
     * The answer to "open your hotspot" (v0.2.5.4): a phone that loses its Wi-Fi with it can't say so over that Wi-Fi. Then it goes
     * over Bluetooth. Nobody can be told: the hotspot closes at once instead of standing there for a minute.
     */
    fun answer(p: Peer, a: JSONObject) {
        val ready = a.optString("t") == "lohs_ready"
        if (!ready || a.optString("kind") != "lohs" || Home.onRouter() && p.control != null) { if (Core.send(p, a) || !ready) return }
        Dbg.log("hotspot", "this phone lost its Wi-Fi with its hotspot on: telling ${p.name} over Bluetooth")
        if (Beacon.tell(p, a)) return
        if (Core.send(p, a) && Home.onRouter()) return
        Dbg.log("hotspot", "${p.name} can't be told: closing the hotspot again"); stopHosting()
    }

    /** 5 GHz was refused a moment ago: for ten minutes Android chooses (v0.2.5.8; it was until Velox started anew, and a OnePlus stayed on 2.4). */
    @Volatile private var lohsNo5 = 0L
    private val lohs24 get() = lohsNo5 > 0 && now() - lohsNo5 < 600_000L
    private fun hostLohs(out: (JSONObject) -> Unit) {
        fun failed(why: String) { Dbg.log("lohs", "failed: $why"); if (reservation == null) Opened.gone("lohs"); out(Proto.obj("t" to "lohs_failed", "reason" to why)) }
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        stopLohs()
        // A phone can't host a Wi-Fi Direct group and a hotspot well at once.
        if (Routes.hosting) { Routes.removeP2p(); hostingGroup = false }
        val before = v4s().map { it.second }.toSet()
        val f = CompletableFuture<WifiManager.LocalOnlyHotspotReservation>()
        val h = Handler(Looper.getMainLooper())
        Opened.add("lohs", "")
        h.post {
            try {
                val cb = object : WifiManager.LocalOnlyHotspotCallback() {
                    // Giving up is final (v0.2.5.4; 27 Dec: a hotspot that came 2.5 min late stayed on until Eyad switched it off).
                    override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) { if (f.complete(r)) reservation = r else { Dbg.log("lohs", "Android opened the hotspot after Velox had given up on it: closed at once · by Velox"); try { r.close() } catch (_: Exception) {}; if (reservation == null) Opened.gone("lohs") } }
                    override fun onStopped() { Dbg.log("lohs", "the hotspot stopped · by Android"); onLohsStopped() }
                    override fun onFailed(reason: Int) {
                        f.completeExceptionally(IllegalStateException(when (reason) {
                            1 -> "no free channel"; 3 -> "the phone's own hotspot or tethering is on"; 4 -> "hotspots are not allowed on this phone"
                            else -> "Android refused (code $reason)"
                        }))
                    }
                }
                // Android 16 lets an app ask for 5 GHz here; before, Android chose (nearly always slow 2.4 GHz).
                var asked = false
                if (Build.VERSION.SDK_INT >= 36 && wm.is5GHzBandSupported && !lohs24) try {
                    val ch = android.util.SparseIntArray(); ch.put(android.net.wifi.SoftApConfiguration.BAND_5GHZ, 0)
                    wm.startLocalOnlyHotspotWithConfiguration(android.net.wifi.SoftApConfiguration.Builder().setChannels(ch).build(), { it.run() }, cb)
                    asked = true; Dbg.log("lohs", "asked for 5 GHz")
                } catch (e: Throwable) { Dbg.log("lohs", "5 GHz can't be asked here: ${e.message}") }
                if (!asked) wm.startLocalOnlyHotspot(cb, h)
            } catch (e: Exception) { f.completeExceptionally(e) }
        }
        val got: WifiManager.LocalOnlyHotspotReservation? = try { Budget.await(f, 12_000) ?: if (f.completeExceptionally(IllegalStateException("too late"))) null else f.get() } catch (e: Exception) {
            // The phone won't do 5 GHz: once more, its own way.
            if (Build.VERSION.SDK_INT >= 36 && !lohs24) { lohsNo5 = now(); Dbg.log("lohs", "not on 5 GHz (${e.message}): once more, Android's choice"); hostLohs(out); return }
            failed(e.message ?: "could not start"); return }
        val r = got ?: run { failed("Android didn't start it in time"); return }
        reservation = r; hosting = true; Dbg.log("lohs", "the hotspot is on · by Velox")
        var ssid = ""; var pass = ""
        if (Build.VERSION.SDK_INT >= 30) {
            val c = r.softApConfiguration
            ssid = (if (Build.VERSION.SDK_INT >= 33) c.wifiSsid?.toString()?.trim('"') else c.ssid) ?: ""
            pass = c.passphrase ?: ""
        } else {
            val c = r.wifiConfiguration
            ssid = c?.SSID?.trim('"') ?: ""; pass = c?.preSharedKey?.trim('"') ?: ""
        }
        // For the log only (the joining phone finds us by its gateway): a new address that isn't Wi-Fi Direct or
        // any Android network (that's how mobile data was mistaken for the hotspot before).
        var ip = ""
        val until = now() + 5000
        while (now() < until && ip.isEmpty()) {
            val nets = networkIps()
            ip = v4s().firstOrNull { it.second !in before && it.second !in nets && !it.first.startsWith("p2p") && !it.first.startsWith("rmnet") && !it.first.startsWith("ccmni") }?.second ?: ""
            if (ip.isEmpty()) Thread.sleep(250)
        }
        if (ssid.isEmpty()) { stopLohs(); failed("no hotspot name from Android"); return }
        if (ip.isNotEmpty()) Proto.learn(ip, "hotspot")
        SpeedState.line("Hotspot $ssid open${if (ip.isNotEmpty()) " at $ip" else ""}")
        Routes.nets[ssid] = pass
        openSsid = ssid; openNo = now()
        if (Build.VERSION.SDK_INT >= 30) Dbg.log("lohs", "$ssid: lock ${when (r.softApConfiguration.securityType) { 0 -> "none"; 1 -> "WPA2"; 2 -> "WPA2 and WPA3"; 3 -> "WPA3"; else -> "type ${r.softApConfiguration.securityType}" }}")
        out(Proto.obj("t" to "lohs_ready", "ssid" to ssid, "pass" to pass, "ip" to ip, "kind" to "lohs", "no" to openNo))
        // Safety: close it if nobody uses it.
        val res = r
        thread(isDaemon = true, name = "lohs-idle") {
            var idleSince = now()
            while (reservation === res) {
                Thread.sleep(5000)
                if (Core.peers.value.any { it.activeRoute == "hotspot" } || Core.activeBulk.get() > 0) idleSince = now()
                else if (now() - idleSince > 60_000) { stopLohs(); onLohsStopped(); break }
            }
        }
    }

    /** Is the password that was sent the one the hotspot really has? Yes or no, never the password (v0.2.5.8). */
    fun sayPass(sent: String, print: Boolean = false) {
        val real = if (hostingGroup) Routes.groupPass() else if (Build.VERSION.SDK_INT >= 30) reservation?.softApConfiguration?.passphrase else null
        Dbg.log("hotspot", "the other phone wasn't let in. Is the password it was sent the one this hotspot has? ${if (real == null) "Android doesn't say" else if ((if (print) Routes.print(real) else real) == sent) "yes" else "NO"}")
    }

    private fun stopLohs() {
        val r = reservation; reservation = null
        hosting = false
        if (r != null) { try { r.close() } catch (_: Exception) {}; Dbg.log("lohs", "the hotspot was closed · by Velox") }
        Opened.gone("lohs")
    }
    /** Android's hotspot is on because Velox asked for it. */
    fun open() = reservation != null
    /** A network joined for a hotspot route that nobody uses any more. */
    fun dropJoined() { val j = joined; joined = null; joinedPeer = null; j?.leave() }

    /** The band Android opened the local hotspot on ("5", "2.4", or "" when it doesn't say). */
    fun lohsBand(): String = try {
        if (Build.VERSION.SDK_INT < 30) "" else {
            // getBand() isn't public on every Android: read it if it's there.
            val c = reservation?.softApConfiguration
            val b = try { c?.javaClass?.getMethod("getBand")?.invoke(c) as? Int ?: 0 } catch (_: Throwable) { 0 }
            when { b == 0 -> ""; b and 2 != 0 && b and 1 == 0 -> "5"; b == 1 -> "2.4"; else -> "" }
        }
    } catch (_: Throwable) { "" }

    /** Stops whatever this phone hosts for the hotspot route. */
    fun stopHosting() {
        openSsid = ""
        stopLohs()
        if (hostingGroup) { hostingGroup = false; Routes.removeP2p() }
        Home.release("its hotspot is closed")
    }

    /** Stops the local-only hotspot (before hosting a Wi-Fi Direct group). */
    fun stopHost() = stopLohs()

    private fun onLohsStopped() {
        hosting = false; reservation = null
        for (p in Core.peers.value) if (p.activeRoute == "hotspot" && joined == null && !hostingGroup) {
            p.routeIp = null; p.activeRoute = null
            if (p.manualRoute == "hotspot") p.add(InfoEvent("This phone's hotspot was closed by Android"))
        }
        Core.publish()
    }

    /** A join of [p]'s hotspot: whose it is, its number, and how to ask whether it's still open. */
    private fun joinOf(p: Peer, ssid: String, no: Long, join: () -> Routes.Joined): Routes.Joined {
        Routes.joinPeer = p.id; Routes.hostNo.set(no)
        Routes.stillOpen.set { if (!Turn.knows5(p) || p.control == null) null else PhoneSwitch.askOpen(p, ssid) }
        try { return join() } finally { Routes.joinPeer = null; Routes.hostNo.set(0L); Routes.stillOpen.set(null) }
    }

    /** Joiner side: joins the hotspot as Wi-Fi, finds the host by the network's gateway, checks it answers. */
    fun joinAndUse(p: Peer, creds: JSONObject, allowManual: Boolean) {
        val ssid = creds.getString("ssid"); val pass = creds.getString("pass")
        joined?.leave(); joined = null; joinedNo = creds.optLong("no")
        val jn = joinOf(p, ssid, creds.optLong("no")) { Routes.joinWifi(ssid, pass, pc = false, allowManualAsked = allowManual) }
        Budget.onStop { jn.leave() }
        val host = jn.gateway ?: creds.optString("ip").ifEmpty { null }
            ?: run { jn.leave(); throw IllegalStateException("joined, but found no host address") }
        adopt(p, jn, host)
        if (!answers(p)) { leaveJoined(p); throw IllegalStateException("joined, but ${p.name} doesn't answer at $host") }
        // The router link may have dropped if this phone can't stay on two Wi-Fi networks: reconnect over the hotspot.
        if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8000) }
        Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to (jn.myIp ?: ""), "freq" to p.linkFreq))
    }

    /** Uses a network already joined as Wi-Fi (also from a QR code) as the hotspot route to [p]. */
    fun adopt(p: Peer, jn: Routes.Joined, host: String) {
        joined = jn; joinedPeer = p
        Proto.learn(host, "hotspot")
        p.routeFactory = jn.factory; p.routeIp = host; p.activeRoute = "hotspot"
        // The channel we joined it on (for the channel check).
        p.linkFreq = try {
            val cm = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            (if (Build.VERSION.SDK_INT >= 29) jn.network?.let { (cm.getNetworkCapabilities(it)?.transportInfo as? android.net.wifi.WifiInfo)?.frequency } else null)
                ?: Platform.linkInfo().optInt("freq")
        } catch (_: Exception) { 0 }
        Dbg.log("hotspot", "using ${p.name} at $host (us ${jn.myIp}, ${p.linkFreq} MHz)")
    }

    /** The other phone opened a hotspot and asks us to join it (we host nothing). */
    fun onJoinRequest(p: Peer, j: JSONObject) {
        if (PhoneSwitch.refuse(p)) { Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to "", "swap" to true, "reason" to "busy")); return }
        val own = !Budget.active
        if (own) Budget.start(j.optLong("ms", 25_000).coerceIn(5_000, 90_000))
        try {
            joined?.leave(); joined = null; joinedNo = j.optLong("no")
            Routes.quietJoin.set(j.optBoolean("quiet")); Routes.later.set(j.optBoolean("later"))
            val jn = try { joinOf(p, j.getString("ssid"), j.optLong("no")) { Routes.joinWifi(j.getString("ssid"), j.getString("pass"), pc = false, allowManualAsked = j.optBoolean("manual", true)) } } finally { Routes.quietJoin.set(false); Routes.later.set(false) }
            val host = jn.gateway ?: j.optString("ip").ifEmpty { null } ?: throw IllegalStateException("joined, but found no host address")
            adopt(p, jn, host)
            if (!answers(p)) { leaveJoined(p); throw IllegalStateException("joined, but ${p.name} doesn't answer at $host") }
            if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8000) }
            Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to (jn.myIp ?: ""), "swap" to true, "freq" to p.linkFreq))
        } catch (e: Exception) {
            Dbg.log("hotspot", "not on ${p.name}'s hotspot: ${e.message ?: e}")
            val a = Proto.obj("t" to "lohs_joined", "ip" to "", "swap" to true, "reason" to (e.message ?: "join failed"), "lock" to (e is LockRefused))
            if (!Core.send(p, a) && Turn.knows5(p)) Beacon.tell(p, a)
        } finally { if (own) Budget.finish() }
    }

    /** Host side: the other phone joined our hotspot; send to it that way too. */
    fun onJoined(p: Peer, j: JSONObject) {
        if (j.optBoolean("swap") && Core.pending["lohsjoin:" + p.id]?.complete(j) == true) return
        val ip = j.optString("ip")
        if (hosting) Prep.sawHotspot(j.optInt("freq"))
        if (j.optInt("freq") > 0) p.linkFreq = j.optInt("freq")
        if (ip.isNotEmpty()) { Proto.learn(ip, "hotspot"); p.routeIp = ip; p.routeFactory = null; p.activeRoute = "hotspot"; Core.publish() }
    }

    /** The host answers on the new link. A link that came up a moment ago gets a second look (v0.2.5.5). */
    private fun answers(p: Peer): Boolean {
        repeat(3) { if (Core.reachable(p)) return true; Budget.hold(); Thread.sleep(1_500) }
        Dbg.log("hotspot", "on ${p.name}'s hotspot, but ${p.name} doesn't answer there"); return false
    }
    private fun leaveJoined(p: Peer) {
        joined?.leave(); joined = null; joinedPeer = null
        p.routeFactory = null; p.routeIp = null; if (p.activeRoute == "hotspot") p.activeRoute = null
    }

    /** Closes the hotspot link with [p] (either role). */
    fun end(p: Peer, tell: Boolean = true) {
        val sent = tell && Core.sendAny(p, Proto.obj("t" to "lohs_end").also { if (hosting || hostingGroup) it.put("no", openNo) else if (joinedNo > 0) it.put("host", joinedNo) })
        if (joined != null) leaveJoined(p)
        // The other phone leaves first, then this one closes its hotspot (v0.2.4).
        if (hosting || hostingGroup) { if (sent || !tell) Thread.sleep(900); stopHosting() }
        if (p.activeRoute == "hotspot") { p.routeIp = null; p.routeFactory = null; p.activeRoute = null }
        p.control?.let { if (Proto.routeOf(it.remoteIp) == "hotspot") it.close() }
        Proto.forget("hotspot")
    }

    /**
     * "My hotspot is open" (or "it couldn't be opened") to the phone that waits for it (v0.2.5.5): over any link there is, else over
     * Bluetooth, and again until it's heard or the phone is on it.
     */
    fun announce(p: Peer, ssid: String, open: Boolean) = thread(isDaemon = true, name = "velox-its-up") {
        Dbg.with(p); val m = Proto.obj("t" to "lohs_up", "ssid" to ssid, "ok" to open); val t0 = now(); var said = 0
        while (said < 3 && now() - t0 < 40_000 && p.activeRoute != "hotspot" && (!open || isOpen(ssid))) {
            val way = if (p.control != null && Core.send(p, m)) "the link" else if (p.btHeard && Beacon.tell(p, m)) "Bluetooth" else ""
            if (way.isNotEmpty() && said++ == 0) Dbg.log("hotspot", "told ${p.name} over $way: $ssid is ${if (open) "open" else "not open"}")
            Thread.sleep(if (way.isEmpty()) 1_000 else 3_000)
        }
        if (said == 0 && p.activeRoute != "hotspot") Dbg.log("hotspot", "${p.name} couldn't be told that $ssid is open: it has to see it")
    }

    /** The other phone closed it. */
    fun onEnd(p: Peer, j: JSONObject) {
        // A late goodbye for an older hotspot never closes a newer one (v0.2.5.8; 1 January: open for 0.5 s, and then a tap was asked for it).
        val its = j.optLong("host")
        if ((hosting || hostingGroup) && p.activeRoute != "hotspot" && (if (its > 0) its != openNo else now() - openNo < 3_000)) { Dbg.log("hotspot", "${p.name}'s goodbye was for an older hotspot: this one stays open"); return }
        if (j.optBoolean("lock")) sayPass(j.optString("pass"), print = true)
        end(p, tell = false)
    }
    @Volatile private var joinedNo = 0L

    /** Android dropped the joined network. */
    fun lost() {
        val p = joinedPeer ?: return
        if (p.activeRoute == "hotspot") { p.routeIp = null; p.activeRoute = null; p.add(InfoEvent("The hotspot link ended")); Core.publish() }
        val jn = joined; joined = null; joinedPeer = null; p.routeFactory = null
        jn?.leave()     // v0.2.4: without this Android went on looking for the closed hotspot, and never went home
    }
}
