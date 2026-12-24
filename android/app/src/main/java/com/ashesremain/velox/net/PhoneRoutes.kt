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
    private const val SLOW = 160.0                 // Mbit/s = 20 MB/s
    private const val ROUTER_FRESH = 3_600_000L
    private const val FAST_FRESH = 7L * 86_400_000L
    private val COST = mapOf("direct" to 12.0, "hotspot" to 10.0)   // seconds to set each up
    @Volatile private var lastBusy = 0L
    @Volatile private var watching = false
    /** Set up with no shared router (Bluetooth or QR): nothing to go back to, so it's held 5 minutes when idle. */
    @Volatile private var noRouterHold = false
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

    fun saveRouter(p: Peer, mbps: Double) =
        prefs().edit().putString(routerKey(p), JSONObject().put("score", mbps).put("at", now())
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

    /**
     * A test is about to start: drop every leftover (a side connection to a PC hotspot, links with other devices,
     * a hotspot or group nobody uses), so the test measures the route alone. Returns what was closed.
     */
    fun cleanSlate(p: Peer): List<String> {
        val closed = mutableListOf<String>()
        try {
            if (RouteSwitch.hasLeftover()) { RouteSwitch.leaveLeftovers(); closed += "PC hotspot connection" }
            // A test starts from zero: picked routes are closed too (the pick stays; it's set up again when you send).
            // v0.1.23 kept a picked Wi-Fi Direct link open and every router test after it failed in 0 s.
            for (q in Core.peers.value) if (q.plat != "windows" && q.activeRoute != null) {
                closed += "${label(q.activeRoute!!)} link with ${q.name}"; deactivate(q, say = false)
            }
            if (PhoneHotspot.hosting) { PhoneHotspot.stopHosting(); closed += "phone hotspot" }
            val directInUse = Core.peers.value.any { it.activeRoute == "direct" && it.routeIp != null }
            if (Routes.hosting && !directInUse) { Routes.removeP2p(); closed += "Wi-Fi Direct group" }
            if (Routes.joinedP2p && !directInUse) { Routes.leaveP2p(); closed += "joined Wi-Fi Direct group" }
            if (groupWifi != null && !directInUse) { leaveGroupWifi(); closed += "joined group (as Wi-Fi)" }
        } catch (e: Exception) { Dbg.log("test", "clean: ${e.message}") }
        if (closed.isNotEmpty()) {
            SpeedState.line("Closed leftovers: ${closed.joinToString(", ")}")
            // Android needs a moment before the next group or join, or it lands on the wrong channel.
            Budget.sleep(1500)
        }
        return closed
    }

    /** Both phones clean up, and the background connection goes back to the router (when they share one). */
    private fun cleanBoth(p: Peer) {
        cleanSlate(p)
        val cf = java.util.concurrent.CompletableFuture<JSONObject>()
        Core.pending["clean:" + p.id] = cf
        if (Core.send(p, Proto.obj("t" to "clean_slate"))) try { cf.get(6, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {}
        Core.pending.remove("clean:" + p.id)
        rehome(p)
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

    private fun ownRouterIps(): List<String> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") && !it.name.startsWith("p2p") }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>()
            .mapNotNull { it.hostAddress }.filter { Proto.routeOf(it) == "router" }
    } catch (_: Exception) { emptyList() }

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
        if (r.has("score")) out.put(JSONObject().put("route", "router").put("mbps", r.optDouble("score")).put("ok", true).put("at", r.optLong("at")).put("hist", earlier(r)))
        val all = load("rs_${p.id}")
        for (k in listOf("direct", "hotspot")) all.optJSONObject(k)?.let {
            out.put(JSONObject().put("route", k).put("mbps", it.optDouble("score")).put("ok", it.optBoolean("ok")).put("at", it.optLong("at")).put("hist", earlier(it)))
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
    fun record(p: Peer, route: String, bytes: Long, ms: Long) {
        // Only big transfers count (short ones never reach full speed), averaged with what's saved.
        if (p.plat != "android" || bytes < (1L shl 30) || ms <= 0) return
        val mbps = bytes * 8.0 / ms / 1000.0
        if (route == "direct" || route == "hotspot") {
            // v0.2.0: the transfer refines the host's record too (this phone's direction only).
            val host = if (p.linkHow.startsWith("us")) "us" else if (p.linkHow.startsWith("them")) "them" else ""
            if (host.isNotEmpty()) { val mine = p.events.value.lastOrNull { it is TransferEvent && it.finished }?.let { (it as TransferEvent).mine } ?: true
                if (mine) Hosts.measured(p, route, host, mbps, 0.0, p.linkFreq) else Hosts.measured(p, route, host, 0.0, mbps, p.linkFreq) }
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
        val w = setupWith ?: return false
        return !(w == p.id && Core.myId > p.id)   // both started at once with each other: the higher id gives way
    }

    private inline fun <T> setup(p: Peer, block: () -> T): T {
        val prev = setupWith
        setupWith = p.id
        try { return block() } finally { setupWith = prev }
    }

    /** Runs [block] with its own time limit unless a test (or another caller) already set one. */
    private inline fun <T> limited(ms: Long, block: () -> T): T {
        if (Budget.active) return block()
        Budget.start(ms)
        try { return block() } finally { Budget.finish() }
    }

    /** Asks [p] something over the control link and waits for the reply (within the budget). */
    private fun ask(p: Peer, key: String, msg: JSONObject, ms: Long): JSONObject? {
        val f = CompletableFuture<JSONObject>()
        Core.pending[key] = f
        try {
            if (!Core.send(p, msg)) return null
            return try { Budget.await(f, ms) } catch (_: Exception) { null }
        } finally { Core.pending.remove(key) }
    }

    /** Points transfers to [p] at [ip] and checks it answers there (2 s). */
    private fun useLink(p: Peer, ip: String, route: String, factory: javax.net.SocketFactory?): Boolean {
        Proto.learn(ip, route)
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
    fun activate(p: Peer, only: String? = null): Boolean = setup(p) {
        busy()
        try {
            if (p.activeRoute == "direct" && only == null) { if (Core.reachable(p)) return true; p.routeIp = null; p.activeRoute = null }
            if (p.activeRoute != null) deactivate(p, say = false)
            if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("Wi-Fi Direct between phones needs Android 10 or newer")
            if (!Radios.wifiOn() && !Radios.needWifi(30_000, "the connection with ${p.name}")) throw IllegalStateException("${Core.myName}'s Wi-Fi is off (it wasn't turned on in 30 s)")
            // v0.2.0: any working connection can set it up (not only "both on the same Wi-Fi").
            val shared = sameRouter(p) || p.control != null
            noRouterHold = !sameRouter(p)
            if (!shared) return activateOverBt(p)
            val plans = if (only != null) listOf(only) else Hosts.order(p, "direct")
            var why = ""
            fun attempt(plan: String, share: Long): Boolean = try {
                Budget.step(share) { if (plan == "them") directThem(p) else directUs(p) }
            } catch (e: Exception) {
                why = e.message ?: e.toString(); Dbg.log("route", "direct, ${Hosts.name(p, plan)} hosting, failed: $why")
                // Skipped or stopped by you: not a failure of the route (v0.2.2).
                if (!Outcome.byUser(why) && !Budget.stopped) { if (why.contains("couldn't host")) justFailed["direct:$plan"] = now(); Hosts.failed(p, "direct", plan); noAddress(p, e) }
                false
            }
            for ((i, plan) in plans.withIndex()) {
                if (Budget.over()) { if (why.isEmpty()) why = "not in time"; break }
                // The joining phone always gets its full time (at least ~20 s for its address, v0.2.0), and the
                // other way round still has a fair share after it.
                val share = if (i == plans.size - 1) Budget.left() else minOf(34_000L, Budget.left() - 26_000L).coerceAtLeast(26_000L)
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
            lastFail = e.message ?: ""
            p.add(InfoEvent("Wi-Fi Direct failed: ${e.message ?: e}"))
            Routes.leaveP2p()
            p.routeIp = null; p.routeFactory = null; if (p.activeRoute == "direct") p.activeRoute = null
            return false
        }
    }

    private fun announce(p: Peer, plan: String) {
        p.add(InfoEvent(if (plan == "them") "Now on Wi-Fi Direct (${p.name} hosts)" else "Now on Wi-Fi Direct (this phone hosts)"))
        Core.publish(); watch(p)
    }

    /** The group we joined as ordinary Wi-Fi (the second way), while it carries a Wi-Fi Direct route. */
    @Volatile private var groupWifi: Pair<Peer, Routes.Joined>? = null
    private fun leaveGroupWifi() { val g = groupWifi; groupWifi = null; g?.second?.leave?.invoke() }

    /** Android dropped a network Velox joined. */
    fun groupLost(n: android.net.Network) {
        val (p, jn) = groupWifi ?: return
        if (jn.network != n) return
        groupWifi = null
        if (p.activeRoute == "direct") { p.routeIp = null; p.routeFactory = null; p.activeRoute = null; p.linkHow = ""; p.lostAt = 0; p.add(InfoEvent("The Wi-Fi Direct link ended")); Core.publish() }
    }

    /**
     * v0.2.3, into [p]'s group: Android's Wi-Fi Direct connect first; if this phone never gets in (the Red Magic with
     * the S9's group, every time), the same group as ordinary Wi-Fi, which worked in under a second. A phone whose
     * connect failed twice starts with Wi-Fi, except in a test started by hand (that tries everything).
     */
    private fun enterGroup(p: Peer, ssid: String, pass: String, freq: Int): Triple<String, String?, Routes.Joined?> {
        fun asWifi(jn: Routes.Joined): Triple<String, String?, Routes.Joined?> {
            val host = jn.gateway ?: run { jn.leave(); throw IllegalStateException("joined, but found no host address") }
            groupWifi = p to jn
            return Triple(host, jn.myIp, jn)
        }
        Routes.onGroupAsWifi(ssid)?.let { Dbg.log("p2p", "already on $ssid as ordinary Wi-Fi: using that link (no second join)"); return asWifi(it) }
        if (Build.VERSION.SDK_INT >= 29 && (!Routes.connectBroken() || handTest())) try {
            val gip = Routes.joinP2p(ssid, pass, freq)
            return Triple(gip, Routes.ipNear(gip), null)
        } catch (e: Exception) {
            if (Budget.stopped || Outcome.byUser(e.message ?: "")) throw e
            if (SpeedState.running.value) SpeedState.line("Wi-Fi Direct connect didn't work (${e.message}): joining the group as Wi-Fi…")
            else p.add(InfoEvent("Wi-Fi Direct connect didn't work (${e.message}); joining the group as Wi-Fi…"))
        } else Dbg.log("p2p", "this phone's Wi-Fi Direct connect fails: joining $ssid as Wi-Fi right away")
        Budget.atLeast(20_000)
        Routes.joinPeer = p.id
        return asWifi(try { Routes.joinWifi(ssid, pass, pc = false) } finally { Routes.joinPeer = null })
    }

    /** They host, we join with Wi-Fi Direct connect (or as Wi-Fi). */
    private fun directThem(p: Peer): Boolean {
        p.add(InfoEvent("Asking ${p.name} to host Wi-Fi Direct…"))
        val creds = ask(p, "p2p:" + p.id, Proto.obj("t" to "p2p_create"), 15_000)
        if (creds?.optString("t") != "p2p_ready") throw IllegalStateException("${p.name} couldn't host (${creds?.optString("reason") ?: "no answer"})")
        p.add(InfoEvent("Joining ${creds.optString("ssid")} (both phones keep their Wi-Fi)…"))
        val (gip, my, jn) = try { enterGroup(p, creds.getString("ssid"), creds.getString("pass"), creds.optInt("freq")) }
        catch (e: Exception) { Core.sendAny(p, Proto.obj("t" to "p2p_end")); throw e }
        if (!useLink(p, gip, "direct", jn?.factory)) {
            leaveGroupWifi(); Routes.leaveP2p(); Core.sendAny(p, Proto.obj("t" to "p2p_end"))
            throw IllegalStateException("joined, but ${p.name} doesn't answer on it")
        }
        // Joining as Wi-Fi may have cost this phone its router: the control link comes back over the group.
        if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8_000) }
        // Tell the host our address in its group, so it sends to us that way too.
        (my ?: Routes.ipNear(gip))?.let { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to it)) }
        p.linkHow = if (jn != null) "them_group" else "them"; p.linkFreq = creds.optInt("freq")
        val band = bandText(creds.optInt("freq"))
        if (band.isNotEmpty()) p.add(InfoEvent("Wi-Fi Direct group on $band"))
        return true
    }

    /** We host, they join with Wi-Fi Direct connect. */
    private fun directUs(p: Peer): Boolean {
        p.add(InfoEvent("Trying Wi-Fi Direct the other way round (this phone hosts)…"))
        Routes.leaveP2p()
        val f = CompletableFuture<JSONObject>()
        Routes.hostP2p { f.complete(it) }
        val mine = f.getNow(null) ?: Budget.await(f, 12_000)
        if (mine?.optString("t") != "p2p_ready") throw IllegalStateException("this phone couldn't host (${mine?.optString("reason") ?: "no group"})")
        Budget.onStop { Routes.removeP2p() }
        // The other phone gets our remaining time minus a margin, so it always answers (joined or not) before we
        // give up; we keep the group open until it does.
        // v0.2.1: the joiner waits up to ~34 s (connect + at least 20 s for an address): the group stays open longer.
        // v0.2.3: 14 s to see that Wi-Fi Direct doesn't get in, then the same group as Wi-Fi.
        Budget.atLeast(62_000)
        val ans = ask(p, "p2pjoin:" + p.id, Proto.obj("t" to "p2p_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass"), "freq" to mine.optInt("freq"), "ms" to (Budget.left() - 2_500).coerceAtLeast(50_000)), 60_000)
        val ip = ans?.optString("ip") ?: ""
        if (ip.isEmpty() || !useLink(p, ip, "direct", null)) {
            Routes.removeP2p()
            throw IllegalStateException("${p.name} couldn't join this phone's group (${ans?.optString("reason")?.ifEmpty { null } ?: if (ip.isEmpty()) "no answer" else "no reply on it"})")
        }
        noRouterHold = false
        p.linkHow = if (ans?.optBoolean("wifi") == true) "us_group" else "us"; p.linkFreq = mine.optInt("freq")
        return true
    }

    /** No shared router: ask over Bluetooth for a group and join it (Wi-Fi Direct connect, else as Wi-Fi). */
    private fun activateOverBt(p: Peer): Boolean {
        if (!p.btNearby) throw IllegalStateException("not reachable (no shared Wi-Fi, not seen over Bluetooth)")
        p.add(InfoEvent("Asking ${p.name} over Bluetooth to create a Wi-Fi Direct group…"))
        val creds = Beacon.askPhoneGroup(p)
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
        p.add(InfoEvent("Now on Wi-Fi Direct"))
        Core.publish(); watch(real)
        return true
    }

    /** The other phone asks us to join its group with Wi-Fi Direct connect. Replies with our address in it. */
    fun onJoinRequest(p: Peer, j: JSONObject) {
        if (refuse(p)) { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to "", "swap" to true, "reason" to "busy")); return }
        limited(j.optLong("ms", 25_000).coerceIn(5_000, 90_000)) {
            try {
                val (gip, my, jn) = enterGroup(p, j.getString("ssid"), j.getString("pass"), j.optInt("freq"))
                Proto.learn(gip, "direct")
                p.routeIp = gip; p.routeFactory = jn?.factory; p.activeRoute = "direct"
                p.linkHow = if (jn != null) "them_group" else "them"
                if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8_000) }
                Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to (my ?: Routes.ipNear(gip) ?: ""), "swap" to true, "wifi" to (jn != null)))
            } catch (e: Exception) { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to "", "swap" to true, "reason" to (e.message ?: "join failed"))) }
        }
    }

    /** The other phone closed its group (or left ours): out of it on this side too, however we were in it. */
    fun onGroupEnd(p: Peer) {
        if (Routes.joinedP2p || groupWifi?.first === p) deactivateQuietly(p) else Routes.removeP2p()
        if (Proto.routeOf(p.routeIp) == "direct") { p.routeIp = null; p.routeFactory = null }
        if (p.activeRoute == "direct") p.activeRoute = null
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
        noRouterHold = !viaRouter(p)
        Proto.learn(gip, "direct")
        p.routeIp = gip; p.routeFactory = null; p.activeRoute = "direct"; busy(); watch(p)
    }

    // ---------------- hotspot ----------------
    /**
     * Sets up a hotspot link with [p]: host first by [Hosts.order] (a 5 GHz hotspot first), each host with a group as a
     * hotspot, then Android's local hotspot. [onlyHost] forces one host (a deep test measures each). A method that just
     * failed (a group that failed for Wi-Fi Direct) isn't repeated.
     */
    fun activateHotspot(p: Peer, onlyHost: String? = null): Boolean = setup(p) {
        busy()
        try {
            if (p.activeRoute == "hotspot" && onlyHost == null) { if (Core.reachable(p)) return true; PhoneHotspot.end(p) }
            if (p.activeRoute != null) deactivate(p, say = false)
            if (!Radios.wifiOn() && !Radios.needWifi(30_000, "the connection with ${p.name}")) throw IllegalStateException("${Core.myName}'s Wi-Fi is off (it wasn't turned on in 30 s)")
            // Any working connection can set it up (v0.2.0); the router is only needed when there's no other.
            // After a leg that changed networks the phones need a while to find each other again: 20 s (v0.2.3; was 6).
            if (p.control == null) Core.awaitControl(p, 20_000)
            if (p.control == null) throw IllegalStateException(if (handTest()) "the devices weren't connected yet" else "no connection to ${p.name} to set the hotspot up (use Scan ▸ QR)")
            noRouterHold = !sameRouter(p)
            val hosts = if (onlyHost != null) listOf(onlyHost) else Hosts.order(p, "hotspot")
            val plans = hosts.flatMap { h -> listOf("${h}_group", "${h}_lohs") }.filter { pl ->
                // Only when that phone couldn't make its group: a join that failed says nothing about the group (v0.2.3).
                val skip = !handTest() && pl.endsWith("_group") && failedNow("direct:" + pl.substringBefore('_'))
                if (skip) Dbg.log("route", "hotspot: not trying ${Hosts.name(p, pl.substringBefore('_'))}'s group as a hotspot (it couldn't make one a moment ago)")
                !skip
            }
            if (plans.isEmpty()) throw IllegalStateException("every way was just tried")
            var why = ""
            for ((i, plan) in plans.withIndex()) {
                if (Budget.over()) { if (why.isEmpty()) why = "not in time"; break }
                if (!handTest() && failedNow("hotspot:$plan") && plans.size > 1 && i < plans.size - 1) { Dbg.log("route", "hotspot $plan failed a moment ago: skipped"); continue }
                val share = if (i == plans.size - 1) Budget.left() else maxOf(Budget.left() / (plans.size - i), 24_000)
                val ok = try { Budget.step(share) { hotspotPlan(p, plan) } }
                    catch (e: Exception) { why = e.message ?: e.toString(); Dbg.log("route", "hotspot $plan failed: $why"); if (!Outcome.byUser(why)) justFailed["hotspot:$plan"] = now(); false }
                val host = plan.substringBefore('_')
                if (ok) {
                    Hosts.up(p, "hotspot", host, p.linkFreq)
                    Core.publish(); watch(p)
                    return true
                }
                // Both kinds failed with this host: that's one failure for the host.
                if (Outcome.byUser(why) || Budget.stopped) throw IllegalStateException(why.ifEmpty { "stopped" })   // you ended it: no other way is tried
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
        val what = if (kind == "group") "a Wi-Fi Direct group as a hotspot" else "Android's local hotspot"
        if (plan.startsWith("them")) {
            p.add(InfoEvent("Asking ${p.name} to open $what…"))
            val creds = ask(p, "lohs:" + p.id, Proto.obj("t" to "lohs_create", "kind" to kind), 15_000)
            if (creds?.optString("t") != "lohs_ready") throw IllegalStateException("${p.name} couldn't open $what (${creds?.optString("reason") ?: "no answer"})")
            try {
                p.add(InfoEvent("Joining ${creds.optString("ssid")} as Wi-Fi…"))
                PhoneHotspot.joinAndUse(p, creds, allowManual = true)
            } catch (e: Exception) { Core.sendAny(p, Proto.obj("t" to "lohs_end")); throw e }
            p.linkHow = plan
            p.add(InfoEvent("Now on ${p.name}'s hotspot${chanNote(p.linkFreq)}"))
            return true
        }
        p.add(InfoEvent("Opening $what on this phone…"))
        val mf = CompletableFuture<JSONObject>()
        PhoneHotspot.host(kind) { mf.complete(it) }
        val mine = mf.getNow(null) ?: Budget.await(mf, 15_000)
        if (mine?.optString("t") != "lohs_ready") throw IllegalStateException("this phone couldn't open $what (${mine?.optString("reason") ?: "no answer"})")
        Budget.onStop { PhoneHotspot.end(p, tell = true) }
        val ans = ask(p, "lohsjoin:" + p.id, Proto.obj("t" to "lohs_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass"),
            "ip" to mine.optString("ip"), "manual" to true, "ms" to Budget.left()), maxOf(40_000L, Budget.left() + 5_000))
        val ip = ans?.optString("ip") ?: ""
        if (ip.isEmpty() || !useLink(p, ip, "hotspot", null)) {
            PhoneHotspot.stopHosting()
            throw IllegalStateException("${p.name} couldn't join this phone's hotspot (${ans?.optString("reason")?.ifEmpty { null } ?: if (ip.isEmpty()) "no answer" else "no reply on it"})")
        }
        // The joining phone says which channel it found us on (Android doesn't tell the host its hotspot's channel).
        p.linkHow = plan; p.linkFreq = mine.optInt("freq").takeIf { it > 0 } ?: ans?.optInt("freq") ?: 0
        if (kind == "lohs") Prep.sawHotspot(ans?.optInt("freq") ?: 0)
        p.add(InfoEvent("Now on this phone's hotspot (${p.name} joined)${chanNote(p.linkFreq)}"))
        return true
    }

    fun deactivate(p: Peer, say: Boolean = true) {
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
                val sent = Core.sendAny(p, Proto.obj("t" to "p2p_end"))
                if (groupWifi != null) leaveGroupWifi()
                if (Routes.joinedP2p) Routes.leaveP2p() else if (Routes.hosting) Routes.removeP2p()
                if (!sent && p.btNearby) thread(isDaemon = true) { Beacon.endPhoneGroup(p) }
                p.routeIp = null; p.routeFactory = null; p.activeRoute = null
                p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
                if (say) p.add(InfoEvent("Wi-Fi Direct closed; back on the router"))
            }
            else -> return
        }
        p.linkHow = ""; p.linkFreq = 0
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

    private fun watch(p: Peer) {
        if (watching) return
        watching = true
        thread(isDaemon = true, name = "route-watch") {
            try {
                var n = 0; var misses = 0
                while (p.activeRoute != null) {
                    Thread.sleep(1000)
                    if (Core.activeBulk.get() > 0 || p.queue.isNotEmpty() || SpeedState.running.value) { busy(); KeepAlive.touch(p); misses = 0; continue }
                    // Nobody lost internet: it stays open while Velox runs. This phone lost it: closed 5 min after the
                    // last transfer or message (the heads-up card shows for the last minute).
                    if (KeepAlive.check(p) { deactivate(p, say = false) }) break
                    if (p.manualRoute != null) { misses = 0; continue }
                    // An open fast link stays open while Velox runs (like Feem/SHAREit): "Back to router" ends it.
                    // Every 10 s it's checked: if it really died, both phones go back to the router together.
                    if (++n % 10 != 0) continue
                    if (Core.reachable(p, 3000)) { misses = 0; continue }
                    if (++misses >= 2) {
                        p.add(InfoEvent("The ${Proto.routeLabel(p.activeRoute ?: "direct")} link stopped answering; back on the router"))
                        deactivate(p, say = false); break
                    }
                }
            } finally { watching = false }
        }
    }

    // ---------------- automatic switch before a send ----------------
    private fun routerNow(p: Peer): Double {
        val r = load(routerKey(p))
        if (r.has("score") && now() - r.optLong("at") < ROUTER_FRESH) return r.optDouble("score")
        if (!viaRouter(p)) return 0.0
        val ip = p.ip ?: return 0.0
        val v = Speed.upload(ip, 2, 4)
        if (v > 0) saveRouter(p, v)
        return v
    }

    /** Before this phone sends a job to another phone (after duplicates are known). True if on a fast route now. */
    fun prepare(p: Peer, bytes: Long): Boolean {
        if (p.plat != "android") return false
        if (p.manualRoute != null) {
            // The golden rule: the route you picked is set up before every transfer, through any connection.
            var build = true
            repeat(8) {
                if (build && buildLive(p)) return p.activeRoute != null
                val failed = p.manualRoute ?: return p.activeRoute != null
                val (text, opts) = RouteAsk.buildForPhone(p, failed, bytes, viaRouter(p))
                // On both phones; whoever answers first settles it (v0.2.0).
                when (applyChoice(p, SharedAsk.ask(p, text, opts))) {
                    "up" -> return true
                    "router" -> return false
                    "retry" -> build = true
                    else -> build = false        // that choice failed too: ask again
                }
            }
            throw RouteCancelled()
        }
        if (p.activeRoute != null) { busy(); return true }
        // No test before a transfer any more (v0.1.22): one left the job stuck at "Queued" on both phones. The
        // transfer itself is the measurement; a slow one offers a speed test in its card.
        if (!Core.ctx.prefs().getBoolean("auto_route", true) || bytes < (64L shl 20) || !viaRouter(p)) return false
        // A test showed TDLS is faster over this router: switch it on for this send (falls back silently).
        p.control?.remoteIp?.let { Tdls.before(p, it, ownRouterIps().firstOrNull { m -> Proto.net(m) == Proto.net(it) }) }
        val rs = load("rs_${p.id}")
        data class Cand(val route: String, val score: Double, val trusted: Boolean)
        val cands = mutableListOf<Cand>()
        for (r in listOf("direct", "hotspot")) {
            if (r == "direct" && Build.VERSION.SDK_INT < 29) continue
            val d = rs.optJSONObject(r) ?: continue
            if (!d.optBoolean("everOk")) continue
            // The hotspot has to earn its place: only if its last attempt with this phone worked.
            if (r == "hotspot" && !d.optBoolean("ok")) { Dbg.log("route", "hotspot benched for ${p.name} (its last attempt failed)"); continue }
            val good = d.optBoolean("ok") && d.optDouble("score") >= SLOW && now() - d.optLong("at") < FAST_FRESH
            val score = if (good) d.optDouble("score") else maxOf(d.optDouble("lastOk", 0.0), d.optDouble("score", 0.0))
            if (score > 0) cands += Cand(r, score, good)
        }
        if (cands.isEmpty()) {
            // First meeting (v0.2.0): 1 GB or more asks both phones once: the full test, or let Velox decide.
            if (bytes >= (1L shl 30) && !prefs().getBoolean("fm_${p.id}", false) && Build.VERSION.SDK_INT >= 29) {
                prefs().edit().putBoolean("fm_${p.id}", true).apply()
                val c = SharedAsk.ask(p, "First big send to ${p.name} (${Platform.size(bytes)}): run the full speed test first, or let Velox decide?", listOf(
                    AskOption("test", "Run the full test", "can take a few minutes; then the fastest route", true, true),
                    AskOption("skip", "Skip, let Velox decide", "from what both phones can host", true, false)))
                if (c == "cancel") throw RouteCancelled()
                if (c == "test") {
                    runTestAndWait(p)
                    val best = summary(p).filter { it.value.second && it.value.first > 0 && now() - it.value.third < 10 * 60_000 }.maxByOrNull { it.value.first }?.key
                    if (best == null || best == "router") return p.activeRoute != null
                    p.add(InfoEvent("The test picked ${label(best)}: switching…"))
                    return live(p, best, auto = true) { if (best == "direct") activate(p) else activateHotspot(p) }
                }
            }
            // No record for this pair yet: big jobs try Wi-Fi Direct once (a quick check after setup keeps it honest).
            val d = rs.optJSONObject("direct")
            val failedLately = d != null && !d.optBoolean("ok") && now() - d.optLong("at") < 3_600_000L
            if (bytes < (200L shl 20) || Build.VERSION.SDK_INT < 29 || failedLately) return false
            p.add(InfoEvent("No record with ${p.name} yet: trying Wi-Fi Direct…"))
            val up = live(p, "direct", auto = true) { activate(p) }
            if (!up) { p.add(InfoEvent("Sending over the router instead")); return false }
            val v = p.ip?.let { Speed.upload(it, 2, 4, p.factory()) } ?: 0.0
            saveRoute(p, "direct", v > 0, v)
            busy(); return true
        }
        val top = cands.maxOf { it.score }
        // The fastest wins; close results (within 10%) go to Wi-Fi Direct (both phones keep their Wi-Fi).
        val pick = cands.firstOrNull { it.route == "direct" && it.score * 1.10 >= top } ?: cands.maxByOrNull { it.score }!!
        // A router known to cap every device here (the router limit): its speed counts no higher than that.
        val lim = RouterLimit.limit()
        val router = routerNow(p).let { if (lim > 0) minOf(it, lim) else it }
        if (lim > 0) Dbg.log("route", RouterLimit.line())
        val routerSecs = if (router <= 0) Double.MAX_VALUE else bytes * 8.0 / (router * 1e6)
        val fastSecs = bytes * 8.0 / (pick.score * 1e6) + (COST[pick.route] ?: 12.0)
        if (fastSecs + 5 >= routerSecs) return false
        p.add(InfoEvent("Switching to ${label(pick.route)} for a faster transfer…"))
        // At most 25 s to set it up; otherwise the file goes over the router right away.
        // The hotspot gets a minute: the other phone may need its Wi-Fi pop-up (Android's scans can be stale).
        val up = live(p, pick.route, auto = true) { if (pick.route == "direct") activate(p) else activateHotspot(p) }
        if (!up) { p.add(InfoEvent("Sending over the router instead")); return false }
        if (!pick.trusted) {
            val v = p.ip?.let { Speed.upload(it, 2, 4, p.factory()) } ?: 0.0
            saveRoute(p, pick.route, v > 0, v)
            if (v < SLOW || v < router * 1.3) {
                p.add(InfoEvent("${label(pick.route)} is only ${SpeedState.fmt(v / 8)} MB/s here; going back to the router"))
                deactivate(p, say = false)
                return false
            }
        }
        return true
    }

    private fun label(r: String) = if (r == "hotspot") "the hotspot" else Proto.routeLabel(r)

    /** Sets up the route picked by hand. True if it's up ("router": true if the router reaches the other phone). */
    fun buildManual(p: Peer): Boolean {
        val r = p.manualRoute ?: return false
        if (r == "router") { if (p.activeRoute != null) deactivate(p, say = false); return viaRouter(p) }
        if (r == "direct" && Build.VERSION.SDK_INT < 29) { lastFail = "Wi-Fi Direct needs Android 10 or newer"; return false }
        if (p.activeRoute == r) { busy(); return true }
        // Android doesn't let apps turn Wi-Fi on: say so at once (and open the Wi-Fi panel for one tap).
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        if (!wm.isWifiEnabled) {
            lastFail = "this phone's Wi-Fi is off (turn it on in Wi-Fi settings)"
            Routes.openWifi()
            return false
        }
        if (p.activeRoute != null) deactivate(p, say = false)
        val ok = limited(60_000) { if (r == "direct") activate(p) else activateHotspot(p) }
        if (!ok && lastFail.isEmpty()) lastFail = if (r == "direct") "the Wi-Fi Direct link didn't come up" else "the hotspot link didn't come up"
        return ok
    }

    /** Why the last setup of a picked route failed, in plain words ("" if unknown). */
    @Volatile var lastFail = ""

    /** Sets up the picked route with the countdown card. False if it failed or was skipped: the question comes next. */
    private fun buildLive(p: Peer): Boolean {
        val r = p.manualRoute ?: return false
        if (r == "router" || p.activeRoute == r) return buildManual(p)
        lastFail = ""
        return live(p, r, auto = false) { buildManual(p) }
    }

    /**
     * Runs a setup with a countdown card (what it's doing, a bar that fills up to the time limit, Skip). At 0 or on
     * Skip it stops: a chosen route then asks you; Auto goes on (to the router).
     */
    private fun live(p: Peer, r: String, auto: Boolean, work: () -> Boolean): Boolean {
        val limit = RouteAsk.limitMs(r)
        val card = SetupEvent(r, limit, if (auto) "Switching to ${Proto.routeLabel(r)}" else "Setting up ${Proto.routeLabel(r)}")
        p.add(card)
        var run: Any? = null
        val f = java.util.concurrent.CompletableFuture<Boolean>()
        kotlin.concurrent.thread(isDaemon = true) {
            Budget.start(limit + 2_000); run = Budget.handle()
            try { f.complete(work()) } catch (e: Exception) { lastFail = e.message ?: ""; f.complete(false) } finally { Budget.finish() }
        }
        var start = now()
        try {
            while (true) {
                try { return f.get(250, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.TimeoutException) {}
                // Someone is being asked to join a network: this clock stands still (v0.2.2).
                if (Routes.waitingForUser()) { start += 250; card.popup = true } else card.popup = false
                card.leftMs = (limit - (now() - start)).coerceAtLeast(0)
                if (card.skipped || card.leftMs <= 0) {
                    Dbg.log("route", if (card.skipped) "Skip: ${Proto.routeLabel(r)} setup stopped" else "${Proto.routeLabel(r)} isn't up after ${limit / 1000} s: skipping")
                    Budget.stopRun(run)
                    try { f.get(15, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {}
                    if (p.activeRoute != null && p.activeRoute != r) deactivate(p, say = false)
                    return p.activeRoute == r
                }
            }
        } finally { Core.remove(p, card) }
    }

    /** Runs the full quick test here (as the Test button does) and waits for it to end. */
    /** May a slow transfer offer "Run a speed test"? Auto only, no test running, nothing better already confirmed. */
    fun slowAllowed(p: Peer): Boolean {
        if (p.manualRoute != null || SpeedState.running.value) return false
        if (p.plat == "android") {
            val best = summary(p).filter { it.value.second && it.value.first > 0 && now() - it.value.third < 86_400_000L }.maxByOrNull { it.value.first }?.key
            if (best != null && best == (p.activeRoute ?: "router")) return false
        }
        return true
    }

    /** The slow line's button: pause on both sides, test, resume (the resend goes the fastest way). */
    fun slowTest(p: Peer, e: TransferEvent) {
        try {
            p.add(InfoEvent("The transfer is paused for a speed test; it resumes on the fastest route"))
            if (!e.paused) Sender.userPause(p, e, true)
            Thread.sleep(1500)
            runTestAndWait(p)
        } catch (x: Exception) { Dbg.log("test", "slow test: ${x.message}") }
        finally { if (e.paused || (e.finished && !e.ok && !e.cancelled)) Sender.userPause(p, e, false) }
    }

    private fun runTestAndWait(p: Peer) {
        SpeedState.startTest(p, "all")
        val until = now() + SpeedState.DEEP_MS + 30_000
        Thread.sleep(500)
        while (SpeedState.running.value && now() < until) Thread.sleep(500)
    }

    /** Does what was chosen in the question: "up", "router", "retry" or "failed". Throws RouteCancelled for Cancel. */
    private fun applyChoice(p: Peer, choice: String): String = when (choice) {
        "cancel" -> throw RouteCancelled()
        "retry" -> "retry"
        "router" -> { if (p.activeRoute != null) deactivate(p, say = false); pick(p, "router"); p.add(InfoEvent("Route: Router (chosen)")); "router" }
        "test" -> {
            p.add(InfoEvent("Running a speed test, then using the fastest route…"))
            runTestAndWait(p)
            val best = summary(p).filter { it.value.second && it.value.first > 0 && now() - it.value.third < 5 * 60_000 }.maxByOrNull { it.value.first }?.key
            if (best == null || best == "router") {
                if (p.activeRoute != null) deactivate(p, say = false)
                pick(p, "router")
                p.add(InfoEvent("The router won: Route: Router (chosen)")); "router"
            } else switchTo(p, best)
        }
        else -> switchTo(p, choice)
    }

    private fun switchTo(p: Peer, r: String): String {
        if (p.activeRoute == r) return "up"
        if (p.activeRoute != null) deactivate(p, say = false)
        val ok = limited(60_000) { if (r == "direct") activate(p) else activateHotspot(p) }
        if (ok) pick(p, r)
        p.add(InfoEvent(if (ok) "Route: ${Proto.routeLabel(r)} (chosen)" else "${Proto.routeLabel(r)} couldn't be set up either"))
        return if (ok) "up" else "failed"
    }

    /** What you chose becomes your pick (both devices' menus show it): the menu never shows a route not in use. */
    private fun pick(p: Peer, r: String) { if (p.manualRoute != null) { p.manualRoute = r; Core.publish() } }

    // ---------------- the route picked by hand ----------------
    /**
     * "Approve hotspot": joins the hotspot once with plenty of time, so you can tap Connect on Android's prompt.
     * Android remembers that approval; from then on Velox joins it by itself, without a prompt. Then back to Auto.
     */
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
        val busy = SpeedState.running.value || (SpeedState.remote.value != null && now() - SpeedState.remoteAt < 30_000)
        if (busy) p.add(InfoEvent("A speed test is running: change the route when it ends"))
        return busy
    }

    fun approveHotspot(p: Peer) {
        if (testBusy(p)) return
        p.add(InfoEvent("Approving the hotspot: tap Connect on Android's pop-up when it shows (only needed once)"))
        val before = p.manualRoute
        setManual(p, "hotspot")
        val until = now() + 75_000
        while (now() < until && p.activeRoute != "hotspot") Thread.sleep(500)
        if (p.activeRoute == "hotspot") p.add(InfoEvent("Hotspot approved: Android joins it by itself from now on"))
        else p.add(InfoEvent("The hotspot wasn't approved this time; try again and tap Connect on the pop-up"))
        Thread.sleep(1500)
        setManual(p, before ?: "auto")
    }

    fun setManual(p: Peer, route: String) {
        if (testBusy(p)) return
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
        when (route) {
            "auto" -> { p.manualRoute = null; p.add(InfoEvent("Route: Auto")); if (viaRouter(p)) deactivate(p) }
            "router" -> {
                if (!viaRouter(p) && p.activeRoute == null) { p.add(InfoEvent("Router: not on the same Wi-Fi network")); return }
                p.manualRoute = "router"; deactivate(p, say = false); p.add(InfoEvent("Route: Router (chosen)"))
            }
            "direct", "hotspot" -> {
                if (route == "direct" && Build.VERSION.SDK_INT < 29) { p.add(InfoEvent("Wi-Fi Direct between phones needs Android 10 or newer")); return }
                p.manualRoute = route
                Core.publish()   // the other phone's menu shows the pick right away
                // Picked by hand: up to 60 s, and joining by hand is allowed.
                val ok = limited(60_000) { if (route == "direct") activate(p) else activateHotspot(p) }
                // Your pick stays (the golden rule): the next transfer tries it again and asks you if it still can't.
                if (ok) p.add(InfoEvent("Route: ${Proto.routeLabel(route)} (chosen)"))
                else p.add(InfoEvent("Couldn't set up ${Proto.routeLabel(route)} right now. It stays chosen: the next transfer tries again, and asks you if it still can't."))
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
            noRouter -> Hosts.order(p, route).take(1)      // no router to come back to: one host only
            else -> Hosts.order(p, route)
        }
        var best: JSONObject? = null; var bestScore = -1.0; var lastWhy = ""; var state = "not_set_up"
        for ((i, h) in hosts.withIndex()) {
            if (Budget.stopped) break
            val hn = Hosts.name(p, h)
            if (i > 0) { cleanBoth(p); settle() }
            SpeedState.line("$label · $hn hosts: setting up…")
            lastFail = ""; lastWhy = ""
            val up = was || try {
                Budget.step(if (i == hosts.size - 1) Budget.left() else maxOf(Budget.left() / 2, 60_000)) {
                    if (route == "direct") activate(p, only = h) else activateHotspot(p, onlyHost = h)
                }
            } catch (e: OutOfTime) { if (Budget.stopped) throw e; lastWhy = if (e.message == "stalled") "nothing happened for 20 s" else "not in time"; false }
            // Every failure says what comes next (v0.2.2).
            val then = if (i < hosts.size - 1) " · now with ${Hosts.name(p, hosts[i + 1])} hosting" else ""
            if (!up) {
                if (lastWhy.isEmpty()) lastWhy = lastFail.ifEmpty { "couldn't set it up" }
                state = Outcome.of(false, lastWhy)
                if (state == "skipped") { SpeedState.line("$label · $hn hosts: skipped ($lastWhy)"); break }
                SpeedState.line("$label · $hn hosts: didn't work ($lastWhy)$then")
                continue
            }
            Budget.progress()
            val ip = p.ip ?: continue
            val f = p.factory()
            val rtt = Speed.tcpRttMs(ip, f)
            val (u, d, n) = try { Speed.measure(ip, route, true, "$label · $hn hosts", f, p.id) }
                catch (e: OutOfTime) { if (Budget.stopped) throw e; Triple(0.0, 0.0, 8) }
            val kind = when {
                route == "hotspot" && p.linkHow.endsWith("lohs") -> "Android's local hotspot"
                route == "hotspot" -> "Wi-Fi Direct group as a hotspot"
                else -> ""
            }
            val routerFreq = Platform.linkInfo().optInt("freq")
            val ch = listOf(kind, bandText(p.linkFreq), channelVerdict(routerFreq, p.linkFreq)).filter { it.isNotEmpty() }.joinToString(" · ")
            val ok = u > 0 || d > 0
            if (ok) {
                Hosts.measured(p, route, h, u, d, p.linkFreq)
                SpeedState.line("$label · $hn hosts: ${dirs(p, u, d)}${if (ch.isNotEmpty()) " · $ch" else ""}")
                val sc = FastMetric.score(u, d)
                if (sc > bestScore) { bestScore = sc; best = entry(route, true, u, d, rtt, ch, n).put("host", hn).put("hostKey", h).put("freq", p.linkFreq) }
            } else if (Speed.thrownOut.isNotEmpty()) { lastWhy = Speed.thrownOut; state = "impossible" }
            else { lastWhy = "no data got through"; state = "no_data"; SpeedState.line("$label · $hn hosts: didn't work (no data got through)$then") }
            if (!was && !noRouter && p.manualRoute != route) deactivate(p, say = false)
        }
        val b = best
        if (b != null) {
            // The one line the panel reads (best host only).
            SpeedState.line("$label (${b.optString("host")} hosts): up ${SpeedState.fmt(b.optDouble("up") / 8)} MB/s / down ${SpeedState.fmt(b.optDouble("down") / 8)} MB/s")
            routes.put(b)
            saveRoute(p, route, true, minOf(b.optDouble("up"), b.optDouble("down")))
        } else {
            val why = lastWhy.ifEmpty { "couldn't set it up" }
            SpeedState.line(when (state) {
                "skipped" -> "$label: skipped ($why)"
                "impossible" -> "$label: $why"
                else -> "$label: didn't work ($why)"
            } + next)
            routes.put(entry(route, false, note = why, state = state))
            // Auto learns only from a route that was really tried and really failed.
            if (Outcome.counts(state)) saveRoute(p, route, false, 0.0) else Dbg.log("route", "$label with ${p.name}: $state, so nothing is learned from it")
        }
    }

    /** TDLS between the two phones on this router: measured after the plain router; kept only if it's faster. */
    private fun tryTdls(p: Peer, ip: String, u: Double, d: Double): Triple<Double, Double, Boolean> {
        if (!Tdls.supported()) { SpeedState.line("Router: this phone doesn't support TDLS direct links"); return Triple(u, d, false) }
        val mine = ownRouterIps().firstOrNull { Proto.net(it) == Proto.net(ip) } ?: return Triple(u, d, false)
        SpeedState.line("Router: trying a TDLS direct link (straight between the two phones, on the router's channel)…")
        Core.send(p, Proto.obj("t" to "tdls", "on" to true, "ip" to mine))
        Tdls.set(ip, true)
        Budget.sleep(3000)
        val (u2, d2, _) = Speed.measure(ip, "router", true, "Router (TDLS)", peerId = p.id)
        val before = FastMetric.score(u, d); val after = FastMetric.score(u2, d2)
        if (after > before * 1.15) {
            SpeedState.line("Router: TDLS is faster (${SpeedState.mb(after)} vs ${SpeedState.mb(before)}): kept for sends over the router")
            Tdls.keep(p, true)
            return Triple(u2, d2, true)
        }
        SpeedState.line("Router: TDLS gave ${SpeedState.mb(after)}, no faster than ${SpeedState.mb(before)}: left off")
        Tdls.set(ip, false); Core.send(p, Proto.obj("t" to "tdls", "on" to false, "ip" to mine))
        Tdls.keep(p, false)
        return Triple(u, d, false)
    }

    /**
     * Runs the test on this phone (v0.2.0: every test the user starts is a deep test: it aims to finish, waits while
     * progress shows, gives up only after ~20 s with nothing happening). [route]: "all", "router", "direct", "hotspot".
     * Every route is tested fresh: nothing is skipped because it failed before (a test is a manual override).
     */
    fun runTest(p: Peer, route: String) {
        if (route == "current") { runCurrent(p); return }
        // Every test starts from zero on both phones, with the connection back on the router.
        cleanBoth(p)
        allRace = false
        val started = now()
        val routes = JSONArray()
        val noRouter = !sameRouter(p)
        val list = listOf("router", "direct", "hotspot").filter { route == "all" || route == it }
        try {
            SpeedState.line("This can take a few minutes")
            // Both phones' Wi-Fi links: the usual reason the router route is slow.
            val mine = Platform.linkInfo()
            val theirs = if (p.control != null) Speed.peerLink(p) else null
            Speed.peerStrong = Speed.strongLink(theirs)
            SpeedState.line("This phone: ${linkText(mine)}")
            SpeedState.line("${p.name}: ${linkText(theirs)}")
            p.card?.let { SpeedState.line("${p.name}: " + Prep.describe(p.name, it)) }
            SpeedState.line("This phone: " + Prep.describe(Core.myName, Prep.card()))
            val rf = mine.optInt("freq")
            if (isDfs(rf)) SpeedState.line("Router is on channel ${chan(rf)} (radar): groups and hotspots can't use it, so fast routes will hop. Channel 36 is best.")
            for ((i, r) in list.withIndex()) {
                if (Budget.stopped) break
                val name = Proto.routeLabel(r)
                val next = if (i < list.size - 1) " · going on to ${label(list[i + 1])}" else ""
                SpeedState.line("Route ${i + 1}/${list.size}: $name")
                if (r == "router") {
                    try {
                        Budget.step(90_000) {
                            settle()
                            // Measured on the router address itself, never over another link.
                            val ip = routerIpOf(p)
                            if (!noRouter && ip != null) {
                                val rtt = Speed.tcpRttMs(ip)
                                var (u, d, n) = Speed.measure(ip, "router", true, "Router", peerId = p.id)
                                var note = Beacon.wifiSsid()
                                if ((u > 0 || d > 0) && p.plat == "android") {
                                    val t = tryTdls(p, ip, u, d)
                                    if (t.third) { u = t.first; d = t.second; note = listOf(note, "TDLS direct link").filter { it.isNotEmpty() }.joinToString(" · ") }
                                }
                                if (u > 0 || d > 0) {
                                    SpeedState.line("Router: ${dirs(p, u, d)}")
                                    SpeedState.line("Router: up ${SpeedState.fmt(u / 8)} MB/s / down ${SpeedState.fmt(d / 8)} MB/s")
                                    saveRouter(p, minOf(u, d))
                                    RouterLimit.note(p, FastMetric.score(u, d), minOf(mine.optInt("linkMbps"), theirs?.optInt("linkMbps") ?: 0).takeIf { it > 0 } ?: 0)
                                    routes.put(entry("router", true, u, d, rtt, note, n))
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
            Budget.check()
            // The winner: the best of each route's best, judged by the fastest-route setting (Most stable by default).
            var winner = ""; var best = 0.0
            val streams = JSONObject()
            for (i in 0 until routes.length()) {
                val o = routes.getJSONObject(i)
                if (!o.optBoolean("ok")) continue
                val sc = FastMetric.score(o.optDouble("up"), o.optDouble("down"))
                if (sc > best) { best = sc; winner = o.optString("route") }
                if (o.optInt("streams") > 0) { streams.put(o.optString("route"), o.optInt("streams")); prefs().edit().putInt("bs2_${p.id}_" + o.optString("route"), o.optInt("streams")).apply() }
            }
            val dfs = isDfs(mine.optInt("freq"))
            val limit = RouterLimit.line()
            val verdict = when {
                winner.isEmpty() -> ""
                dfs && winner == "router" -> "Best: Router at ${SpeedState.fmt(best / 8)} MB/s. Your router's channel ${chan(mine.optInt("freq"))} (radar) slows the fast routes: set it to 36"
                else -> "Best: ${Proto.routeLabel(winner)} at ${SpeedState.fmt(best / 8)} MB/s (${FastMetric.label(FastMetric.mode).lowercase()})" + if (limit.isNotEmpty() && winner != "router") " · $limit" else ""
            }
            val res = Proto.obj("t" to "race_result", "routes" to routes, "winner" to winner, "streams" to streams,
                "secs" to (now() - started) / 1000, "verdict" to verdict, "a" to Core.myName, "b" to p.name,
                "links" to JSONObject().put("mine", mine).put("theirs", theirs ?: JSONObject()))
            SpeedState.line("Done in ${SpeedState.dur(now() - started)}")
            // One shared result: this phone measured, built it once, and sends it; both phones show the same numbers.
            Core.send(p, Proto.obj("t" to "race_share", "routes" to routes, "streams" to streams, "hosts" to Hosts.all(p),
                "winner" to winner, "verdict" to verdict, "secs" to (now() - started) / 1000, "a" to Core.myName, "b" to p.name))
            SpeedState.onRaceResult(p, res)
        } finally { allRace = false }
    }

    /** "Current link": measures whatever the two phones are connected by right now (~10 s), sets nothing up. */
    private fun runCurrent(p: Peer) {
        val started = now()
        val ip = p.ip ?: throw IllegalStateException("${p.name} isn't connected")
        val r = p.route
        SpeedState.line("Current link: ${Proto.routeLabel(r)} at $ip${chanNote(p.linkFreq)}")
        val mine = Platform.linkInfo()
        SpeedState.line("This phone: ${linkText(mine)}")
        val f = p.factory()
        val rtt = Speed.tcpRttMs(ip, f)
        val (u, d, n) = Speed.measure(ip, r, false, Proto.routeLabel(r), f, p.id)
        val v = if (r != "router") channelVerdict(mine.optInt("freq"), p.linkFreq) else ""
        if (v.isNotEmpty()) SpeedState.line(v)
        val routes = JSONArray().put(entry(r, u > 0 || d > 0, u, d, rtt, v, n))
        if (n > 0 && (u > 0 || d > 0)) prefs().edit().putInt("bs2_${p.id}_$r", n).apply()
        SpeedState.line("Done in ${(now() - started) / 1000} s")
        SpeedState.onRaceResult(p, Proto.obj("t" to "race_result", "routes" to routes, "winner" to if (u > 0 || d > 0) r else "",
            "streams" to JSONObject().put(r, n), "secs" to (now() - started) / 1000,
            "verdict" to if (u > 0 || d > 0) "Current link (${Proto.routeLabel(r)}): ${SpeedState.fmt(minOf(u, d) / 8)} MB/s" else ""))
    }

    /** The other phone ran a test with us: keep its results as ours (its "they host" is our "we host"). */
    fun onRaceShare(p: Peer, j: JSONObject) {
        SpeedState.remoteEnded(p)
        val routes = j.optJSONArray("routes") ?: return
        p.add(ResultEvent.from(j, SpeedState.lines.value, p))
        LiveTest.end()
        for (i in 0 until routes.length()) {
            val o = routes.getJSONObject(i)
            val r = o.optString("route"); val ok = o.optBoolean("ok"); val sc = minOf(o.optDouble("up"), o.optDouble("down"))
            val st = o.optString("state").ifEmpty { Outcome.of(ok, o.optString("note")) }
            if (r == "router") { if (ok) saveRouter(p, sc) } else if (ok || Outcome.counts(st)) saveRoute(p, r, ok, if (ok) sc else 0.0)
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
            Routes.hostP2p { j ->
                if (j.optString("t") == "p2p_ready") {
                    hostingGroup = true
                    out(Proto.obj("t" to "lohs_ready", "ssid" to j.optString("ssid"), "pass" to j.optString("pass"), "ip" to j.optString("ip"), "kind" to "group"))
                } else out(Proto.obj("t" to "lohs_failed", "reason" to j.optString("reason", "no group")))
            }
            return
        }
        hostLohs(out)
    }

    private fun hostLohs(out: (JSONObject) -> Unit) {
        fun failed(why: String) { Dbg.log("lohs", "failed: $why"); out(Proto.obj("t" to "lohs_failed", "reason" to why)) }
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        stopLohs()
        // A phone can't host a Wi-Fi Direct group and a hotspot well at once.
        if (Routes.hosting) { Routes.removeP2p(); hostingGroup = false }
        val before = v4s().map { it.second }.toSet()
        val f = CompletableFuture<WifiManager.LocalOnlyHotspotReservation>()
        val h = Handler(Looper.getMainLooper())
        h.post {
            try {
                wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) { if (!f.complete(r)) r.close() }
                    override fun onStopped() { onLohsStopped() }
                    override fun onFailed(reason: Int) {
                        f.completeExceptionally(IllegalStateException(when (reason) {
                            1 -> "no free channel"; 3 -> "the phone's own hotspot or tethering is on"; 4 -> "hotspots are not allowed on this phone"
                            else -> "Android refused (code $reason)"
                        }))
                    }
                }, h)
            } catch (e: Exception) { f.completeExceptionally(e) }
        }
        val got: WifiManager.LocalOnlyHotspotReservation? = try { Budget.await(f, 12_000) } catch (e: Exception) { failed(e.message ?: "could not start"); return }
        val r = got ?: run { failed("Android didn't start it in time"); return }
        reservation = r; hosting = true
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
        SpeedState.line("Local hotspot $ssid open${if (ip.isNotEmpty()) " at $ip" else ""}")
        out(Proto.obj("t" to "lohs_ready", "ssid" to ssid, "pass" to pass, "ip" to ip, "kind" to "lohs"))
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

    private fun stopLohs() {
        val r = reservation; reservation = null
        hosting = false
        try { r?.close() } catch (_: Exception) {}
    }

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
        stopLohs()
        if (hostingGroup) { hostingGroup = false; Routes.removeP2p() }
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

    /** Joiner side: joins the hotspot as Wi-Fi, finds the host by the network's gateway, checks it answers. */
    fun joinAndUse(p: Peer, creds: JSONObject, allowManual: Boolean) {
        val ssid = creds.getString("ssid"); val pass = creds.getString("pass")
        joined?.leave(); joined = null
        Routes.joinPeer = p.id
        val jn = try { Routes.joinWifi(ssid, pass, pc = false, allowManualAsked = allowManual) } finally { Routes.joinPeer = null }
        Budget.onStop { jn.leave() }
        val host = jn.gateway ?: creds.optString("ip").ifEmpty { null }
            ?: run { jn.leave(); throw IllegalStateException("joined, but found no host address") }
        adopt(p, jn, host)
        if (!Core.reachable(p)) { leaveJoined(p); throw IllegalStateException("joined, but ${p.name} doesn't answer at $host") }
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
            joined?.leave(); joined = null
            Routes.joinPeer = p.id
            val jn = try { Routes.joinWifi(j.getString("ssid"), j.getString("pass"), pc = false, allowManualAsked = j.optBoolean("manual", true)) } finally { Routes.joinPeer = null }
            val host = jn.gateway ?: j.optString("ip").ifEmpty { null } ?: throw IllegalStateException("joined, but found no host address")
            adopt(p, jn, host)
            if (!Core.reachable(p)) { leaveJoined(p); throw IllegalStateException("joined, but ${p.name} doesn't answer at $host") }
            if (p.control == null) { p.lostAt = 0; Core.awaitControl(p, 8000) }
            Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to (jn.myIp ?: ""), "swap" to true, "freq" to p.linkFreq))
        } catch (e: Exception) {
            Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to "", "swap" to true, "reason" to (e.message ?: "join failed")))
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

    private fun leaveJoined(p: Peer) {
        joined?.leave(); joined = null; joinedPeer = null
        p.routeFactory = null; p.routeIp = null; if (p.activeRoute == "hotspot") p.activeRoute = null
    }

    /** Closes the hotspot link with [p] (either role). */
    fun end(p: Peer, tell: Boolean = true) {
        if (tell) Core.sendAny(p, Proto.obj("t" to "lohs_end"))
        if (joined != null) leaveJoined(p)
        if (hosting || hostingGroup) stopHosting()
        if (p.activeRoute == "hotspot") { p.routeIp = null; p.routeFactory = null; p.activeRoute = null }
        p.control?.let { if (Proto.routeOf(it.remoteIp) == "hotspot") it.close() }
        Proto.forget("hotspot")
    }

    /** The other phone closed it. */
    fun onEnd(p: Peer) = end(p, tell = false)

    /** Android dropped the joined network. */
    fun lost() {
        val p = joinedPeer ?: return
        if (p.activeRoute == "hotspot") { p.routeIp = null; p.activeRoute = null; p.add(InfoEvent("The hotspot link ended")); Core.publish() }
        joined = null; joinedPeer = null; p.routeFactory = null
    }
}
