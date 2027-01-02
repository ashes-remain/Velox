package com.ashesremain.velox.net

import kotlinx.coroutines.flow.MutableStateFlow

/** One route during or after a test, as the speed panel shows it. MB/s: up = PC/host → this phone's peer… see [LiveTest]. */
class Leg(val route: String) {
    @Volatile var state = "next"          // next · running · done · failed
    @Volatile var up = 0.0                // MB/s, as the line says "up"
    @Volatile var down = 0.0
    @Volatile var why = ""
    /** The host that gave the best result ("S9"), when the test names it. */
    @Volatile var host = ""
    val lines = mutableListOf<String>()
    /** Every host that was tried (v0.2.5.3), in this order. */
    val hosts = mutableListOf<LegHost>()
}
class LegHost(val host: String, val ok: Boolean, val up: Double, val down: Double, val why: String)

/**
 * Follows a speed test from its log lines (both devices see the same lines), so the panel can show each route live:
 * its state, its result and its own lines under it (v0.1.24). With a PC, "up" is PC → phone (the PC measures).
 */
object LiveTest {
    val legs = LinkedHashMap<String, Leg>()
    @Volatile var current: String? = null
    @Volatile var active = false
    @Volatile var endedAt = 0L
    /** The test was measured on the other device: its "up" is the other device → this one. */
    @Volatile var remoteMeasured = false
    /** The device this test is with (a chat shows only its own device's test). */
    @Volatile var peerId: String? = null
    val tick = MutableStateFlow(0L)

    private val div = Regex("━ Test \\d+")
    private val routeStart = Regex("Route \\d+/\\d+: (Router|P2P|Wi-Fi Direct|PC hotspot|Hotspot)")
    private val result = Regex("(?:^|: )(Router|P2P|Wi-Fi Direct|PC hotspot|Hotspot)(?: \\(([^)]*)\\))?: up ([\\d.]+) MB/s / down ([\\d.]+) MB/s")
    private val fail = Regex("(?:^|: )(Router|P2P|Wi-Fi Direct|PC hotspot|Hotspot)(?: \\([^)]*\\))?: (?:didn't work|skipped|impossible result thrown out) \\((.*)\\)(?: · [^()]*)?\\s*$")
    private val hostDone = Regex("^(?:.+?: )?(P2P|Wi-Fi Direct|PC hotspot|Hotspot) · (.+) hosts: .+ → .+? ([\\d.]+) MB/s · .+ → .+? ([\\d.]+) MB/s")
    private val hostFail = Regex("^(?:.+?: )?(P2P|Wi-Fi Direct|PC hotspot|Hotspot) · (.+) hosts: (?:didn't work \\((.*?)\\)(?: · now with.*)?|(couldn't join without a tap))$")
    private val streams = Regex(" · \\d+ streams|\\s*\\(best with \\d+ streams\\)")

    fun key(label: String) = when (label) { "Router" -> "router"; Wfd.WIRE -> Wfd.KEY; "Wi-Fi Direct" -> "direct"; else -> "hotspot" }

    /** The route a line is about, from its words ("" when none). */
    fun routeOf(s: String) = when {
        s.contains("hosts Wi-Fi Direct") || s.contains("hotspot band") -> ""        // what a phone can do: about no route
        s.contains("otspot") && !s.startsWith("Wi-Fi Direct") -> "hotspot"        // also one that's made as a group (v0.2.5.4): what was picked counts
        s.contains("Wi-Fi Direct") || s.contains("DIRECT-") || s.contains("group") -> "direct"
        s.contains("otspot") || s.contains("_HS") || s.contains("192.168.137.") || s.contains("Velox-") -> "hotspot"
        s.contains("Router") || s.contains("router") -> "router"
        else -> ""
    }

