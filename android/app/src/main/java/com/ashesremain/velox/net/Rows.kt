package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * One link a test really measured, or tried (v0.2.5.3): its route and who hosts it. "The hotspot was fastest" says too little: whose?
 * [out]: this phone → the other, Mbit/s. [cost]: what it takes from somebody. The same on the PC (Rows.cs).
 */
class Row(val route: String, val host: String, val ok: Boolean, val out: Double, val back: Double, val cost: String, val note: String, val why: String, val about: Boolean, val state: String) {
    val key get() = "$route|$host"
    val score get() = if (ok) FastMetric.score(out, back) else 0.0
    val name get() = Proto.routeLabel(route) + if (host.isEmpty()) "" else " · $host hosts"
    /** The same in a sentence. */
    val said get() = Proto.routeLabel(route) + if (host.isEmpty()) "" else ", $host hosts"
    val free get() = cost.isEmpty()
}

object Rows {
    const val ONLY_TAP = "couldn't join without a tap"
    /** Router, Wi-Fi Direct, Hotspot: everywhere in this order (v0.2.5.3). */
    val ORDER = listOf("router", "direct", "hotspot")

    private fun cost(p: Peer, r: String, host: String, tap: Boolean): String = when {
        r == "router" -> ""
        p.plat == "windows" && r == "direct" -> if (p.cable) "" else "${p.name} is offline on it"
        p.plat == "windows" -> if (Core.ready && Mover.quietHotspot(p)) "" else "needs a tap"
        r == "direct" -> if (tap) "needs a tap" else ""
        else -> "needs a tap · ${if (host == Core.myName) p.name else Core.myName} leaves the router"
    }

    /** One row for every link of a test's result. What was measured once stands here once. */
    fun of(p: Peer, routes: JSONArray, outKey: String = "out", inKey: String = "in"): List<Row> {
        val os = (0 until routes.length()).mapNotNull { routes.optJSONObject(it) }.sortedBy { o -> ORDER.indexOf(o.optString("route")).let { if (it < 0) 9 else it } }
        fun ways(o: JSONObject) = o.optJSONArray("ways")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        val shared = os.filter { it.optString("route") == "hotspot" }.flatMap { ways(it) }.filter { it.optBoolean("ok") }.map { it.optString("host") }
        val out = ArrayList<Row>()
        for (o in os) {
            val r = o.optString("route"); val w = ways(o)
            if (r == "router" || w.isEmpty()) {
                val host = if (r == "router") "" else o.optString("host")
                out += Row(r, host, o.optBoolean("ok"), o.optDouble(outKey, 0.0), o.optDouble(inKey, 0.0), cost(p, r, host, o.optBoolean("tap")), o.optString("note"), if (o.optBoolean("ok")) "" else Outcome.words(o), o.optBoolean("about"), o.optString("state")); continue
            }
            for (x in w) {
                val h = x.optString("host"); val tap = x.optBoolean("tap"); val ok = x.optBoolean("ok")
                if (r == "direct" && ok && tap && h in shared) { out += Row(r, h, false, 0.0, 0.0, "", "", ONLY_TAP, false, "not_tried"); continue }
                val main = h == o.optString("host")
                out += Row(r, h, ok, x.optDouble(outKey, 0.0), x.optDouble(inKey, 0.0), cost(p, r, h, tap), if (ok) (if (main) o.optString("note") else x.optString("why")) else "",
                    if (ok) "" else x.optString("why").ifEmpty { "didn't work" }, if (main) o.optBoolean("about") else x.optBoolean("about"), x.optString("state"))
            }
        }
        return out
    }

    fun fastest(rows: List<Row>): Row? = rows.filter { it.ok && it.score > 0 }.takeIf { it.size > 1 }?.maxByOrNull { it.score }
    /** When a file one way gets another host than the marked one: said in words (v0.2.5.4), "" when both ways are the same. */
    fun other(p: Peer, rows: List<Row>, take: Row?): String {
        if (take == null || take.host.isEmpty()) return ""
        val o = rows.firstOrNull { it.ok && it.free && it.route == take.route && it.host != take.host } ?: return ""
        val out = o.out > take.out * Auto.EQUAL; val back = o.back > take.back * Auto.EQUAL
        return if (out == back) "" else "Files from ${if (out) Core.myName else p.name}: ${o.host} hosts."
    }
    /** The row Auto takes: [route] with [host] hosting. */
    fun pick(rows: List<Row>, route: String, host: String): Row? = rows.filter { it.ok && it.route == route }.let { l -> l.firstOrNull { it.host == host } ?: l.firstOrNull() }

    /** Both in one line: who is fastest, whose, which way, and what Auto takes instead, and why. */
    fun line(p: Peer, rows: List<Row>, take: Row?): String {
        val f = fastest(rows) ?: return ""
        val to = if (f.out >= f.back) p.name else Core.myName
        val a = "Fastest: ${f.said}, ${SpeedState.mb(maxOf(f.out, f.back))} to $to."
        if (take == null) return a
        val o = other(p, rows, take).let { if (it.isEmpty()) "" else " $it" }
        if (take.key == f.key) return "$a Auto takes it.$o"
        val why = when {
            !f.free && take.route == "router" -> "nobody has to tap or leave it"
            !f.free -> if (p.plat == "windows") "nobody is offline on it" else "nobody has to tap"
            else -> "it does about the same"
        }
        return "$a Auto takes ${if (take.route == "router") "the router" else take.said}: $why.$o"
    }
}
