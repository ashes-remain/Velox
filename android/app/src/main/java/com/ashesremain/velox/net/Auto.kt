package com.ashesremain.velox.net

import org.json.JSONObject

/**
 * Auto (v0.2.4), the whole of it in four steps:
 *  1. Start now: on the link that's open with this device, else on the router.
 *  2. The fastest route is known? Take it right away. Not known? Give this one 5 seconds and look.
 *  3. It costs nobody anything → do it. It costs somebody the internet → ask.
 *  4. Anything goes wrong → back to the router, and the file goes on.
 * Everything below only fills in numbers, and they all stand here (the PC has the same ones in Auto.cs).
 */
object Auto {
    /** How long a route may show what it can do, and up to 2 s more while it's still speeding up. */
    const val LOOK_MS = 5_000L
    const val MORE_MS = 2_000L
    /** Mbit/s. Under 30 MB/s on the router: a direct link is faster, known or not. From 50 MB/s on only big savings count. */
    const val SLOW = 240.0
    const val FINE = 400.0
    /** Seconds the whole file has to save, setup included: by itself, or as an offer (which also needs 30 s on the router). */
    const val SAVE_FREE = 5.0
    const val SAVE_FREE_FINE = 120.0
    const val SAVE_ASK_FINE = 300.0
    const val ASK_MIN_S = 30.0
    /** Less than 15 % apart is the same. */
    const val EQUAL = 1.15
    /** The fast link has this long before the router starts carrying the file. */
    const val READY_MS = 5_000L
    /** Without a history, a test is offered first from here on (binary GB). */
    const val TEST_FIRST = 15L shl 30
    private const val DAY = 86_400_000L

    // ---------------- the rule itself (no phone needed: tested on its own) ----------------
    /**
     * [v]: the router's speed, [m]: the other route's (0: nobody knows), both Mbit/s; [left] bytes; [cost]: somebody loses
     * the internet or has to tap; [setupS]: how long the link takes. "go", "ask" or "stay".
     */
    fun decide(v: Double, left: Long, m: Double, cost: Boolean, setupS: Double): String {
        if (v <= 0 || left <= 0) return "stay"
        val onRouter = left * 8.0 / (v * 1e6)
        // Under 30 MB/s a direct link is tried without knowing: it never does less than that unless something is broken.
        val other = if (m > 0) m else if (v < SLOW) SLOW else return "stay"
        if (other < v * EQUAL) return "stay"
        val saves = onRouter - (left * 8.0 / (other * 1e6) + setupS)
        return if (v < FINE) {
            if (saves < SAVE_FREE) "stay" else if (!cost) "go" else if (onRouter >= ASK_MIN_S) "ask" else "stay"
        } else if (!cost) (if (saves >= SAVE_FREE_FINE) "go" else "stay") else if (saves >= SAVE_ASK_FINE) "ask" else "stay"
    }
    fun saves(v: Double, left: Long, m: Double, setupS: Double) = if (v <= 0 || m <= 0) 0.0 else left * 8.0 / (v * 1e6) - left * 8.0 / (m * 1e6) - setupS

