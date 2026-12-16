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
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Phone ↔ phone fast routes, next to the shared router:
 *  - Wi-Fi Direct: the other phone hosts a group, this phone joins it. Both phones keep their normal Wi-Fi.
 *  - Phone hotspot: the other phone opens a private Velox hotspot (Android's local-only hotspot, no internet shared),
 *    this phone joins it. The joining phone may drop its router Wi-Fi while on it, depending on the phone.
 * If the other phone can't host, the roles swap. The setup goes over the shared router when there is one; Wi-Fi Direct
 * can also be set up over Bluetooth. Used by the speed test, the automatic switch, the manual route and QR pairing.
 *
 * Same rules as the PC: switch only if it saves real time against the router as it is now (a router figure older
 * than an hour gets a 2 s check); a saved figure under 20 MB/s, failed or older than 7 days is tried and measured
 * first. Wi-Fi Direct is preferred when within 15% of the hotspot (it keeps both phones on their Wi-Fi). Back to the
 * router 15 s after the last transfer, unless the route was picked by hand.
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

    private fun prefs() = Core.ctx.prefs()
    private fun load(key: String) = try { JSONObject(prefs().getString(key, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun routerKey(p: Peer) = "rt_${p.id}_${Beacon.wifiSsid().ifEmpty { "none" }}"

    fun saveRouter(p: Peer, mbps: Double) =
        prefs().edit().putString(routerKey(p), JSONObject().put("score", mbps).put("at", now()).toString()).apply()

    fun saveRoute(p: Peer, route: String, ok: Boolean, mbps: Double) {
        val all = load("rs_${p.id}")
        val prev = all.optJSONObject(route)
        all.put(route, JSONObject().put("ok", ok).put("score", mbps).put("at", now())
            .put("everOk", ok || prev?.optBoolean("everOk") == true)
            .put("lastOk", if (ok) mbps else prev?.optDouble("lastOk", 0.0) ?: 0.0))
        prefs().edit().putString("rs_${p.id}", all.toString()).apply()
    }

    fun saveDirect(p: Peer, ok: Boolean, mbps: Double) = saveRoute(p, "direct", ok, mbps)

    /** Every finished transfer is also a measurement of the route it used. */
    fun record(p: Peer, route: String, bytes: Long, ms: Long) {
        // Only big transfers count (short ones never reach full speed), averaged with what's saved.
        if (p.plat != "android" || bytes < (1L shl 30) || ms <= 0) return
        val mbps = bytes * 8.0 / ms / 1000.0
        if (route == "direct" || route == "hotspot") {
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

    // ---------------- Wi-Fi Direct up and down ----------------
    /** Asks the other phone to host a group (router link, else Bluetooth), joins it, points transfers at it. */
    fun activate(p: Peer): Boolean {
        busy()
        try {
            // One group per pair: if we're already linked by Wi-Fi Direct (either way) and it answers, use it.
            if (p.activeRoute == "direct") { if (Core.reachable(p)) return true; p.routeIp = null; p.activeRoute = null }
            if (p.activeRoute == "hotspot") deactivate(p, say = false)
            noRouterHold = !viaRouter(p)
            var creds: JSONObject? = null
            if (viaRouter(p)) {
                // One ask, 25 s: a phone that can host answers in a few seconds; otherwise swap roles straight away.
                val f = CompletableFuture<JSONObject>()
                Core.pending["p2p:" + p.id] = f
                Core.send(p, Proto.obj("t" to "p2p_create"))
                creds = try { f.get(25, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("p2p:" + p.id) }
            } else if (p.btNearby) {
                p.add(InfoEvent("Asking ${p.name} over Bluetooth to create a Wi-Fi Direct group…"))
                creds = Beacon.askPhoneGroup(p)
            } else throw IllegalStateException("not reachable (no shared Wi-Fi, not seen over Bluetooth)")
            if ((creds == null || creds.optString("t") != "p2p_ready") && viaRouter(p) && swapRoles(p)) return true
            if (creds == null) throw IllegalStateException("${p.name} did not create a group (no answer in 25 s)")
            if (creds.optString("t") != "p2p_ready") throw IllegalStateException(creds.optString("reason", "group creation failed"))
            p.add(InfoEvent("Joining ${creds.optString("ssid")} (both phones keep their Wi-Fi)…"))
            val gip = try { Routes.joinP2p(creds.getString("ssid"), creds.getString("pass")) }
            catch (e: Exception) {
                // Joining failed (some phones can't join a group made by certain others): try the other way round.
                if (viaRouter(p)) {
                    p.add(InfoEvent("Couldn't join (${e.message}); trying the other way round…"))
                    Core.send(p, Proto.obj("t" to "p2p_end"))
                    if (swapRoles(p)) return true
                }
                throw e
            }
            p.routeIp = gip; p.activeRoute = "direct"
            // Tell the host our Wi-Fi Direct address, so it sends to us that way too.
            Routes.p2pIp()?.let { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to it)) }
            val band = bandText(creds.optInt("freq"))
            if (band.isNotEmpty()) p.add(InfoEvent("Wi-Fi Direct group on $band"))
            if (p.control == null) {
                // No router link: the control connection goes over Wi-Fi Direct too.
                val real = if (creds.optString("id").isNotEmpty()) Core.peerFor(creds.optString("id")) else p
                if (real !== p) { real.routeIp = gip; real.activeRoute = "direct"; real.bt = p.bt; Beacon.redirect.value = p.id to real.id }
                real.lostAt = 0
                Core.dial(real, gip)
                Core.awaitControl(real, 10_000)
            }
            p.add(InfoEvent("Now on Wi-Fi Direct"))
            Core.publish()
            watch(p)
            return true
        } catch (e: Exception) {
            p.add(InfoEvent("Wi-Fi Direct failed: ${e.message ?: e}"))
            Routes.leaveP2p()
            p.routeIp = null; if (p.activeRoute == "direct") p.activeRoute = null
            return false
        }
    }

    /** The other phone couldn't host (or we couldn't join): we host, and ask it to join (over the router link). */
    private fun swapRoles(p: Peer): Boolean {
        p.add(InfoEvent("Trying Wi-Fi Direct the other way round (this phone hosts)…"))
        val f = CompletableFuture<JSONObject>()
        Routes.hostP2p { f.complete(it) }
        val mine = try { f.get(25, TimeUnit.SECONDS) } catch (_: Exception) { null }
        if (mine?.optString("t") != "p2p_ready") { p.add(InfoEvent("This phone couldn't host either (${mine?.optString("reason") ?: "no group"})")); return false }
        val r = CompletableFuture<JSONObject>()
        Core.pending["p2pjoin:" + p.id] = r
        Core.send(p, Proto.obj("t" to "p2p_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass")))
        val ans = try { r.get(40, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("p2pjoin:" + p.id) }
        val ip = ans?.optString("ip") ?: ""
        if (ip.isEmpty()) { p.add(InfoEvent("${p.name} couldn't join our group (${ans?.optString("reason") ?: "no answer"})")); Routes.removeP2p(); return false }
        Proto.learn(ip, "direct")
        p.routeIp = ip; p.activeRoute = "direct"; noRouterHold = false
        p.add(InfoEvent("Now on Wi-Fi Direct (this phone hosts)"))
        Core.publish(); watch(p)
        return true
    }

    /** The other phone asks us to join its group (role swap). Replies with our Wi-Fi Direct address. */
    fun onJoinRequest(p: Peer, j: JSONObject) {
        try {
            val gip = Routes.joinP2p(j.getString("ssid"), j.getString("pass"))
            p.routeIp = gip; p.activeRoute = "direct"
            Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to (Routes.p2pIp() ?: ""), "swap" to true))
        } catch (e: Exception) { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to "", "swap" to true, "reason" to (e.message ?: "join failed"))) }
    }

    /** A link made from a QR code (we already joined): use it and hold it like any other. */
    fun adopt(p: Peer, gip: String) {
        noRouterHold = !viaRouter(p)
        Proto.learn(gip, "direct")
        p.routeIp = gip; p.activeRoute = "direct"; busy(); watch(p)
    }

    // ---------------- phone hotspot up and down ----------------
    /** Asks the other phone to open its private hotspot (router link), joins it. Swaps roles if that fails. */
    fun activateHotspot(p: Peer): Boolean {
        busy()
        try {
            if (p.activeRoute == "hotspot") { if (Core.reachable(p)) return true; PhoneHotspot.end(p) }
            if (p.activeRoute == "direct") deactivate(p, say = false)
            if (!viaRouter(p)) throw IllegalStateException("setting up a phone hotspot needs both phones on the same Wi-Fi first")
            noRouterHold = false
            val f = CompletableFuture<JSONObject>()
            Core.pending["lohs:" + p.id] = f
            Core.send(p, Proto.obj("t" to "lohs_create"))
            val creds = try { f.get(25, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("lohs:" + p.id) }
            if (creds?.optString("t") == "lohs_ready") {
                p.add(InfoEvent("Joining ${p.name}'s hotspot ${creds.optString("ssid")}… (approve the prompt if Android asks)"))
                try {
                    PhoneHotspot.join(p, creds)
                    p.add(InfoEvent("Now on ${p.name}'s hotspot"))
                    Core.publish(); watch(p)
                    return true
                } catch (e: Exception) {
                    p.add(InfoEvent("Couldn't join ${p.name}'s hotspot (${e.message}); trying the other way round…"))
                    Core.send(p, Proto.obj("t" to "lohs_end"))
                }
            } else p.add(InfoEvent("${p.name} couldn't open a hotspot (${creds?.optString("reason") ?: "no answer"}); trying the other way round…"))
            // This phone hosts, the other one joins.
            val mf = CompletableFuture<JSONObject>()
            thread(isDaemon = true) { PhoneHotspot.host { mf.complete(it) } }
            val mine = try { mf.get(25, TimeUnit.SECONDS) } catch (_: Exception) { null }
            if (mine?.optString("t") != "lohs_ready") throw IllegalStateException("this phone couldn't open one either (${mine?.optString("reason") ?: "no answer"})")
            val r = CompletableFuture<JSONObject>()
            Core.pending["lohsjoin:" + p.id] = r
            Core.send(p, Proto.obj("t" to "lohs_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass"), "ip" to mine.optString("ip")))
            val ans = try { r.get(90, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("lohsjoin:" + p.id) }
            val ip = ans?.optString("ip") ?: ""
            if (ip.isEmpty()) { PhoneHotspot.stopHost(); throw IllegalStateException("${p.name} couldn't join this phone's hotspot (${ans?.optString("reason") ?: "no answer"})") }
            Proto.learn(ip, "hotspot")
            p.routeIp = ip; p.activeRoute = "hotspot"
            p.add(InfoEvent("Now on this phone's hotspot (${p.name} joined)"))
            Core.publish(); watch(p)
            return true
        } catch (e: Exception) {
            p.add(InfoEvent("Phone hotspot failed: ${e.message ?: e}"))
            PhoneHotspot.end(p, tell = false)
            return false
        }
    }

    fun deactivate(p: Peer, say: Boolean = true) {
        when (p.activeRoute) {
            "hotspot" -> {
                PhoneHotspot.end(p)
                if (say) p.add(InfoEvent("Phone hotspot closed; back on the router"))
            }
            "direct" -> {
                val sent = Core.send(p, Proto.obj("t" to "p2p_end"))
                if (Routes.joinedP2p) Routes.leaveP2p() else if (Routes.hosting) Routes.removeP2p()
                if (!sent && p.btNearby) thread(isDaemon = true) { Beacon.endPhoneGroup(p) }
                p.routeIp = null; p.activeRoute = null
                p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
                if (say) p.add(InfoEvent("Wi-Fi Direct closed; back on the router"))
            }
            else -> return
        }
        p.lostAt = 0
        Core.publish()
    }

    private fun watch(p: Peer) {
        if (watching) return
        watching = true
        thread(isDaemon = true, name = "route-watch") {
            try {
                while (p.activeRoute != null) {
                    Thread.sleep(1000)
                    if (p.manualRoute != null || Core.activeBulk.get() > 0 || p.queue.isNotEmpty()) { busy(); continue }
                    if (now() - lastBusy > if (noRouterHold) 300_000 else 15_000) { deactivate(p); break }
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
        if (p.manualRoute != null) { busy(); return p.activeRoute != null }
        if (p.activeRoute != null) { busy(); return true }
        if (!Core.ctx.prefs().getBoolean("auto_route", true) || bytes < (64L shl 20) || !viaRouter(p)) return false
        val rs = load("rs_${p.id}")
        // Candidates with what we know of them.
        data class Cand(val route: String, val score: Double, val trusted: Boolean)
        val cands = mutableListOf<Cand>()
        for (r in listOf("direct", "hotspot")) {
            if (r == "direct" && Build.VERSION.SDK_INT < 29) continue
            val d = rs.optJSONObject(r) ?: continue
            if (!d.optBoolean("everOk")) continue
            val good = d.optBoolean("ok") && d.optDouble("score") >= SLOW && now() - d.optLong("at") < FAST_FRESH
            val score = if (good) d.optDouble("score") else maxOf(d.optDouble("lastOk", 0.0), d.optDouble("score", 0.0))
            if (score > 0) cands += Cand(r, score, good)
        }
        if (cands.isEmpty()) return false
        val top = cands.maxOf { it.score }
        // Wi-Fi Direct keeps both phones on their Wi-Fi: take it when it's within 15% of the fastest.
        val pick = cands.firstOrNull { it.route == "direct" && it.score >= top * 0.85 } ?: cands.maxByOrNull { it.score }!!
        val router = routerNow(p)
        val routerSecs = if (router <= 0) Double.MAX_VALUE else bytes * 8.0 / (router * 1e6)
        val fastSecs = bytes * 8.0 / (pick.score * 1e6) + (COST[pick.route] ?: 12.0)
        if (fastSecs + 5 >= routerSecs) return false
        p.add(InfoEvent("Switching to ${label(pick.route)} for a faster transfer…"))
        if (!(if (pick.route == "direct") activate(p) else activateHotspot(p))) return false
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

    private fun label(r: String) = if (r == "hotspot") "the phone hotspot" else Proto.routeLabel(r)

    // ---------------- the route picked by hand ----------------
    fun setManual(p: Peer, route: String) {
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
                p.manualRoute = "router"; deactivate(p, say = false); p.add(InfoEvent("Route: Router (manual)"))
            }
            "direct", "hotspot" -> {
                if (route == "direct" && Build.VERSION.SDK_INT < 29) { p.add(InfoEvent("Wi-Fi Direct between phones needs Android 10 or newer")); return }
                val prev = p.manualRoute
                p.manualRoute = route
                if (if (route == "direct") activate(p) else activateHotspot(p)) p.add(InfoEvent("Route: ${Proto.routeLabel(route)} (manual)"))
                else { p.manualRoute = prev; p.add(InfoEvent("Could not switch to ${Proto.routeLabel(route)}; staying as it was")) }
            }
            else -> p.add(InfoEvent("Unknown route $route"))
        }
        Core.publish()
    }

    // ---------------- the speed test between two phones ----------------
    private fun entry(route: String, ok: Boolean, up: Double = 0.0, down: Double = 0.0, rtt: Double = -1.0, note: String = "", streams: Int = 0) =
        Proto.obj("route" to route, "ok" to ok, "up" to up, "down" to down, "rtt" to rtt, "note" to note, "streams" to streams)

    fun bandText(freq: Int): String = when {
        freq <= 0 -> ""
        freq >= 5925 -> "6 GHz, channel ${(freq - 5950) / 5}"
        freq >= 4900 -> "5 GHz, channel ${(freq - 5000) / 5}"
        else -> "2.4 GHz, channel ${if (freq == 2484) 14 else (freq - 2407) / 5}"
    }

    private fun linkText(o: JSONObject?): String {
        if (o == null || o.optInt("linkMbps") <= 0) return "not on Wi-Fi"
        return listOf(o.optString("band"), "${o.optInt("linkMbps")} Mbps link", o.optString("standard")).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** Measures one fast route that is up now, then closes it unless it was picked by hand or is the only link. */
    private fun testFast(p: Peer, route: String, deep: Boolean, noRouter: Boolean, routes: JSONArray) {
        val was = p.activeRoute == route
        val up = was || (if (route == "direct") activate(p) else activateHotspot(p))
        if (!up) { routes.put(entry(route, false, note = "could not set it up")); saveRoute(p, route, false, 0.0); return }
        val ip = p.ip!!
        val f = p.factory()
        val rtt = Speed.tcpRttMs(ip, f)
        val (u, d, n) = Speed.measure(ip, route, deep, Proto.routeLabel(route), f)
        val note = if (route == "hotspot") "a private Velox hotspot" else ""
        routes.put(entry(route, u > 0 || d > 0, u, d, rtt, note, n))
        saveRoute(p, route, u > 0 || d > 0, minOf(u, d))
        if (!was && !noRouter && p.manualRoute != route) deactivate(p, say = false)
    }

    /** Runs the test on this phone. [route]: "all", "router", "direct" or "hotspot". */
    fun runTest(p: Peer, route: String) {
        val deep = route != "all"
        val started = now()
        val routes = JSONArray()
        val noRouter = !viaRouter(p)
        // Both phones' Wi-Fi links: the usual reason the router route is slow.
        val mine = Platform.linkInfo()
        val theirs = if (p.control != null) Speed.peerLink(p) else null
        SpeedState.line("This phone: ${linkText(mine)}")
        SpeedState.line("${p.name}: ${linkText(theirs)}")
        if (route == "all" || route == "router") {
            SpeedState.line("Router…")
            val ip = p.ip
            if (!noRouter && p.activeRoute == null && ip != null) {
                val rtt = Speed.tcpRttMs(ip)
                val (u, d, n) = Speed.measure(ip, "router", deep, "Router")
                routes.put(entry("router", u > 0 || d > 0, u, d, rtt, Beacon.wifiSsid(), n))
                if (u > 0 || d > 0) saveRouter(p, minOf(u, d))
            } else routes.put(entry("router", false, note = "not on the same Wi-Fi network"))
        }
        if (route == "all" || route == "direct") {
            SpeedState.line("Wi-Fi Direct… (both phones keep their Wi-Fi)")
            if (Build.VERSION.SDK_INT < 29) routes.put(entry("direct", false, note = "needs Android 10 or newer on this phone"))
            else testFast(p, "direct", deep, noRouter, routes)
        }
        if (route == "all" || route == "hotspot") {
            SpeedState.line("Phone hotspot…")
            if (noRouter && p.activeRoute != "hotspot") routes.put(entry("hotspot", false, note = "needs both phones on the same Wi-Fi to set it up"))
            else testFast(p, "hotspot", deep, noRouter, routes)
        }
        var winner = ""; var best = 0.0
        val streams = JSONObject()
        for (i in 0 until routes.length()) {
            val o = routes.getJSONObject(i)
            if (!o.optBoolean("ok")) continue
            val sc = minOf(o.optDouble("up"), o.optDouble("down"))
            if (sc > best) { best = sc; winner = o.optString("route") }
            if (o.optInt("streams") > 0) { streams.put(o.optString("route"), o.optInt("streams")); Core.ctx.prefs().edit().putInt("best_streams_" + o.optString("route"), o.optInt("streams")).apply() }
        }
        val myLink = mine.optInt("linkMbps"); val theirLink = theirs?.optInt("linkMbps") ?: 0
        val verdict = when {
            winner.isEmpty() -> ""
            winner == "router" && myLink > 0 && theirLink > 0 && minOf(myLink, theirLink) < 400 ->
                "Best: Router at ${SpeedState.fmt(best / 8)} MB/s. Slowest link: ${if (theirLink <= myLink) p.name else "this phone"} (${minOf(myLink, theirLink)} Mbps)"
            else -> "Best: ${Proto.routeLabel(winner)} at ${SpeedState.fmt(best / 8)} MB/s"
        }
        val res = Proto.obj("t" to "race_result", "routes" to routes, "winner" to winner, "streams" to streams,
            "secs" to (now() - started) / 1000, "verdict" to verdict,
            "links" to JSONObject().put("mine", mine).put("theirs", theirs ?: JSONObject()))
        SpeedState.onRaceResult(p, res)
    }
}

/** The private Velox hotspot between two phones (Android's local-only hotspot: no internet shared, random name). */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
object PhoneHotspot {
    @Volatile private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile var hosting = false
    @Volatile private var joined: Routes.Joined? = null
    @Volatile private var joinedPeer: Peer? = null

    private fun v4s(): List<Pair<String, String>> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().mapNotNull { a -> a.hostAddress?.let { ni.name to it } } }
    } catch (_: Exception) { emptyList() }

    /** Host side: opens the hotspot and reports lohs_ready {ssid, pass, ip} or lohs_failed through [out]. */
    fun host(out: (JSONObject) -> Unit) {
        fun failed(why: String) = out(Proto.obj("t" to "lohs_failed", "reason" to why))
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        stopHost()
        // A phone can't host a Wi-Fi Direct group and a hotspot well at once.
        if (Routes.hosting) Routes.removeP2p()
        val before = v4s().map { it.second }.toSet()
        val f = CompletableFuture<WifiManager.LocalOnlyHotspotReservation>()
        val h = Handler(Looper.getMainLooper())
        h.post {
            try {
                wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) { if (!f.complete(r)) r.close() }
                    override fun onStopped() { onHostStopped() }
                    override fun onFailed(reason: Int) {
                        f.completeExceptionally(IllegalStateException(when (reason) {
                            1 -> "no free channel"; 3 -> "the phone's own hotspot or tethering is on"; 4 -> "hotspots are not allowed on this phone"
                            else -> "Android refused (code $reason)"
                        }))
                    }
                }, h)
            } catch (e: Exception) { f.completeExceptionally(e) }
        }
        val r = try { f.get(20, TimeUnit.SECONDS) } catch (e: Exception) { failed((e.cause ?: e).message ?: "could not start"); return }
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
        // The hotspot's own address: the new IPv4 address that appeared (not Wi-Fi Direct's).
        var ip: String? = null
        val end = now() + 8000
        while (now() < end && ip == null) {
            ip = v4s().firstOrNull { it.second !in before && !it.first.startsWith("p2p") }?.second
            if (ip == null) Thread.sleep(250)
        }
        if (ssid.isEmpty() || ip == null) { stopHost(); failed(if (ssid.isEmpty()) "no hotspot name from Android" else "hotspot started but has no address"); return }
        Proto.learn(ip, "hotspot")
        SpeedState.line("Phone hotspot $ssid open at $ip")
        out(Proto.obj("t" to "lohs_ready", "ssid" to ssid, "pass" to pass, "ip" to ip))
        // Safety: close it if nobody uses it for a minute (the other phone left or never came).
        val mine = r
        thread(isDaemon = true, name = "lohs-idle") {
            var idleSince = now()
            while (reservation === mine) {
                Thread.sleep(5000)
                if (Core.peers.value.any { it.activeRoute == "hotspot" } || Core.activeBulk.get() > 0) idleSince = now()
                else if (now() - idleSince > 150_000) { stopHost(); onHostStopped(); break }
            }
        }
    }

    fun stopHost() {
        val r = reservation; reservation = null
        hosting = false
        try { r?.close() } catch (_: Exception) {}
    }

    private fun onHostStopped() {
        hosting = false; reservation = null
        for (p in Core.peers.value) if (p.activeRoute == "hotspot" && joined == null) {
            p.routeIp = null; p.activeRoute = null
            if (p.manualRoute == "hotspot") p.add(InfoEvent("This phone's hotspot was closed by Android"))
        }
        Proto.forget("hotspot")
        Core.publish()
    }

    /** Joiner side: joins the other phone's hotspot and points transfers at it. Throws on failure. */
    fun join(p: Peer, creds: JSONObject) {
        val ssid = creds.getString("ssid"); val pass = creds.getString("pass"); val ip = creds.getString("ip")
        joined?.leave(); joined = null
        Proto.learn(ip, "hotspot")
        val jn = try { Routes.joinWifi(ssid, pass, pc = false) } catch (e: Exception) { Thread.sleep(1500); Routes.joinWifi(ssid, pass, pc = false) }
        joined = jn; joinedPeer = p
        p.routeFactory = jn.factory; p.routeIp = ip; p.activeRoute = "hotspot"
        // Our address on the hotspot, so the host sends to us that way too.
        val cm = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val my = jn.network?.let { n -> cm.getLinkProperties(n)?.linkAddresses?.map { it.address }?.filterIsInstance<java.net.Inet4Address>()?.firstOrNull()?.hostAddress }
            ?: v4s().map { it.second }.firstOrNull { Proto.net(it) == Proto.net(ip) }
        if (!Core.reachable(p)) { leaveJoined(p); throw IllegalStateException("joined, but ${p.name} doesn't answer on the hotspot") }
        Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to (my ?: "")))
    }

    /** The other phone asks us to join its hotspot (role swap). */
    fun onJoinRequest(p: Peer, j: JSONObject) {
        try {
            join(p, j)
        } catch (e: Exception) {
            Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to "", "reason" to (e.message ?: "join failed")))
        }
    }

    /** Host side: the other phone joined our hotspot; send to it that way too. */
    fun onJoined(p: Peer, j: JSONObject) {
        val ip = j.optString("ip")
        if (Core.pending["lohsjoin:" + p.id]?.complete(j) == true) return
        if (ip.isNotEmpty()) { Proto.learn(ip, "hotspot"); p.routeIp = ip; p.activeRoute = "hotspot"; Core.publish() }
    }

    private fun leaveJoined(p: Peer) {
        joined?.leave(); joined = null; joinedPeer = null
        p.routeFactory = null
    }

    /** Closes the hotspot link with [p] (either role). */
    fun end(p: Peer, tell: Boolean = true) {
        if (tell) Core.send(p, Proto.obj("t" to "lohs_end"))
        if (joined != null) leaveJoined(p)
        if (hosting) stopHost()
        if (p.activeRoute == "hotspot") { p.routeIp = null; p.activeRoute = null }
        p.control?.let { if (Proto.routeOf(it.remoteIp) == "hotspot") it.close() }
        Proto.forget("hotspot")
    }

    /** The other phone closed it. */
    fun onEnd(p: Peer) = end(p, tell = false)

    /** Android dropped the joined network. */
    fun lost() {
        val p = joinedPeer ?: return
        if (p.activeRoute == "hotspot") { p.routeIp = null; p.activeRoute = null; p.add(InfoEvent("The phone hotspot link ended")); Core.publish() }
        joined = null; joinedPeer = null; p.routeFactory = null
    }
}