    private val step = Regex("(?:^|: |\\] )Route \\d+/\\d+: (Router|P2P|Wi-Fi Direct|PC hotspot|Hotspot)")
    /**
     * The route each line of a log belongs to: inside a test its step decides, whatever words stand in the line (v0.2.5.4: a hotspot
     * that's made as a group had [Direct] all over its lines).
     */
    fun routesOf(l: List<String>): List<String> {
        var cur = ""; var link = ""
        return l.map { s ->
            // Outside a test: what's being set up decides. A hotspot is made as a group and had [Direct] all over its lines (v0.2.5.5).
            if (s.contains("[wfd]")) { link = if (s.contains("[wfd] picked") || s.contains(" closed")) "" else "wfd"; return@map Wfd.KEY }
            if (link == "wfd" && (s.contains("Wi-Fi Direct closed") || s.contains("Wi-Fi Direct ended"))) { link = ""; return@map Wfd.KEY }
            if (s.contains("for the hotspot with ") || s.contains("before the hotspot")) link = "hotspot"
            else if (s.contains("for Wi-Fi Direct with ") || s.contains("before Wi-Fi Direct") || s.contains("Hotspot closed") || s.contains("Hotspot with ") && s.contains(" closed")) link = ""
            val m = step.find(s)
            if (m != null) cur = key(m.groupValues[1]) else if (s.contains("Test \\d".toRegex()) && s.contains("━") || s.contains("Done in ") || s.contains("Race finished") || s.contains("Stopped.") || s.contains("the test ended")) cur = ""
            val r = routeOf(s)
            if (cur.isEmpty() && link == "wfd" && (r == "direct" || s.contains("Wi-Fi Direct ("))) Wfd.KEY
            else if (cur.isEmpty() && r == "direct" && link == "hotspot" && !s.contains("Wi-Fi Direct")) "hotspot"
            else if (r.isEmpty() || cur.isEmpty() || r == "router" || cur == "router") r else cur
        }
    }

    /** A line as people see it: no stream counts (the debug log keeps them). Null: not shown. */
    fun clean(s: String): String? = if (s.contains("on average:") || s.contains("streams: ")) null else streams.replace(s, "")

    private val updown = Regex("up ([\\d.]+) MB/s / down ([\\d.]+) MB/s")
    /**
     * No "up" and "down" on any screen or in any log (v0.2.5): the devices' names instead. [a]: the device that measures.
     * What travels between the devices stays as it was, since both read their numbers out of it.
     */
    fun named(s: String, a: String, b: String, pc: Boolean = false) = (if (pc) pcNames(s) else s).let { x -> updown.replace(x) { "$a → $b ${it.groupValues[1]} MB/s · back ${it.groupValues[2]} MB/s" }
        .replace("measuring upload, then download", "measuring $a → $b, then back") }
    /** With a PC there's no Wi-Fi Direct (v0.2.5.5): the phone's network is joined as ordinary Wi-Fi, so it's a hotspot, named by its host. */
    private val real = Regex("\\bP2P\\b")      // the real Wi-Fi Direct with a PC travels under its own name (see Wfd)
    fun pcNames(s: String): String = s.replace(Regex("Wi-Fi Direct · (.+?) hosts"), "Hotspot · $1 hosts").replace("PC hotspot", "Hotspot · PC hosts").replace("Wi-Fi Direct", "Hotspot · phone hosts").replace(real, "Wi-Fi Direct")
    /** Under a route's own heading its name isn't said again. */
    fun under(l: String) = l.replace(Regex("^(Router|P2P|Wi-Fi Direct|PC hotspot|Hotspot)(: | · )"), "").replaceFirstChar { it.uppercase() }

    /** Only the routes this test runs (its first line names them). */
    fun begin(what: String = "") = synchronized(legs) {
        val some = if (!what.contains(" only")) emptyList() else listOf("router" to "Router", "direct" to "Wi-Fi Direct", "hotspot" to "otspot").filter { what.contains(it.second) }.map { it.first }
        legs.clear(); for (r in if (Core.allPeers().any { it.id == peerId && Wfd.with(it) }) listOf("router", Wfd.KEY, "direct", "hotspot") else listOf("router", "direct", "hotspot")) if (some.isEmpty() || r in some) legs[r] = Leg(r)
        current = null; active = true; peerId = SpeedState.linesFor; tick.value = now()
    }

    private fun Leg.put(h: LegHost) { hosts.removeAll { it.host == h.host }; hosts += h }

    fun end() { synchronized(legs) {
        // Stopped in the middle of a route: its card says so and doesn't go on turning (v0.2.5.1).
        if (active) for (l in legs.values) if (l.state == "running") { l.state = "failed"; l.why = "stopped before it was measured" }
        active = false; current = null; endedAt = now() }; tick.value = now() }

