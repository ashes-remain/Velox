package com.ashesremain.velox.net

import java.util.concurrent.ConcurrentHashMap

/**
 * Bad news about a route (v0.2.5), and all of it stands here: believed for minutes, never for a day, gone at the first
 * success, and never kept over a restart. "Couldn't be asked", "not connected yet" and "needs a tap" say nothing about a
 * route and aren't counted at all (seen 26 Dec: such a word kept Auto off Wi-Fi Direct for 24 hours).
 */
object Bad {
    class Mark(val at: Long, val until: Long, val n: Int, val why: String)
    private const val FIRST = 10 * 60_000L
    private const val AGAIN = 60 * 60_000L
    private val marks = ConcurrentHashMap<String, Mark>()
    private fun key(p: Peer, route: String, kind: String) = "${p.id}|$route|$kind|${Beacon.wifiSsid()}"

    /** Not the route's fault: it was never really tried. */
    fun unfair(p: Peer, why: String): Boolean = Outcome.byUser(why) || why.isEmpty() ||
        listOf("tap", "weren't connected", "isn't accepted", "couldn't be asked", "no answer)", "no connection", "not reachable", "busy", "Wi-Fi is off", "another setup", "off the router", "accepted", "isn't running", "stopped", "still open", "came first", "Waiting:").any { why.contains(it) } ||
        p.control == null || now() - p.lostAt < 10_000 || now() - Platform.wifiUpAt < 10_000

    /** It was tried and didn't work: 10 minutes, and an hour when it happens again right after. */
    fun failed(p: Peer, route: String, why: String) {
        if (route == Wfd.KEY) return
        val k = key(p, route, "fail"); val old = marks[k]?.takeIf { now() - it.at < 2 * AGAIN }
        val n = (old?.n ?: 0) + 1; val ms = if (n == 1) FIRST else AGAIN
        marks[k] = Mark(now(), now() + ms, n, why)
        Dbg.log("auto", "${Proto.routeLabel(route)} with ${p.name} is left out for ${ms / 60_000} min ($why)")
    }
    /** It carried a file and was slower than the router: an hour. */
    fun slow(p: Peer, route: String) { if (route != Wfd.KEY) marks[key(p, route, "slow")] = Mark(now(), now() + AGAIN, 1, "it was slower than the router") }

    /** Why Auto leaves [route] out right now, or null. */
    fun news(p: Peer, route: String): String? = listOf("fail", "slow").firstNotNullOfOrNull { marks[key(p, route, it)]?.takeIf { m -> now() < m.until } }
        ?.let { "${it.why}, ${((now() - it.at) / 60_000).let { m -> if (m < 1) "a moment" else "$m min" }} ago" }

    /** It works: whatever was said against it is over. */
    fun works(p: Peer, route: String) { for (k in marks.keys) if (k.startsWith("${p.id}|$route|fail|")) marks.remove(k) }
    fun forget(p: Peer) { for (k in marks.keys) if (k.startsWith("${p.id}|")) marks.remove(k) }

    /** What 0.2.4 wrote down for a day or a week goes. */
    fun wipeOld() {
        val pr = Core.ctx.prefs(); val old = pr.all.keys.filter { it.startsWith("mvfail_") || it.startsWith("mvslow_") }
        if (old.isEmpty()) return
        val e = pr.edit(); for (k in old) e.remove(k); e.apply()
        Dbg.log("start", "old marks against routes removed (${old.size})")
    }
}
