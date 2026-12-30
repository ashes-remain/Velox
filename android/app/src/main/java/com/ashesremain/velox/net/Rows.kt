package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * One link a test really measured, or tried (v0.2.5.3): its route and who hosts it. "The hotspot was fastest" says too little: whose?
 * [out]: this phone → the other, Mbit/s. [cost]: what it takes from somebody. The same on the PC (Rows.cs).
 */
class Row(val route: String, val host: String, val ok: Boolean, val out: Double, val back: Double, val cost: String, val note: String, val why: String,
          /** Why a number wasn't steady, each way ("" when it was): the yellow mark beside it, and what a tap on it says (v0.2.5.5). */
          val oddOut: String, val oddBack: String, val state: String) {
    val odd get() = listOf(oddOut, oddBack).filter { it.isNotEmpty() }.distinct()
    /** What the route is called with this device. */
    var label = Proto.routeLabel(route)
    val key get() = "$route|$host"
    /** One way wasn't measured (v0.2.5.6): shown as that, never as 0.0, and never compared. */
    val half get() = ok && (out <= 0 || back <= 0)
    val score get() = if (ok && !half) FastMetric.score(out, back) else 0.0
    val name get() = label + if (host.isEmpty()) "" else " · $host hosts"
    /** The same in a sentence. */
    val said get() = label + if (host.isEmpty()) "" else ", $host hosts"
    val free get() = cost.isEmpty()
}

object Rows {
    private fun warn(o: JSONObject, k: String) = o.optString("odd_$k")
    /** Router, Wi-Fi Direct, Hotspot: everywhere in this order (v0.2.5.3). */
    val ORDER = listOf("router", Wfd.KEY, "direct", "hotspot")

    private fun cost(p: Peer, r: String, host: String, tap: Boolean): String = when {
        r == "router" -> ""
        r == Wfd.KEY -> Wfd.NEW
        p.plat == "windows" && r == "direct" -> if (p.cable || Core.ready && Auto.always(p)) "" else "${p.name} is offline on it"
        p.plat == "windows" -> if (!tap && (!Core.ready || Mover.quietHotspot(p))) "" else "needs a tap"
        r == "direct" -> if (tap) "needs a tap" else ""
        else -> "needs a tap · ${if (host == Core.myName) p.name else Core.myName} leaves the router"
    }

    /** One row for every link of a test's result. What was measured once stands here once. */
    fun of(p: Peer, routes: JSONArray, outKey: String = "out", inKey: String = "in"): List<Row> {
        val os = (0 until routes.length()).mapNotNull { routes.optJSONObject(it) }.sortedBy { o -> ORDER.indexOf(o.optString("route")).let { if (it < 0) 9 else it } }
        fun ways(o: JSONObject) = o.optJSONArray("ways")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        val out = ArrayList<Row>()
        for (o in os) {
            val r = o.optString("route"); val w = ways(o)
            if (r == "router" || w.isEmpty()) {
                val host = if (r == "router") "" else o.optString("host").ifEmpty { if (p.plat != "windows") "" else if (r == "hotspot") p.name else Core.myName }
                out += Row(r, host, o.optBoolean("ok"), o.optDouble(outKey, 0.0), o.optDouble(inKey, 0.0), cost(p, r, host, o.optBoolean("tap")), o.optString("note"), if (o.optBoolean("ok")) "" else Outcome.words(o), warn(o, outKey), warn(o, inKey), o.optString("state")); continue
            }
            for (x in w) {
                val h = x.optString("host"); val tap = x.optBoolean("tap"); val ok = x.optBoolean("ok")
                val main = h == o.optString("host")
                out += Row(r, h, ok, x.optDouble(outKey, 0.0), x.optDouble(inKey, 0.0), cost(p, r, h, tap), if (ok) (if (main) o.optString("note") else x.optString("why")) else "",
                    if (ok) "" else x.optString("why").ifEmpty { "didn't work" }, warn(x, outKey), warn(x, inKey), x.optString("state"))
            }
        }
        if (p.plat == "windows") for (x in out) if (x.route != "router" && x.route != Wfd.KEY) x.label = "Hotspot"
        return out
    }

    /** The clearly fastest one: within 15 % nobody is (v0.2.5.5), and of one alone nobody says it. */
    fun fastest(rows: List<Row>): Row? {
        val l = rows.filter { it.ok && it.score > 0 }.sortedByDescending { it.score }
        return if (l.size < 2 || l[0].score < l[1].score * Auto.EQUAL) null else l[0]
    }
    /** Those that do about the same as the best one. */
    fun alike(rows: List<Row>): List<Row> { val l = rows.filter { it.ok && it.score > 0 }; val top = l.maxOfOrNull { it.score } ?: return emptyList(); return l.filter { it.score * Auto.EQUAL > top } }
    private fun near(a: Double, b: Double) = maxOf(a, b) < minOf(a, b) * Auto.EQUAL
    /** When a file one way gets another host than the marked one: said in words (v0.2.5.4), "" when both ways are the same. */
    fun other(p: Peer, rows: List<Row>, take: Row?): String {
        if (take == null || take.host.isEmpty()) return ""
        val o = rows.firstOrNull { it.ok && it.free && it.route == take.route && it.host != take.host } ?: return ""
        val out = o.out > take.out * Auto.EQUAL; val back = o.back > take.back * Auto.EQUAL
        return if (out == back) "" else "Files from ${if (out) Core.myName else p.name}: ${o.host} hosts."
    }
    /** The row Auto takes: [route] with [host] hosting. */
    fun pick(rows: List<Row>, route: String, host: String): Row? = rows.filter { it.ok && it.route == route }.let { l -> l.firstOrNull { it.host == host } ?: l.firstOrNull() }

    /**
     * Both in one line: who is fastest, whose, which way, and what Auto takes, and why. [back]: Auto takes another route for files coming
     * the other way.
     */
    fun line(p: Peer, rows: List<Row>, take: Row?, back: Row? = null): String {
        if (rows.count { it.ok && it.score > 0 } < 2) return ""
        val f = fastest(rows); val same = alike(rows)
        val a = if (f != null) "Fastest: ${f.said}, ${SpeedState.whole(maxOf(f.out, f.back))} to ${if (f.out >= f.back) p.name else Core.myName}."
            else if (same.size == 2) "${same[0].said} and ${same[1].said.replaceFirstChar { if (same[1].route == "router") it.lowercase() else it.toString() }} ${if (near(same[0].out, same[1].out) && near(same[0].back, same[1].back)) "do about the same" else "are close"}." else "${same.size} of them ${if (same.all { near(it.out, same[0].out) && near(it.back, same[0].back) }) "do about the same" else "are close"}."
        if (take == null) return a
        val o = if (back != null) " Files from ${p.name}: ${if (back.route == "router") "the router" else back.said}." else other(p, rows, take).let { if (it.isEmpty()) "" else " $it" }
        if (take.key == f?.key) return "$a Auto takes it.$o"
        val why = when {
            f == null -> if (take.route == "router") "nothing has to be set up" else "it costs nobody anything"
            f.route == Wfd.KEY -> "it doesn't use Wi-Fi Direct with a PC yet"
            !f.free && take.route == "router" -> "nobody has to tap or leave it"
            !f.free -> if (p.plat == "windows") "nobody is offline on it" else "nobody has to tap"
            else -> "the fastest one needs somebody's hand"
        }
        return "$a Auto takes ${if (take.route == "router") "the router" else take.said}: $why.$o"
    }
}