    fun feed(raw: String, remote: Boolean = false, shown: String = raw) {
        if (div.containsMatchIn(raw)) { begin(raw); remoteMeasured = remote; return }
        if (!active) return
        synchronized(legs) {
            routeStart.find(raw)?.let { m -> current = key(m.groupValues[1]); legs[current!!]?.state = "running"; tick.value = now(); return }
            result.find(raw)?.let { m ->
                legs[key(m.groupValues[1])]?.let { l ->
                    l.up = m.groupValues[3].toDoubleOrNull() ?: 0.0; l.down = m.groupValues[4].toDoubleOrNull() ?: 0.0; l.state = "done"
                    l.host = m.groupValues[2].removeSuffix(" hosts").takeIf { m.groupValues[2].endsWith(" hosts") } ?: ""
                }
                tick.value = now(); return
            }
            hostDone.find(raw)?.let { m -> legs[key(m.groupValues[1])]?.put(LegHost(m.groupValues[2], true, m.groupValues[3].toDoubleOrNull() ?: 0.0, m.groupValues[4].toDoubleOrNull() ?: 0.0, "")) }
                ?: hostFail.find(raw)?.let { m -> legs[key(m.groupValues[1])]?.put(LegHost(m.groupValues[2], false, 0.0, 0.0, m.groupValues[3].ifEmpty { m.groupValues[4] })) }
            fail.find(raw)?.let { m -> legs[key(m.groupValues[1])]?.let { l -> l.state = "failed"; l.why = (if (raw.contains("impossible result")) "impossible result thrown out: " else if (raw.contains(": skipped (not ")) "" else if (raw.contains(": skipped (")) "skipped: " else "") + m.groupValues[2] }; tick.value = now(); return }
            if (raw.startsWith("Best:") || raw.contains("Race finished") || raw.contains("Speed test finished") || raw.contains("Done: ") || raw.contains("Fastest route:") || raw.startsWith("Done in ")) {
                active = false; current = null; endedAt = now(); tick.value = now(); return
            }
            if (clean(raw) == null) return
            val c = clean(shown) ?: return
            val k = current ?: routeOf(c)
            legs[k]?.let { l -> l.lines += c; while (l.lines.size > 6) l.lines.removeAt(0) }
            tick.value = now()
        }
    }
}

/** What "fastest" means (Speed tests setting, synced across the pair): stable · avg · max. */
object FastMetric {
    private fun prefs() = Core.ctx.prefs()
    val mode: String get() = if (!Core.ready) "stable" else prefs().getString("fast_metric", "stable") ?: "stable"
    val at: Long get() = prefs().getLong("fast_metric_at", 0)
    val changed = MutableStateFlow(0L)
    fun label(m: String) = when (m) { "avg" -> "Average"; "max" -> "Highest speed"; else -> "Most stable" }
    fun score(up: Double, down: Double, m: String = mode) = when (m) {
        "avg" -> (up + down) / 2
        "max" -> maxOf(up, down)
        else -> if (up > 0 && down > 0) minOf(up, down) else maxOf(up, down)
    }

    /** A device connected with a choice made later than ours: take it, quietly. */
    fun adopt(m: String, t: Long) {
        if (m !in listOf("stable", "avg", "max")) return
        prefs().edit().putString("fast_metric", m).putLong("fast_metric_at", t).apply()
        Dbg.log("test", "fastest route means ${label(m)} (set on the other device)"); changed.value = now()
    }

    /** Set here, and tell every connected device (the golden rule). [from]: it came from that device. */
    fun set(m: String, from: Peer? = null) {
        if (m !in listOf("stable", "avg", "max") || m == mode) return
        prefs().edit().putString("fast_metric", m).putLong("fast_metric_at", now()).apply()
        for (p in Core.peers.value) {
            if (p === from) { p.add(InfoEvent("Fastest route now means: ${label(m)} · set on ${p.name}")); continue }
            Core.send(p, Proto.obj("t" to "pref_sync", "key" to "fast_metric", "value" to m))
        }
        changed.value = now()
    }
}
