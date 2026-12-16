package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Phone ↔ phone Wi-Fi Direct: the other phone hosts a group, this phone joins it as a client. Both phones stay on
 * their normal Wi-Fi (and internet). The setup goes over the shared router when there is one, otherwise Bluetooth.
 * Used by the speed test, the automatic switch, the manual route and QR pairing.
 *
 * Same rules as the PC: switch only if it saves real time against the router as it is now (a router figure older
 * than an hour gets a 2 s check); a Wi-Fi Direct figure under 20 MB/s, failed or older than 7 days is tried and
 * measured first. Back to the router 15 s after the last transfer, unless the route was picked by hand.
 */
object PhoneSwitch {
    private const val SLOW = 160.0                 // Mbit/s = 20 MB/s
    private const val ROUTER_FRESH = 3_600_000L
    private const val DIRECT_FRESH = 7L * 86_400_000L
    private const val SWITCH_COST = 12.0           // seconds to set the group up
    @Volatile private var lastBusy = 0L
    @Volatile private var watching = false
    /** Set up with no shared router (Bluetooth or QR): nothing to go back to, so it's held 5 minutes when idle. */
    @Volatile private var noRouterHold = false

    private fun prefs() = Core.ctx.prefs()
    private fun load(key: String) = try { JSONObject(prefs().getString(key, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun routerKey(p: Peer) = "rt_${p.id}_${Beacon.wifiSsid().ifEmpty { "none" }}"

    fun saveRouter(p: Peer, mbps: Double) =
        prefs().edit().putString(routerKey(p), JSONObject().put("score", mbps).put("at", now()).toString()).apply()

    fun saveDirect(p: Peer, ok: Boolean, mbps: Double) {
        val all = load("rs_${p.id}")
        val prev = all.optJSONObject("direct")
        all.put("direct", JSONObject().put("ok", ok).put("score", mbps).put("at", now())
            .put("everOk", ok || prev?.optBoolean("everOk") == true)
            .put("lastOk", if (ok) mbps else prev?.optDouble("lastOk", 0.0) ?: 0.0))
        prefs().edit().putString("rs_${p.id}", all.toString()).apply()
    }

    /** Every finished transfer is also a measurement of the route it used. */
    fun record(p: Peer, route: String, bytes: Long, ms: Long) {
        // Only big transfers count (short ones never reach full speed), averaged with what's saved.
        if (p.plat != "android" || bytes < (1L shl 30) || ms <= 0) return
        val mbps = bytes * 8.0 / ms / 1000.0
        if (route == "direct") {
            val old = load("rs_${p.id}").optJSONObject("direct")
            val v = if (old != null && old.optBoolean("ok") && old.optDouble("score") > 0) (old.optDouble("score") + mbps) / 2 else mbps
            saveDirect(p, true, v)
        } else if (route == "router" || route.isEmpty()) {
            val old = load(routerKey(p))
            saveRouter(p, if (old.has("score") && now() - old.optLong("at") < ROUTER_FRESH) (old.optDouble("score") + mbps) / 2 else mbps)
        }
    }

    /** Saved figures for the speed screen: route to (Mbit/s, ok, when). */
    fun summary(p: Peer): Map<String, Triple<Double, Boolean, Long>> {
        val m = LinkedHashMap<String, Triple<Double, Boolean, Long>>()
        load("rs_${p.id}").optJSONObject("direct")?.let { m["direct"] = Triple(it.optDouble("score"), it.optBoolean("ok"), it.optLong("at")) }
        load(routerKey(p)).takeIf { it.has("score") }?.let { m["router"] = Triple(it.optDouble("score"), true, it.optLong("at")) }
        return m
    }

    fun busy() { lastBusy = now() }

    private fun viaRouter(p: Peer) = p.control != null && Proto.routeOf(p.control?.remoteIp) == "router"

    // ---------------- setting the link up and down ----------------
    /** Asks the other phone to host a group (router link, else Bluetooth), joins it, points transfers at it. */
    fun activate(p: Peer): Boolean {
        busy()
        try {
            // One group per pair: if we're already linked by Wi-Fi Direct (either way) and it answers, use it.
            if (p.activeRoute == "direct") { if (Core.reachable(p)) return true; p.routeIp = null; p.activeRoute = null }
            noRouterHold = !viaRouter(p)
            var creds: JSONObject? = null
            if (viaRouter(p)) {
                for (attempt in 0..1) {
                    if (attempt > 0) { p.add(InfoEvent("No group yet; asking once more…")); Thread.sleep(3000) }
                    val f = CompletableFuture<JSONObject>()
                    Core.pending["p2p:" + p.id] = f
                    Core.send(p, Proto.obj("t" to "p2p_create"))
                    creds = try { f.get(45, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("p2p:" + p.id) }
                    if (creds?.optString("t") == "p2p_ready") break
                }
            } else if (p.btNearby) {
                p.add(InfoEvent("Asking ${p.name} over Bluetooth to create a Wi-Fi Direct group…"))
                creds = Beacon.askPhoneGroup(p)
            } else throw IllegalStateException("not reachable (no shared Wi-Fi, not seen over Bluetooth)")
            if ((creds == null || creds.optString("t") != "p2p_ready") && viaRouter(p) && swapRoles(p)) return true
            if (creds == null) throw IllegalStateException("${p.name} did not create a group (no answer in 45 s, tried twice)")
            if (creds.optString("t") != "p2p_ready") throw IllegalStateException(creds.optString("reason", "group creation failed"))
            p.add(InfoEvent("Joining ${creds.optString("ssid")} (both phones keep their Wi-Fi)…"))
            val gip = Routes.joinP2p(creds.getString("ssid"), creds.getString("pass"))
            p.routeIp = gip; p.activeRoute = "direct"
            // Tell the host our Wi-Fi Direct address, so it sends to us that way too.
            Routes.p2pIp()?.let { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to it)) }
            val band = creds.optInt("freq").let { if (it >= 4900) "5 GHz" else if (it > 0) "2.4 GHz" else "" }
            if (band.isNotEmpty()) p.add(InfoEvent("Wi-Fi Direct group on $band (${creds.optInt("freq")} MHz)"))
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

    /** The other phone couldn't host: we host, and ask it to join (over the router link). */
    private fun swapRoles(p: Peer): Boolean {
        p.add(InfoEvent("${p.name} couldn't host Wi-Fi Direct; trying the other way round (this phone hosts)…"))
        val f = CompletableFuture<JSONObject>()
        Routes.hostP2p { f.complete(it) }
        val mine = try { f.get(45, TimeUnit.SECONDS) } catch (_: Exception) { null }
        if (mine?.optString("t") != "p2p_ready") { p.add(InfoEvent("This phone couldn't host either (${mine?.optString("reason") ?: "no group"})")); return false }
        val r = CompletableFuture<JSONObject>()
        Core.pending["p2pjoin:" + p.id] = r
        Core.send(p, Proto.obj("t" to "p2p_join", "ssid" to mine.optString("ssid"), "pass" to mine.optString("pass")))
        val ans = try { r.get(60, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("p2pjoin:" + p.id) }
        val ip = ans?.optString("ip") ?: ""
        if (ip.isEmpty()) { p.add(InfoEvent("${p.name} couldn't join our group (${ans?.optString("reason") ?: "no answer"})")); Routes.removeP2p(); return false }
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
        p.routeIp = gip; p.activeRoute = "direct"; busy(); watch(p)
    }

    fun deactivate(p: Peer, say: Boolean = true) {
        if (p.activeRoute != "direct") return
        val sent = Core.send(p, Proto.obj("t" to "p2p_end"))
        if (Routes.joinedP2p) Routes.leaveP2p() else if (Routes.hosting) Routes.removeP2p()
        if (!sent && p.btNearby) thread(isDaemon = true) { Beacon.endPhoneGroup(p) }
        p.routeIp = null; p.activeRoute = null
        p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
        p.lostAt = 0
        if (say) p.add(InfoEvent("Wi-Fi Direct closed; back on the router"))
        Core.publish()
    }

    private fun watch(p: Peer) {
        if (watching) return
        watching = true
        thread(isDaemon = true, name = "p2p-watch") {
            try {
                while (p.activeRoute == "direct") {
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

    /** Before this phone sends a job to another phone (after duplicates are known). True if on Wi-Fi Direct now. */
    fun prepare(p: Peer, bytes: Long): Boolean {
        if (p.plat != "android") return false
        if (p.manualRoute != null) { busy(); return p.activeRoute == "direct" }
        if (p.activeRoute == "direct") { busy(); return true }
        if (!Core.ctx.prefs().getBoolean("auto_route", true) || bytes < (64L shl 20) || !viaRouter(p)) return false
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val d = load("rs_${p.id}").optJSONObject("direct") ?: return false
        if (!d.optBoolean("everOk")) return false
        val good = d.optBoolean("ok") && d.optDouble("score") >= SLOW && now() - d.optLong("at") < DIRECT_FRESH
        val score = if (good) d.optDouble("score") else maxOf(d.optDouble("lastOk", 0.0), d.optDouble("score", 0.0))
        if (score <= 0) return false
        val router = routerNow(p)
        val routerSecs = if (router <= 0) Double.MAX_VALUE else bytes * 8.0 / (router * 1e6)
        val directSecs = bytes * 8.0 / (score * 1e6) + SWITCH_COST
        if (directSecs + 5 >= routerSecs) return false
        p.add(InfoEvent("Switching to Wi-Fi Direct for a faster transfer (both phones keep their Wi-Fi)…"))
        if (!activate(p)) return false
        if (!good) {
            val v = p.ip?.let { Speed.upload(it, 2, 4) } ?: 0.0
            saveDirect(p, v > 0, v)
            if (v < SLOW || v < router * 1.3) {
                p.add(InfoEvent("Wi-Fi Direct is only ${SpeedState.fmt(v / 8)} MB/s here; going back to the router"))
                deactivate(p, say = false)
                return false
            }
        }
        return true
    }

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
            "direct" -> {
                if (android.os.Build.VERSION.SDK_INT < 29) { p.add(InfoEvent("Wi-Fi Direct between phones needs Android 10 or newer")); return }
                val prev = p.manualRoute
                p.manualRoute = "direct"
                if (activate(p)) p.add(InfoEvent("Route: Wi-Fi Direct (manual)"))
                else { p.manualRoute = prev; p.add(InfoEvent("Could not switch to Wi-Fi Direct; staying as it was")) }
            }
            else -> p.add(InfoEvent("${Proto.routeLabel(route)} between two phones isn't available"))
        }
        Core.publish()
    }

    // ---------------- the speed test between two phones ----------------
    private fun measure(ip: String, deep: Boolean, label: String): Triple<Double, Double, Int> {
        var best = -1.0; var up = 0.0; var down = 0.0; var bestN = 4
        val secs = if (deep) 3 else 1
        for (n in if (deep) listOf(1, 2, 4, 8) else listOf(2, 4, 8)) {
            val u = Speed.upload(ip, secs, n); val d = Speed.download(ip, secs, n)
            SpeedState.line("$label · $n stream${if (n > 1) "s" else ""}: up ${SpeedState.fmt(u)} / down ${SpeedState.fmt(d)} Mbps")
            if (minOf(u, d) > best) { best = minOf(u, d); up = u; down = d; bestN = n }
        }
        if (!deep && best > 0) {
            val u = Speed.upload(ip, 2, bestN); val d = Speed.download(ip, 2, bestN)
            if (minOf(u, d) > 0) { up = maxOf(up, u); down = maxOf(down, d) }
        }
        return Triple(up, down, bestN)
    }

    private fun entry(route: String, ok: Boolean, up: Double = 0.0, down: Double = 0.0, rtt: Double = -1.0, note: String = "", streams: Int = 0) =
        Proto.obj("route" to route, "ok" to ok, "up" to up, "down" to down, "rtt" to rtt, "note" to note, "streams" to streams)

    /** Runs the test on this phone. [route]: "all", "router" or "direct". */
    fun runTest(p: Peer, route: String) {
        val deep = route != "all"
        val started = now()
        val routes = JSONArray()
        val noRouter = !viaRouter(p)
        if (route == "all" || route == "router") {
            SpeedState.line("Router…")
            val ip = p.ip
            if (!noRouter && p.activeRoute == null && ip != null) {
                val rtt = Speed.tcpRttMs(ip)
                val (u, d, n) = measure(ip, deep, "Router")
                routes.put(entry("router", u > 0 || d > 0, u, d, rtt, Beacon.wifiSsid(), n))
                if (u > 0 || d > 0) saveRouter(p, minOf(u, d))
            } else routes.put(entry("router", false, note = "not on the same Wi-Fi network"))
        }
        if (route == "all" || route == "direct") {
            SpeedState.line("Wi-Fi Direct… (both phones keep their Wi-Fi)")
            if (android.os.Build.VERSION.SDK_INT < 29) routes.put(entry("direct", false, note = "needs Android 10 or newer on this phone"))
            else {
                val was = p.activeRoute == "direct"
                if (was || activate(p)) {
                    val ip = p.ip!!
                    val rtt = Speed.tcpRttMs(ip)
                    val (u, d, n) = measure(ip, deep, "Wi-Fi Direct")
                    routes.put(entry("direct", u > 0 || d > 0, u, d, rtt, "", n))
                    saveDirect(p, u > 0 || d > 0, minOf(u, d))
                    // With no shared router the link stays (it's the only one); otherwise close it unless picked by hand.
                    if (!was && !noRouter && p.manualRoute != "direct") deactivate(p, say = false)
                } else {
                    routes.put(entry("direct", false, note = "could not set it up"))
                    saveDirect(p, false, 0.0)
                }
            }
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
        val res = Proto.obj("t" to "race_result", "routes" to routes, "winner" to winner, "streams" to streams,
            "secs" to (now() - started) / 1000, "verdict" to if (winner.isNotEmpty()) "Best: ${Proto.routeLabel(winner)} at ${SpeedState.fmt(best / 8)} MB/s" else "")
        SpeedState.onRaceResult(p, res)
    }
}
