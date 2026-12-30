package com.ashesremain.velox.net

import org.json.JSONObject

/**
 * Auto, the whole of it:
 *  1. The file starts now: on the link that's open with this device, else on the router. Nothing it does later holds it up.
 *  2. Phone to phone, a big file: Wi-Fi Direct is set up in the same moment, without measuring anything first (v0.2.5).
 *     Otherwise the router shows what it can do, 5 seconds, unless that's known.
 *  3. What costs nobody anything is done. What costs somebody the internet is a question on top, and only when it's worth it.
 *  4. Anything goes wrong → the file goes on where it was.
 * Everything below only fills in numbers, and they all stand here (the PC has the same ones in Auto.cs).
 */
object Auto {
    /** How long a route may show what it can do, and up to 5 s more until two looks in a row say about the same (v0.2.5.3). */
    const val LOOK_MS = 5_000L
    const val MORE_MS = 5_000L
    /** Two looks this close are the same. */
    const val CLOSE = 1.1
    /** One look can be a burst (27 Dec: 20 MB/s read, 14.6 done): the lower of two that agree, or null: look again. */
    fun settled(looks: List<Double>): Double? { if (looks.size < 2) return null; val (a, b) = looks.takeLast(2); return if (minOf(a, b) > 0 && maxOf(a, b) <= minOf(a, b) * CLOSE) minOf(a, b) else null }
    /** Mbit/s. Under 30 MB/s on the router: a direct link is faster, known or not. From 50 MB/s on only big savings count. */
    const val SLOW = 240.0
    const val FINE = 400.0
    /** Seconds the whole file has to save, setup included: on a slow route, and on one that does 50 MB/s or more already. */
    const val SAVE_FREE = 5.0
    const val SAVE_FREE_FINE = 120.0
    /** A way that costs somebody the internet, or a tap, is only worth a question from here on (v0.2.5.2): this many seconds, and a quarter of the time. */
    const val SAVE_ASK = 30.0
    /** With a PC, Wi-Fi Direct (the PC goes offline) is only offered next to a hotspot (nobody does) when it's about twice as fast. */
    const val TWICE = 1.9
    /** Leaving two channels for one, and leaving a slow link: only for files that still need this long. */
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
        // Under 30 MB/s a direct link is tried without knowing: it never does less than that unless something is broken.
        val other = if (m > 0) m else if (v < SLOW) SLOW else return "stay"
        if (other < v * EQUAL) return "stay"
        val s = saves(v, left, other, setupS)
        if (s < (if (v < FINE) SAVE_FREE else SAVE_FREE_FINE)) return "stay"
        return if (!cost) "go" else if (s >= SAVE_ASK && s >= secs(left, v) / 4) "ask" else "stay"
    }
    private fun secs(left: Long, v: Double) = left * 8.0 / (v * 1e6)
    /** [c] costs somebody something, [w] doesn't: is [c] so much faster that it's the one to offer? */
    fun clearly(left: Long, c: Way, w: Way): Boolean { val tw = secs(left, w.mbps) + w.setupS; val tc = secs(left, c.mbps) + c.setupS; return c.mbps > 0 && (w.mbps <= 0 || tw - tc >= SAVE_ASK && tc <= tw * 0.75) }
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

    /** How much a result counts (v0.2.5.3): a first look only where nothing is known; a short file half; a test, or a file with 10 s at full speed, all of it. */
    enum class Say { GAP, HALF, ALL }
    /** On the router's channel, or beside it (then the radio jumps between two): two speeds, kept apart (v0.2.5.3). */
    private fun side(route: String, freq: Int): String {
        val ch = place().substringAfterLast('|').toIntOrNull() ?: return ""
        return if (route == "router" || freq <= 0) "" else if (PhoneSwitch.chan(freq) == ch) "~same" else "~hop"
    }
    /** A result: [out] this phone → the other, [freq] the link's channel (0: not known). */
    fun note(p: Peer, route: String, out: Boolean, mbps: Double, say: Say = Say.ALL, freq: Int = 0) {
        if (mbps <= 0 || route == Wfd.KEY || place() == "none") return      // Auto knows nothing about the real one with a PC
        if (route != "router") Bad.works(p, route)
        if (say == Say.GAP && know(p, route, out) > 0) return
        val h = load(key(p)); val s = slot(route + side(route, freq), out)
        val old = h.optJSONObject(s)?.takeIf { now() - it.optLong("at") < 7 * DAY }?.optDouble("m", 0.0) ?: 0.0
        val m = if (say != Say.HALF || old <= 0) mbps else (old + mbps) / 2
        h.put(s, JSONObject().put("m", m).put("at", now()))
        prefs().edit().putString(key(p), h.toString()).apply()
        // This phone's own best per partner: what it can do with somebody it never met.
        if (route != "router") {
            val b = load("aub"); val k = "$route|${if (out) "out" else "in"}"; val by = b.optJSONObject(k) ?: JSONObject()
            by.put(p.id.take(8), m); b.put(k, by); prefs().edit().putString("aub", b.toString()).apply()
        }
    }

    /**
     * What a real file got between these two when a storage held it back (v0.2.5.5). It says nothing about the route, only "at least", so it's
     * kept apart from the routes' speeds: routes are compared by what they carry, the time left is worked out with what a file gets.
     */
    fun noteStorage(p: Peer, out: Boolean, mbps: Double, bytes: Long, from: String) {
        if (mbps <= 0) return
        val h = load("aud_${p.id}"); h.put(if (out) "out" else "in", JSONObject().put("m", mbps).put("at", now()).put("bytes", bytes).put("from", from)); prefs().edit().putString("aud_${p.id}", h.toString()).apply()
        Dbg.log("auto", "a file ${if (out) "to" else "from"} ${p.name} gets ${SpeedState.mb(mbps)} at a storage's pace ($from): kept as that, not as the route's speed")
    }
    /** A file won't go faster than this, whatever the route carries; 0: no storage has held one back in the last 7 days. */
    fun storage(p: Peer, out: Boolean): Double = load("aud_${p.id}").optJSONObject(if (out) "out" else "in")?.takeIf { now() - it.optLong("at") < 7 * DAY }?.optDouble("m", 0.0) ?: 0.0
    /** A file went clearly faster than that: the storage isn't the limit any more (v0.2.5.6; it held Auto back for 7 days). */
    fun clearStorage(p: Peer, out: Boolean, mbps: Double) {
        val was = storage(p, out); if (was <= 0 || mbps < was * EQUAL) return
        val h = load("aud_${p.id}"); h.remove(if (out) "out" else "in"); prefs().edit().putString("aud_${p.id}", h.toString()).apply()
        Dbg.log("auto", "a file ${if (out) "to" else "from"} ${p.name} did ${SpeedState.mb(mbps)}: no storage holds it back any more")
    }
    fun asFile(route: Double, storage: Double) = if (route > 0 && storage > 0) minOf(route, storage) else route

    /** What [route] did between these two, here, in this direction; 0: not known (yet). A router result is good for an hour, the others for 7 days. */
    fun know(p: Peer, route: String, out: Boolean): Double {
        val h = load(key(p)); val age = if (route == "router") 3_600_000L else 7 * DAY
        fun at(side: String) = h.optJSONObject(slot(route + side, out))?.takeIf { now() - it.optLong("at") < age }
        if (route == "router") return at("")?.optDouble("m", 0.0) ?: 0.0
        // Wi-Fi Direct goes onto the router's channel wherever that's allowed; else the newest result counts.
        val ch = place().substringAfterLast('|').toIntOrNull() ?: 0
        val o = (if (route == "direct" && (ch in 36..48 || ch in 149..165)) at("~same") else null) ?: listOfNotNull(at(""), at("~same"), at("~hop")).maxByOrNull { it.optLong("at") }
        return o?.optDouble("m", 0.0) ?: 0.0
    }
    // ---------------- the start of a link ----------------
    /**
     * What a link costs before it's at full speed, in seconds (v0.2.5.2): making it, and the slow first seconds. Kept apart from
     * its speed, or a short file makes a fast link look slow (seen 27 Dec: 62 MB/s went down as 44.8, and the hotspot "won").
     */
    fun start(p: Peer, route: String): Double = prefs().getFloat("aus_${p.id}_$route", 0f).toDouble().takeIf { it > 0 } ?: when (route) { "router" -> 1.0; "direct" -> 8.0; else -> if (p.plat == "windows") 10.0 else 12.0 }
    fun noteStart(p: Peer, route: String, secs: Double) {
        if (route == "router" || secs < 0) return
        val s = (start(p, route) + secs.coerceIn(2.0, 30.0)) / 2
        prefs().edit().putFloat("aus_${p.id}_$route", s.toFloat()).apply()
    }
    /** How long a file of 1 GB really takes, setting up and starting included. */
    fun gigabyte(p: Peer, route: String, mbps: Double) = if (mbps <= 0) 0.0 else 8e9 / (mbps * 1e6) + start(p, route)

    /** The router showed 50 MB/s or more between these two here in the last 7 days: then it's no slow start (v0.2.5). */
    fun fastRouter(p: Peer, out: Boolean): Double = load(key(p)).optJSONObject(slot("router", out))?.takeIf { now() - it.optLong("at") < 7 * DAY }?.optDouble("m", 0.0)?.takeIf { it >= FINE } ?: 0.0
    /** A test's results, turned so that "out" is this phone → the other. Two rounds far apart: the lower one counts. */
    fun learn(p: Peer, data: JSONObject?) {
        val a = data?.optJSONArray("routes") ?: return
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (!o.optBoolean("ok") || o.optString("route") == "direct" && o.optBoolean("tap")) continue      // a file never gets that one by itself
            for (out in listOf(true, false)) { val k = if (out) "out" else "in"; note(p, o.optString("route"), out, o.optDouble("low_$k", 0.0).takeIf { it > 0 } ?: o.optDouble(k, 0.0),
                // Not steady: trusted half as much (v0.2.5.5).
                if (o.optString("odd_$k").isEmpty()) Say.ALL else Say.HALF, o.optInt("freq")) }
        }
        prefs().edit().putBoolean("tested_${p.id}", true).apply()
    }
    /** Who wins a test: the route Auto takes, whether others are as good, the words when it isn't one clear winner, and the clearly fastest one ("" if none is). */
    class Verdict(val winner: String, val same: Boolean, val line: String, val fastest: String = "")
    /**
     * May Auto take [r] for a file without asking anybody (v0.2.5.5)? The one answer for the file, for the sentence and for AUTO'S PICK: a
     * link that needs a tap, or takes somebody off the internet, never. With a PC, "Always" is the user's yes for it.
     */
    fun byItself(p: Peer, r: String): Boolean = when {
        r == "router" -> true
        r == Wfd.KEY -> false
        !Core.ready -> if (p.plat == "windows") r == "hotspot" || p.cable else r == "direct"      // (only in the unit tests)
        p.plat == "windows" -> if (r == "direct") p.cable || always(p) else Mover.quietHotspot(p)
        r == "direct" -> android.os.Build.VERSION.SDK_INT >= 29 && !(Hosts.tapped(p, "us") && Hosts.tapped(p, "them"))
        else -> false
    }
    /** What costs least first: the router, then Wi-Fi Direct; with a PC on Wi-Fi its hotspot first (nobody goes offline). */
    private fun order(p: Peer) = if (p.plat == "windows" && !p.cable) listOf("router", "hotspot", "direct") else listOf("router", "direct", "hotspot")
    /** The choice itself: of [m] (route to speed) what Auto takes. Within 15 % it's the same, then what costs least. "": nothing. */
    fun choose(order: List<String>, m: Map<String, Double>): String {
        val top = m.values.maxOrNull() ?: return ""; if (top <= 0) return ""
        return m.filter { it.value * EQUAL > top }.keys.minByOrNull { order.indexOf(it) } ?: ""
    }
    /**
     * Each way by itself, never an average of both, and only over what Auto can really take (v0.2.5.5; before, the sentence said one
     * route and the next file took another, two times out of three). The fastest route is named as well, whoever has to tap for it.
     */
    fun verdict(p: Peer, routes: org.json.JSONArray, outKey: String = "out", inKey: String = "in"): Verdict {
        val rows = Rows.of(p, routes, outKey, inKey)
        val rs = (0 until routes.length()).mapNotNull { routes.optJSONObject(it) }.filter { it.optBoolean("ok") }
        if (rs.isEmpty()) return Verdict("", false, "")
        val free = rs.filter { byItself(p, it.optString("route")) && !it.optBoolean("tap") }
        fun take(k: String) = choose(order(p), free.associate { it.optString("route") to it.optDouble(k, 0.0) })
        val out = take(outKey); val back = take(inKey)
        val host = rs.firstOrNull { it.optString("route") == out }?.optString("host") ?: ""
        val pick = Rows.pick(rows, out, host); val f = Rows.fastest(rows)
        val other = if (back.isEmpty() || back == out) null else Rows.pick(rows, back, rs.firstOrNull { it.optString("route") == back }?.optString("host") ?: "")
        return Verdict(out, f == null, Rows.line(p, rows, pick, other), f?.route ?: if (rs.size == 1) rs[0].optString("route") else "")
    }

    /**
     * Once, at the first start of 0.2.5.5: the router's and the hotspot's stored speeds, and who hosts the hotspot better, came from tests that
     * measured in bursts, and some were copies of another link's number. Wi-Fi Direct's stay, unless it was joined as ordinary Wi-Fi.
     */
    fun clearOld() {
        val pr = prefs(); if (pr.getBoolean("clear255", false)) return
        val e = pr.edit().putBoolean("clear255", true); var n = 0
        for ((k, v) in pr.all) {
            if (v !is String || !(k == "aub" || listOf("auh_", "rs_", "hr_").any { k.startsWith(it) })) { if (k.startsWith("rt_")) { e.remove(k); n++ }; continue }
            val j = try { JSONObject(v) } catch (_: Exception) { continue }
            val asWifi = k.startsWith("hr_") || try { JSONObject(pr.getString("hr_${k.substringAfter('_')}", "{}") ?: "{}").optJSONObject("direct")?.let { d -> d.keys().asSequence().any { h -> d.optJSONObject(h)?.optInt("how") == 2 } } == true } catch (_: Exception) { false }
            for (x in j.keys().asSequence().toList()) {
                val r = if (k.startsWith("auh_")) x.split('|').getOrElse(2) { "" }.substringBefore('~') else x.substringBefore('|')
                if (k.startsWith("hr_") && r == "direct") { val d = j.optJSONObject(x) ?: continue; for (h in d.keys().asSequence().toList()) d.optJSONObject(h)?.takeIf { it.optInt("how") == 2 }?.let { o -> for (y in listOf("fwd", "back", "lastFwd", "lastBack")) if (o.has(y)) { o.remove(y); n++ } }; continue }
                if (r == "router" || r == "hotspot" || r == "direct" && asWifi) { j.remove(x); n++ }
            }
            e.putString(k, j.toString())
        }
        e.apply(); if (n > 0) Dbg.log("start", "old speeds of the router and the hotspot cleared once ($n): they came from tests that measured another way")
    }

    /** These two went through a speed test at some point. */
    fun tested(p: Peer) = prefs().getBoolean("tested_${p.id}", false)

    fun forget(p: Peer) = prefs().edit().remove("aud_${p.id}").remove(key(p)).remove("always_${p.id}").remove("tested_${p.id}").remove("autotest_${p.id}").remove("aus_${p.id}_direct").remove("aus_${p.id}_hotspot").apply()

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

    /** Every other way than the router for a file. [skip]: a route that has just shown it's no good. */
    private fun ways(p: Peer, out: Boolean, skip: String): List<Way> {
        val pc = p.plat == "windows"; val l = ArrayList<Way>()
        fun open(r: String): Boolean {
            if (skip == r || r == "direct" && android.os.Build.VERSION.SDK_INT < 29) return false
            val bad = Bad.news(p, r) ?: return true
            if (known(p, r, out)) Dbg.log("auto", "${p.nameOf(r)} with ${p.name} is left out: $bad")
            return false
        }
        // Wi-Fi Direct takes a PC off its Wi-Fi; two phones keep theirs.
        if (open("direct")) { val d = know(p, "direct", out); l += Way("direct", if (d > 0) d else guess(p, "direct", out), d > 0, !byItself(p, "direct"), start(p, "direct")) }
        // A phone that joins another phone's hotspot leaves its router. A PC's hotspot: only if it's joined without a tap.
        // With a PC it comes right after the router (the owner's rule, 27 Dec), also when it was never measured.
        if (open("hotspot")) { val h = know(p, "hotspot", out); if (h > 0 || pc) l += Way("hotspot", if (h > 0) h else guess(p, "hotspot", out), h > 0, !byItself(p, "hotspot"), start(p, "hotspot")) }
        // ... and Wi-Fi Direct, which takes the PC off its internet, only when it's about twice as fast.
        if (pc && !p.cable) { val h = l.firstOrNull { it.route == "hotspot" }; l.removeAll { it.route == "direct" && it.cost && h != null && h.mbps > 0 && it.mbps < h.mbps * TWICE } }
        return l
    }
    private fun known(p: Peer, r: String, out: Boolean) = know(p, r, out) > 0
    /** The best way that costs nobody anything (v0.2.5: it's never held up by a faster one that does). */
    fun free(p: Peer, out: Boolean, skip: String = ""): Way? {
        val l = ways(p, out, skip).filter { !it.cost }
        if (l.size < 2) return l.firstOrNull()
        // One of them was never measured: what costs least. Else the same choice the sentence after a test makes.
        val r = if (l.any { it.mbps <= 0 }) order(p).first { o -> l.any { it.route == o } } else choose(order(p), l.associate { it.route to it.mbps })
        return l.firstOrNull { it.route == r }
    }
    /** The best way that costs somebody something: a question, never more. */
    fun paid(p: Peer, out: Boolean, skip: String = ""): Way? = ways(p, out, skip).filter { it.cost }.maxByOrNull { it.mbps }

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