    // ---------------- what's known, and only here: this network, this channel ----------------
    @Volatile private var last = ""
    /** The router's name and channel. While this phone is on a hotspot of Velox's: the one it came from. */
    fun place(): String {
        if (Home.onRouter()) { val f = Routes.routerFreq(); if (f > 0) last = "${Beacon.wifiSsid()}|${PhoneSwitch.chan(f)}" }
        return last.ifEmpty { "none" }
    }
    private fun prefs() = Core.ctx.prefs()
    private fun load(k: String) = try { JSONObject(prefs().getString(k, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun key(p: Peer) = "auh_${p.id}"
    private fun slot(route: String, out: Boolean) = "${place()}|$route|${if (out) "out" else "in"}"

    /** A result: [out] this phone → the other. A test, or a file from 1 GB on, replaces what was there; a smaller file mixes in. */
    fun note(p: Peer, route: String, out: Boolean, mbps: Double, bytes: Long = Long.MAX_VALUE) {
        if (mbps <= 0 || bytes < (200L shl 20)) return
        val h = load(key(p)); val s = slot(route, out)
        val old = h.optJSONObject(s)?.takeIf { now() - it.optLong("at") < 7 * DAY }?.optDouble("m", 0.0) ?: 0.0
        val m = if (bytes >= (1L shl 30) || old <= 0) mbps else (old + mbps) / 2
        h.put(s, JSONObject().put("m", m).put("at", now()))
        prefs().edit().putString(key(p), h.toString()).apply()
        // This phone's own best per partner: what it can do with somebody it never met.
        if (route != "router") {
            val b = load("aub"); val k = "$route|${if (out) "out" else "in"}"; val by = b.optJSONObject(k) ?: JSONObject()
            by.put(p.id.take(8), m); b.put(k, by); prefs().edit().putString("aub", b.toString()).apply()
        }
    }

    /** What [route] did between these two, here, in this direction; 0: not known (yet). A router result is good for an hour, the others for 7 days. */
    fun know(p: Peer, route: String, out: Boolean): Double {
        val o = load(key(p)).optJSONObject(slot(route, out)) ?: return 0.0
        return if (now() - o.optLong("at") < (if (route == "router") 3_600_000L else 7 * DAY)) o.optDouble("m", 0.0) else 0.0
    }
    /** A test's results, turned so that "out" is this phone → the other. Two rounds far apart: the lower one counts. */
    fun learn(p: Peer, data: JSONObject?) {
        val a = data?.optJSONArray("routes") ?: return
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (!o.optBoolean("ok")) continue
            for (out in listOf(true, false)) { val k = if (out) "out" else "in"; note(p, o.optString("route"), out, o.optDouble("low_$k", 0.0).takeIf { it > 0 } ?: o.optDouble(k, 0.0)) }
        }
        prefs().edit().putBoolean("tested_${p.id}", true).apply()
    }
    /** Who wins a test: the route Auto takes, whether others are as good, and the words when it isn't one clear winner. */
    class Verdict(val winner: String, val same: Boolean, val line: String)
    /**
     * Each way by itself, never an average of both. Within 15 % it's the same, and then the one that costs least counts:
     * the router (nothing to set up), then Wi-Fi Direct; with a PC that isn't on a cable its hotspot first (nobody offline).
     */
    fun verdict(p: Peer, routes: org.json.JSONArray, outKey: String = "out", inKey: String = "in"): Verdict {
        val rs = (0 until routes.length()).mapNotNull { routes.optJSONObject(it) }.filter { it.optBoolean("ok") }
        if (rs.isEmpty()) return Verdict("", false, "")
        val order = if (p.plat == "windows" && !p.cable) listOf("router", "hotspot", "direct") else listOf("router", "direct", "hotspot")
        fun near(k: String): List<String> { val top = rs.maxOf { it.optDouble(k, 0.0) }; return rs.filter { it.optDouble(k, 0.0) * EQUAL > top }.map { it.optString("route") }.sortedBy { order.indexOf(it) } }
        val o = near(outKey); val i = near(inKey)
        if (rs.size == 1 || o.isEmpty() || i.isEmpty()) return Verdict(rs[0].optString("route"), false, "")
        val both = o.filter { it in i }
        val label = { r: String -> Proto.routeLabel(r) }
        if (both.isNotEmpty()) {
            val same = both.filter { it != both[0] }
            return Verdict(both[0], same.isNotEmpty(), if (same.isEmpty()) "" else "${both.joinToString(" and ") { label(it) }}: about the same. Auto takes ${label(both[0])}")
        }
        return Verdict(o[0], true, "${Core.myName} → ${p.name}: ${label(o[0])} · ${p.name} → ${Core.myName}: ${label(i[0])}")
    }

    /** These two went through a speed test at some point. */
    fun tested(p: Peer) = prefs().getBoolean("tested_${p.id}", false)

    fun forget(p: Peer) = prefs().edit().remove(key(p)).remove("always_${p.id}").remove("tested_${p.id}").remove("autotest_${p.id}").apply()

    /** Told to the other device in the hello: this phone's best per route and direction, with how many partners, and its fastest link. */
    fun card(): JSONObject {
        val b = load("aub"); val out = JSONObject()
        for (k in b.keys()) { val by = b.optJSONObject(k) ?: continue; val v = by.keys().asSequence().map { by.optDouble(it, 0.0) }.toList(); if (v.isNotEmpty()) out.put(k, JSONObject().put("m", v.max()).put("n", v.size)) }
        return JSONObject().put("best", out).put("link", maxLink())
    }
    /** The fastest link this phone's Wi-Fi can do (not its link to the router, which is often far lower). */
    private fun maxLink(): Int = try {
        val wm = Core.ctx.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val top = if (android.os.Build.VERSION.SDK_INT >= 30) @Suppress("DEPRECATION") (wm.connectionInfo?.maxSupportedTxLinkSpeedMbps ?: 0) else 0
        if (top > 0) top else if (wm.is5GHzBandSupported) 866 else 144
    } catch (_: Throwable) { 866 }

    /** One side's part of a guess: its best with others, a limit only from two partners on; else about 60 % of its fastest link. */
    private fun side(c: JSONObject?, k: String): Double {
        if (c == null) return 0.0
        val b = c.optJSONObject("best")?.optJSONObject(k); val m = b?.optDouble("m", 0.0) ?: 0.0
        return if ((b?.optInt("n") ?: 0) >= 2) m else maxOf(m, c.optInt("link") * 0.6)
    }
    /** Never measured here: the lower of what the two can do. */
    fun guess(p: Peer, route: String, out: Boolean): Double {
        val a = side(card(), "$route|${if (out) "out" else "in"}"); val b = side(p.auto, "$route|${if (out) "in" else "out"}")
        return if (a > 0 && b > 0) minOf(a, b) else 0.0
    }

    // ---------------- which route ----------------
    class Way(val route: String, val mbps: Double, val known: Boolean, val cost: Boolean, val setupS: Double)

    fun always(p: Peer) = prefs().getBoolean("always_${p.id}", false)
    /** "Always": this PC may go offline for a file without being asked (until "Clear preferences"). */
    fun setAlways(p: Peer, on: Boolean, tell: Boolean = true) { prefs().edit().putBoolean("always_${p.id}", on).apply(); if (tell) Core.send(p, Proto.obj("t" to "always", "on" to on)) }

    /** The other way than the router for a file, or null. [skip]: a route that has just shown it's no good. */
    fun way(p: Peer, out: Boolean, skip: String = ""): Way? {
        val pc = p.plat == "windows"
        val dOk = skip != "direct" && android.os.Build.VERSION.SDK_INT >= 29 && !Mover.failedLately(p, "direct") && !Mover.slowerHere(p, "direct")
        val hOk = skip != "hotspot" && !Mover.failedLately(p, "hotspot") && !Mover.slowerHere(p, "hotspot")
        val d = if (dOk) know(p, "direct", out) else 0.0
        val h = if (hOk) know(p, "hotspot", out) else 0.0
        val dg = if (dOk && d <= 0) guess(p, "direct", out) else d
        val offline = pc && !p.cable                       // Wi-Fi Direct takes this PC off its Wi-Fi
        val route = when {
            !dOk && h <= 0 -> return null
            !dOk -> "hotspot"
            h <= 0 -> "direct"
            offline -> if (dg > h * EQUAL) "direct" else "hotspot"      // about the same: the one where nobody goes offline
            else -> if (h > dg * EQUAL && dg > 0) "hotspot" else "direct"
        }
        val m = if (route == "hotspot") h else dg
        val cost = if (route == "direct") offline && !always(p) else !Mover.quietHotspot(p) || !pc      // a phone that joins a hotspot as Wi-Fi leaves its router
        return Way(route, m, if (route == "hotspot") h > 0 else d > 0, cost, if (pc) 8.0 else 5.0)
    }

    fun mb(x: Double) = SpeedState.fmt(x / 8)
    fun time(s: Double) = if (s < 60) "${Math.round(s).coerceAtLeast(1)} s" else SpeedState.dur((s * 1000).toLong())
}

/**
 * A question on a file's own card (v0.2.4): silent, on both devices, and the file goes on whether it's answered or not.
 * Whoever answers first decides for both.
 */
class CardOffer(val id: String, val text: String, val options: List<Pair<String, String>>, val remote: Boolean) {
    /** What was tapped; "" when the question went away by itself. */
    val answer = java.util.concurrent.CompletableFuture<String>()
}
