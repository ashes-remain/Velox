package com.ashesremain.velox.net

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory
import kotlin.concurrent.thread
import kotlin.random.Random

object Speed {
    private val payload = ByteArray(1 shl 20).also { Random.nextBytes(it) }

    // ---------- server side ----------
    /** One clock for all streams of a measurement (v0.2.3): the first byte of any to the last byte of any. */
    private class Clock { var first = 0L; var last = 0L; var at = now() }
    private val clocks = java.util.concurrent.ConcurrentHashMap<String, Clock>()
    private fun clock(run: String): Clock? { if (run.isEmpty()) return null; clocks.entries.removeAll { now() - it.value.at > 180_000 }; return clocks.getOrPut(run) { Clock() } }

    fun serveSink(c: Proto.Conn, params: JSONObject) {
        try {
            val buf = ByteArray(1 shl 20)
            // The first moment of a measurement is a connection getting going: it isn't counted (v0.2.5.3).
            val skip = params.optInt("skip", 0) * 1_000_000L; val k = clock(params.optString("run"))
            var total = 0L; var early = 0L
            var first = 0L
            while (true) {
                val n = c.inp.read(buf)
                if (n < 0) break
                val t = System.nanoTime()
                if (first == 0L) { first = t; if (k != null) synchronized(k) { if (k.first == 0L || first < k.first) k.first = first } }
                if (skip > 0 && t < (k?.first ?: first) + skip) early += n else total += n
            }
            val end = System.nanoTime()
            var micros = if (first == 0L) 0 else (end - first) / 1000
            if (k != null) synchronized(k) { if (first != 0L) { if (end > k.last) k.last = end; micros = (k.last - k.first) / 1000 } }
            // It ended before the counting began: then everything counts.
            if (micros * 1000 > skip + 300_000_000L) micros -= skip / 1000 else total += early
            c.out.writeLong(total); c.out.writeLong(micros); c.out.flush()
        } catch (_: Exception) {} finally { c.close() }
    }

    fun serveSource(c: Proto.Conn, params: JSONObject) {
        try {
            val secs = params.optInt("secs", 3).coerceIn(1, 120)
            try { c.socket.sendBufferSize = TEST_BUF } catch (_: Exception) {}
            val end = System.nanoTime() + secs * 1_000_000_000L
            while (System.nanoTime() < end) c.out.write(payload)
            c.out.flush()
        } catch (_: Exception) {} finally { c.close() }
    }

    /** The other device's link is strong enough for 16 streams (set by each test; a PC counts as strong). */
    @Volatile var peerStrong = false

    /** Wi-Fi 6 or newer, on 5/6 GHz, with a link of ~80 MB/s (640 Mbit/s) or more. */
    fun strongLink(o: JSONObject?): Boolean {
        if (o == null) return false
        val std = o.optString("standard")
        return o.optInt("freq") >= 4900 && o.optInt("linkMbps") >= 640 && (std == "Wi-Fi 6" || std == "Wi-Fi 7")
    }

    /** 16 streams may be tried: both devices strong, and memory to spare here. */
    fun allow16() = peerStrong && strongLink(Platform.linkInfo()) && Runtime.getRuntime().maxMemory() >= 192L shl 20

    /**
     * v0.2.1: every measurement passes a sanity check. Never this device's own address, and nothing faster than this
     * device's Wi-Fi link can carry (×1.2): such a number is thrown out, logged, and never saved or used to pick a winner.
     */
    /** Set by the last measurement when its number was impossible and got thrown out ("" otherwise). */
    @Volatile var thrownOut = ""

    fun measure(ip: String, route: String, label: String, factory: SocketFactory = SocketFactory.getDefault(), peerId: String = ""): Triple<Double, Double, Int> {
        thrownOut = ""; odd = "" to ""
        val own = try { java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.map { it.hostAddress } } catch (_: Exception) { emptyList() }
        if (ip in own || ip.startsWith("127.")) { SpeedState.line("$label: skipped ($ip is this device itself)"); return Triple(0.0, 0.0, 8) }
        Clean.measured()
        Dbg.log("test", "$label: measured on $ip")
        // Android's link speed goes up and down by a third within a minute: the best one while it was measured counts
        // (v0.2.5.1; seen 26 Dec: 93 MB/s thrown out because it said 76 a second later, 92 and 102 before).
        val link = java.util.concurrent.atomic.AtomicInteger(linkNow()); val on = java.util.concurrent.atomic.AtomicBoolean(true)
        thread(isDaemon = true, name = "velox-linkspeed") { while (on.get()) { Thread.sleep(500); link.updateAndGet { maxOf(it, linkNow()) } } }
        val r = try { measureRaw(ip, route, label, factory, peerId) } finally { on.set(false) }
        return checked(r, link.updateAndGet { maxOf(it, linkNow()) }, route, label, peerId)
    }
    private fun linkNow() = Platform.linkInfo().let { maxOf(it.optInt("linkMbps"), it.optInt("rxMbps"), it.optInt("txMbps")) }

    /** Straight between the two phones (TDLS) the link to the router says nothing: only what this phone's Wi-Fi can do at most. */
    fun ceiling(link: Int, straight: Boolean, max: Int) = maxOf(link * 1.2, if (straight) (if (max > 0) max else 2400).toDouble() else 0.0)

    private fun checked(r: Triple<Double, Double, Int>, link: Int, route: String, label: String, peerId: String): Triple<Double, Double, Int> {
        val top = maxOf(r.first, r.second)
        val straight = route == "router" && Tdls.supported() && Core.allPeers().any { it.id == peerId && it.plat == "android" }
        if (link > 0 && top > ceiling(link, straight, Platform.linkInfo().optInt("maxMbps")) && route != "direct" && route != "hotspot" || top > 4000.0) {
            thrownOut = if (route != "direct" && route != "hotspot" && link > 0) "impossible result thrown out (${SpeedState.fmt(top / 8)} MB/s on a ${SpeedState.fmt(link / 8.0)} MB/s link)"
                else "impossible result thrown out (${SpeedState.fmt(top / 8)} MB/s; over 500 MB/s isn't possible here)"
            SpeedState.line("$label: $thrownOut")
            odd = "" to ""; return Triple(0.0, 0.0, r.third)
        }
        return r
    }

    /** Sets nothing up: the link answers, then it copies like a file, 10 s one way and 10 s back (v0.2.5.5, see Copy). */
    private fun measureRaw(ip: String, route: String, label: String, factory: SocketFactory, peerId: String): Triple<Double, Double, Int> {
        // As a file is sent (Tuning.pick): 8 streams with 2 MB pieces, 16 on a strong router link; the file then uses the same.
        val chunk = 2 shl 20
        val n = Tuning.fit(if (route == "router" && allow16()) 16 else if (route == "router" && Platform.linkInfo().optInt("freq") in 1..4899) 4 else 8, chunk)
        val p = Core.allPeers().firstOrNull { it.id == peerId } ?: return Triple(0.0, 0.0, n)
        // Before calling a link dead, knock a few times and log exactly why it doesn't answer.
        var why = probe(ip, factory); var tries = 1
        while (why != null && tries < 4 && !Budget.over()) { Budget.sleep(1000); why = probe(ip, factory); tries++ }
        if (why != null) {
            Dbg.log("test", "$label: no answer from $ip after $tries tries: $why")
            SpeedState.line("$label: no data gets through ($why); skipping"); return Triple(0.0, 0.0, n)
        }
        // A link joined a moment ago often needs a few seconds before data flows.
        if (tries > 1) { SpeedState.line("$label: settling in…"); Budget.sleep(3000) }
        SpeedState.line("$label: measuring upload, then download (${Copy.SECS * 2} s)…")
        Dbg.log("test", "$label: ${Platform.shape(Platform.full())}")
        val (a, b) = Copy.both(p, ip, factory, n, chunk, label)
        odd = a.odd to b.odd
        for ((r, w) in listOf(a to "${Core.myName} → ${p.name}", b to "${p.name} → ${Core.myName}")) if (r.odd.isNotEmpty()) SpeedState.line("$label · $w: ${Copy.words(r.odd)}")
        return Triple(a.mbps, b.mbps, n)
    }

    /** Why the last measurement wasn't steady, each way; "" when it was. */
    @Volatile var odd: Pair<String, String> = "" to ""; private set
    fun newTest() { odd = "" to "" }
    /** Marks a result that wasn't steady: the card shows a yellow mark beside it, and Auto trusts it less. */
    fun tag(o: JSONObject) { if (odd.first.isNotEmpty()) o.put("odd_up", odd.first); if (odd.second.isNotEmpty()) o.put("odd_down", odd.second) }

    /** The other device's Wi-Fi link (band, link speed), or null. */
    fun peerLink(p: Peer): JSONObject? {
        val lf = java.util.concurrent.CompletableFuture<JSONObject>()
        Core.pending["linkinfo:" + p.id] = lf
        Core.send(p, Proto.obj("t" to "linkinfo_req"))
        return try { lf.get(3, TimeUnit.SECONDS).optJSONObject("wifi") } catch (_: Exception) { null } finally { Core.pending.remove("linkinfo:" + p.id) }
    }

    // ---------- client side (results in Mbit/s) ----------
    /** Null if Velox on [ip] answers; otherwise why not (refused, timed out, no route…). */
    fun probe(ip: String, factory: SocketFactory = SocketFactory.getDefault()): String? = try {
        factory.createSocket().use { s -> s.connect(java.net.InetSocketAddress(ip, Proto.PORT), 2500) }
        null
    } catch (e: Exception) { e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "") }

    /** Send queue per stream for an older Velox's test. */
    const val TEST_BUF = 1 shl 20

    fun tcpRttMs(ip: String, factory: SocketFactory = SocketFactory.getDefault()): Double {
        val samples = (0 until 3).mapNotNull {
            try {
                val t0 = System.nanoTime()
                val c = Proto.connect(ip, Proto.KIND_SOURCE, Proto.obj("secs" to 1, "from" to Core.myId), factory, 2000)
                val t1 = System.nanoTime(); c.close(); (t1 - t0) / 1e6
            } catch (_: Exception) { null }
        }
        return if (samples.isEmpty()) -1.0 else samples.sorted()[samples.size / 2]
    }

    /** Local disk write/read in MB/s using a 256 MB file in the receive folder. */
    fun disk(dir: File): Pair<Double, Double> {
        dir.mkdirs()
        val f = File(dir, ".velox-disktest")
        val size = 256L shl 20
        val buf = ByteArray(4 shl 20).also { Random.nextBytes(it) }
        return try {
            val t0 = System.nanoTime()
            FileOutputStream(f).use { out ->
                var w = 0L
                while (w < size) { out.write(buf); w += buf.size }
                out.fd.sync()
            }
            val wr = size / 1e6 / ((System.nanoTime() - t0) / 1e9)
            val t1 = System.nanoTime()
            RandomAccessFile(f, "r").use { r -> while (r.read(buf) > 0) {} }
            val rd = size / 1e6 / ((System.nanoTime() - t1) / 1e9)
            wr to rd
        } catch (e: Exception) { 0.0 to 0.0 } finally { f.delete() }
    }
}

/**
 * v0.2.2: what happened with a route in a test. ok (measured) · no_data (set up, nothing got through) · not_set_up ·
 * impossible (thrown out by the sanity check) · skipped (by you, or why) · stopped. Auto learns "this route is bad"
 * only from no_data and not_set_up: a route that wasn't tried, or gave a nonsense number, says nothing.
 */
object Outcome {
    /** You (or the other device's user) ended it: never a failure of the route. */
    fun byUser(why: String?) = why != null && (why == "stopped" || why.contains("skipped by") || why.contains("cancelled by") || why.contains("canceled by"))
    fun counts(state: String) = state == "not_set_up" || state == "no_data"
    fun of(ok: Boolean, why: String) = when {
        ok -> "ok"; byUser(why) -> if (why == "stopped") "stopped" else "skipped"
        why.contains("still open") -> "skipped"; why.contains("impossible") -> "impossible"; why.contains("no data") -> "no_data"; else -> "not_set_up"
    }
    /** A result entry in words, for the card. */
    fun words(o: JSONObject): String {
        val n = o.optString("note")
        val w = if (n.isNotEmpty()) " ($n)" else ""
        return when (o.optString("state").ifEmpty { of(o.optBoolean("ok"), n) }) {
            "no_data" -> "set up, but no data got through" + if (n.isEmpty() || n.contains("no data")) "" else w
            "impossible" -> if (n.isNotEmpty()) n else "impossible result thrown out"
            "skipped" -> if (n.contains("still open")) "not measured: $n" else "skipped$w"
            "stopped" -> "stopped before it was measured"
            else -> "couldn't be set up$w"
        }
    }
    private val big = Regex("([0-9][0-9,.]*) MB/s")
    /** Cards saved by older versions can still show "Router at 22874 MB/s": today's sanity check applies to them too. */
    fun oldLine(s: String): String {
        val top = big.findAll(s).mapNotNull { it.groupValues[1].replace(",", "").toDoubleOrNull() }.maxOrNull() ?: return s
        if (top <= 500) return s
        val name = s.substringBefore(':', "").trim()
        return if (name == "Best" || name.isEmpty()) "The fastest route isn't known (one number was impossible)" else "$name: impossible result (thrown out)"
    }
}

/** UI-facing state of the speed test screen. */
object SpeedState {
    val running = MutableStateFlow(false)
    val lines = MutableStateFlow<List<String>>(emptyList())
    val result = MutableStateFlow<JSONObject?>(null)
    val race = MutableStateFlow<JSONObject?>(null)

    /** A test that waits for its turn: the device it's for, and what it waits for, in words (v0.2.5.4). Nothing runs yet. */
    val queued = MutableStateFlow<Pair<String, String>?>(null)
    /** How long this test has waited for somebody's tap, here or there. */
    @Volatile var waitMs = 0L
    @Volatile var tapThere = ""
    fun waitedForTap(ms: Long) { if (testingWith() != null && ms > 0) waitMs += ms }

    /** The device the running test is with: its log streams there live, line by line. */
    @Volatile var peer: Peer? = null
    /** The PC whose test this phone is helping with right now (its hotspot leg). */
    @Volatile var helping: Peer? = null
    /** The device the lines on screen belong to (v0.2.0: a chat shows only its own device's test). */
    @Volatile var linesFor: String? = null
    /** The same lines with the time each happened, for the timeline log. */
    val stamped = MutableStateFlow<List<Pair<Long, String>>>(emptyList())

    /** Lines from the other device carry a number: one that comes twice counts once. */
    private val lastNo = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun fresh(p: Peer, run: String, no: Int): Boolean {
        if (no <= 0) return true
        val old = lastNo[p.id]; val seen = if (old != null && old.startsWith("$run#")) old.substringAfter('#').toInt() else 0
        if (no <= seen) return false
        if (no > seen + 1 && seen > 0) Dbg.log("test", "${p.name}: ${no - seen - 1} log line(s) never arrived")
        lastNo[p.id] = "$run#$no"; return true
    }

    private fun keep(s: String) {
        lines.value = (lines.value + s).takeLast(400)
        stamped.value = (stamped.value + (now() to s)).takeLast(400)
    }

    /** The device a test runs with right now (here or on the other device), or null. */
    fun testingWith(): String? = if (running.value) peer?.id else remote.value?.takeIf { remoteOn() }
    /** The other device's test still runs: until its end is heard, or its own estimate is over by a minute (v0.2.5: not only 30 s). */
    fun remoteOn() = remote.value != null && now() < maxOf(remoteAt + 30_000, if (etaAt > 0) etaAt + 60_000 else 0L)

    fun line(s: String, mirror: Boolean = true) {
        val o = (if (running.value) peer else helping)?.name ?: "the other device"
        val w = LiveTest.named(s, Core.myName, o, (if (running.value) peer else helping)?.plat == "windows")
        keep(w); Dbg.log("test", w)
        Budget.progress()
        LiveTest.feed(s, shown = w)
        val p = peer
        if (mirror && p != null && running.value) Core.mirrorLine(p, s)
        // Helping a PC's test (its hotspot leg): the PC sees each step, so its test waits while things happen.
        else if (mirror && !running.value) helping?.let { Core.mirrorLine(it, s) }
    }

    /** The device running a test with us (its log shows here live, in the chat card and the test screen). */
    val remote = MutableStateFlow<String?>(null)
    @Volatile var remoteAt = 0L

    /** A line from the other device's test, shown here as it happens. */
    /** v0.2.1: when each device's test last ended here. Its late lines never switch "Stop the test" back on. */
    private val endedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** The other device's test ended (its result, or its test_end message). */
    fun remoteEnded(p: Peer) { Routes.remoteDone(p, "its test ended"); endedAt[p.id] = now(); if (remote.value == p.id) { remote.value = null; if (LiveTest.active && LiveTest.remoteMeasured) LiveTest.end() }
        // Asked for from here, measured there, and over without a result: nobody waits a minute for one (v0.2.5.8).
        if (p.plat == "windows" && running.value && peer === p && now() - startedAt > 2_000) thread(isDaemon = true) { val s = startedAt; Thread.sleep(2_000); if (running.value && startedAt == s && race.value == null && queued.value == null) { running.value = false; LiveTest.end() } } }

    /** [late]: kept while the connection was down. Such a line is history: it never starts a test here (v0.2.3). */
    fun remoteLine(p: Peer, s: String, prefix: Boolean = true, late: Boolean = false, left: Int = 0) {
        if (s.contains(Logs.DIVIDER) && !late) { endedAt.remove(p.id); startedAt = now(); etaAt = 0; Routes.remoteDone(p, "a new test starts") }          // a new test starts over there
        val ended = now() - (endedAt[p.id] ?: 0L) < 20_000
        if (left > 0) eta(left)
        if (s.startsWith("Joined") || s.contains("measuring", true)) Routes.remoteDone(p, "it says \"${s.take(40)}\"")
        if (!running.value && !ended && (!late || remote.value == p.id)) {
            if (remote.value != p.id) { remote.value = p.id; lines.value = emptyList(); stamped.value = emptyList() }
            remoteAt = now(); linesFor = p.id
        }
        val w = LiveTest.named(s, p.name, Core.myName, p.plat == "windows")
        val t = if (prefix && running.value) "${p.name}: $w" else w
        keep(t); Dbg.log("test", "${p.name}: $w")
        Budget.progress()
        LiveTest.feed(s, remote = !running.value, shown = w)
    }

    /** Stop pressed on the card of a test the other device runs. */
    fun stopRemote(p: Peer) {
        Core.send(p, Proto.obj("t" to if (p.plat == "windows") "race_stop" else "test_stop"))
        line("Asked ${p.name} to stop the test", mirror = false)
    }

    private fun historyFile() = File(Core.ctx.filesDir, "speed_history.jsonl")

    fun save(j: JSONObject) { try { historyFile().appendText(j.toString() + "\n") } catch (_: Exception) {} }


    fun onRaceResult(p: Peer, j: JSONObject) {
        j.put("kind", "race"); j.put("peer", p.name); j.put("at", now())
        remoteEnded(p)
        race.value = j
        save(j)
        // A PC's router result counts towards this router's limit too.
        if (p.plat == "windows") j.optJSONArray("routes")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("route") == "router" && it.optBoolean("ok") }?.let {
                RouterLimit.note(p, FastMetric.score(it.optDouble("up"), it.optDouble("down")), 0)
            }
        }
        // Remember the best stream counts the PC measured per route (used by automatic tuning).
        j.optJSONObject("streams")?.let { st ->
            val e = Core.ctx.prefs().edit()
            for (k in st.keys()) e.putInt("bs2_${p.id}_$k", st.optInt(k))
            e.apply()
        }
        val w = j.optString("winner")
        val one = (j.optJSONArray("routes")?.length() ?: 0) == 1
        line(if (w.isEmpty()) (if (j.optJSONArray("routes")?.let { a -> (0 until a.length()).any { a.optJSONObject(it)?.optBoolean("ok") == true } } == true) "Race finished: measured, but none of it is one Auto can take by itself" else "Race finished: no working route") else if (one) "Done: ${label(w)} measured" else j.optString("verdict").takeIf { "Auto keeps" in it || "about the same" in it || "Auto takes" in it || " · " in it && "→" in it } ?: "Fastest route: ${label(w)}")
        LiveTest.end()
        // The results stay in the chat (both devices), with the whole log behind a tap.
        val clean = j.optString("unclean").isEmpty()
        if (clean && route1(j) != "current") Mover.forget(p)
        val card = ResultEvent.from(j, lines.value, p, there = p.plat == "windows")
        if (clean) Auto.learn(p, card.data); p.add(card)
        running.value = false; etaAt = 0
    }

    private fun route1(j: JSONObject) = if (j.optString("verdict").startsWith("Current link")) "current" else ""

    /** The latest result per route with the PC (its table, so both show the same "best"). */
    val tables = MutableStateFlow<Map<String, JSONArray>>(emptyMap())
    fun onTable(p: Peer, j: JSONObject) {
        val a = j.optJSONArray("routes") ?: return
        Core.ctx.prefs().edit().putString("tbl_${p.id}", a.toString()).apply()
        tables.value = tables.value + (p.id to a)
    }

    /** The results table for [p]: the PC's (shared), or built from this phone's own saved results. */
    fun table(p: Peer): JSONArray {
        tables.value[p.id]?.let { return it }
        Core.ctx.prefs().getString("tbl_${p.id}", null)?.let { return try { JSONArray(it) } catch (_: Exception) { JSONArray() } }
        return PhoneSwitch.table(p)
    }

    fun label(route: String) = when (route) {
        "router" -> "Router"; "direct" -> "Wi-Fi Direct"; "hotspot" -> "Hotspot"; else -> route
    }

    /**
     * The speed test. [route]: "all" (quick race over every route), or one of "router", "hotspot", "direct"
     * (a deeper test of just that route). Races are run by the Windows app.
     */
    /** Quick tests (and the PC's race) end within this. */
    const val LIMIT_MS = 90_000L
    /**
     * v0.2.0 deep test (every test the user starts): aims to finish. It waits while progress shows and gives up after
     * ~20 s with nothing happening; typically 3–4 minutes, with a hidden 10-minute safety net (everything is tried).
     */
    const val DEEP_MS = 600_000L
    const val IDLE_MS = 20_000L
    @Volatile var startedAt = 0L
    /** About when the running test (here or there) will be done: "about N min left" and the filling row at home. */
    @Volatile var etaAt = 0L
    fun eta(secs: Int) { etaAt = now() + secs * 1000L }
    /** In words, and never against the bar beside it (v0.2.5.3). */
    fun leftText(): String = if (etaAt == 0L) "" else if (Routes.waitingForUser()) "needs a tap" else leftWords(((etaAt - now()) / 1000), part(), Routes.waitingForUser())
    fun leftWords(s: Long, part: Float, tap: Boolean) = when {
        s < -4 -> if (tap) "waiting for a tap" else "taking longer than usual"
        s >= 45 -> "about ${(s + 30) / 60} min left"
        part >= 0.9f -> "nearly done"
        else -> "less than a minute left"
    }
    fun part(): Float { val a = (now() - startedAt).coerceAtLeast(0); val l = (etaAt - now()).coerceAtLeast(4_000); return if (startedAt == 0L) 0f else (a.toFloat() / (a + l)).coerceIn(0f, 0.97f) }
    @Volatile var limitSecs = 0

    /** The PC runs the tests with a phone, and this one waits for its turn there (v0.2.5.4). "": it starts. */
    fun onWait(p: Peer, why: String) { if (why.isEmpty()) { if (queued.value?.first == p.id) queued.value = null } else if (running.value && peer?.id == p.id) queued.value = p.id to why }

    /** The Stop button: ends the test now and undoes what it set up. */
    fun stop(p: Peer) {
        if (queued.value?.first == p.id) { queued.value = null; Dbg.log("test", "the waiting test was cancelled · by you"); if (p.plat != "windows") return }
        if (!running.value) return
        line("Stopping…")
        Budget.stop()
        if (p.plat == "windows") Core.send(p, Proto.obj("t" to "race_stop"))
        else PhoneSwitch.abortAll(p)
        running.value = false
        line("Stopped.")
    }

    fun tooOld(p: Peer) = p.version.isNotEmpty() && !Turn.knows5(p)
    fun updateFirst(p: Peer) = "Update Velox on ${p.name} first: its version tests in another way, and the numbers couldn't be compared"

    /** [nested]: a test that belongs to a file ("Test first"): the file has both devices already. */
    fun startTest(p: Peer, route: String, ready: Boolean = false, nested: Boolean = false, turn: String = "") {
        // It couldn't copy like a file, and nothing measured the old way is shown (v0.2.5.5).
        if (tooOld(p)) { Dbg.log("test", "no test with ${p.name}: it runs Velox ${p.version}"); p.add(InfoEvent(updateFirst(p))); return }
        if (running.value || turn.isEmpty() && queued.value != null) return
        // Connected, and accepted on both sides (v0.2.5.1): then it starts, never before.
        if (!ready && (p.control == null || !Trust.isOpen(p))) {
            LiveTest.end(); peer = p; running.value = true; lines.value = emptyList(); stamped.value = emptyList(); linesFor = p.id
            thread(isDaemon = true) {
                var said = ""
                if (p.control == null && p.online) { line("Connecting to ${p.name}…", mirror = false); Core.awaitControl(p, 8_000) }
                val there = p.control != null
                val ok = if (there) Trust.awaitOpen(p, "a speed test", { running.value }, 180_000) { if (it != said) { said = it; line(it, mirror = false) } } else p.btHeard || p.plat == "windows"
                val stopped = !running.value
                running.value = false
                if (stopped) return@thread
                if (ok) startTest(p, route, ready = true, nested = nested)
                else line(if (there) "${p.name} hasn't accepted this phone yet: the test didn't start" else "${p.name} can't be reached. Is Velox open on it?", mirror = false)
            }
            return
        }
        // First come, first served (v0.2.5.4): anything that runs on either device runs to its end first.
        if (p.plat != "windows" && !nested && turn.isEmpty()) {
            val id = java.util.UUID.randomUUID().toString()
            thread(isDaemon = true, name = "velox-test-turn") {
                Dbg.with(p); queued.value = p.id to ""
                val got = Turn.take(p, "test", id, now(), "speed test with ${p.name}", { queued.value?.first == p.id }) { if (queued.value != null) queued.value = p.id to it }
                val mine = queued.value?.first == p.id; queued.value = null
                if (got == "yes" && mine) startTest(p, route, ready = true, turn = id) else Turn.done(p, id)
                if (got == "gone") { linesFor = p.id; line("${p.name} is gone: the test didn't start", mirror = false) }
            }
            return
        }
        peer = p
        Auto.place()        // where this test is: it may end off the router (v0.2.5)
        startedAt = now(); limitSecs = (LIMIT_MS / 1000).toInt()
        race.value = null; result.value = null; lines.value = emptyList(); stamped.value = emptyList(); linesFor = p.id
        limitSecs = 0
        Quiet.touch()
        if (p.plat != "windows") {
            // Two phones: this phone runs the test itself (Router, Wi-Fi Direct and phone hotspot): a deep test.
            running.value = true
            // A numbered divider before every test, so logs show where each one starts.
            val pr = Core.ctx.prefs(); val n = pr.getInt("test_no", 0) + 1; pr.edit().putInt("test_no", n).apply()
            val what = if (route == "all") "All routes" else "${label(route)} only"
            line("${Logs.DIVIDER} Test $n · ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())} · $what ${Logs.DIVIDER}")
            thread(isDaemon = true) {
                Dbg.with(p); Budget.start(if (route == "current") LIMIT_MS else DEEP_MS)
                if (route != "current") Budget.idle(IDLE_MS)
                try { PhoneSwitch.runTest(p, route) }
                catch (e: OutOfTime) { line(when (e.message) { "stopped" -> "Stopped."; "stalled" -> "Nothing happened for 20 s: the test ended"; else -> "The test reached its 10-minute safety limit" }); LiveTest.end() }
                catch (e: Exception) { line("Test failed: ${e.message}") }
                // Behind the last log lines, in the same queue: it can't get there before them, or get lost (v0.2.3).
                finally { Budget.finish(); running.value = false; etaAt = 0; Core.mirrorMsg(p, Proto.obj("t" to "test_end")); if (turn.isNotEmpty()) Turn.done(p, turn) }
            }
            return
        }
        running.value = true
        thread(isDaemon = true) {
            if (p.control == null && !p.online && p.btNearby) {
                line("${p.name} is only nearby over Bluetooth. Tap Connect first (or press Test on the PC): the test then runs over Bluetooth-made links.")
                running.value = false; return@thread
            }
            if (p.control == null) line("Connecting to ${p.name}…")
            if (!Core.awaitControl(p, 20_000)) { line("Could not reach ${p.name}. Is Velox open on it?"); running.value = false; return@thread }
            // An open Wi-Fi Direct or hotspot link isn't "no router": the test closes it first and uses the router.
            if (p.route != "router" && p.activeRoute == null) line("No shared router: the PC will test each route by setting it up over Bluetooth. The connection drops between tests and comes back.")
            line(if (route == "all") "Asking ${p.name} to test every route…" else "Asking ${p.name} to test ${label(route)}…")
            if (!Core.send(p, Proto.obj("t" to "race_start", "routes" to if (route == "all") JSONArray(listOf("router", "hotspot", "direct")) else JSONArray(listOf(route)),
                    "deep" to (route != "all")))) { line("Not connected."); running.value = false; return@thread }
            // The PC runs a deep test too: wait while its progress shows (a line in the last 60 s), 6.5 minutes at most.
            val until = now() + DEEP_MS + 30_000
            var lastSeen = now(); var n = stamped.value.size; var end = until
            while (now() < end && running.value && race.value == null && now() - lastSeen < 60_000) {
                Thread.sleep(250)
                if (stamped.value.size != n) { n = stamped.value.size; lastSeen = now() }
                // Someone is being asked to join a network: this clock stands still, as everywhere else.
                if (Routes.waitingForUser() || queued.value?.first == p.id) { lastSeen = now(); end += 250 }
            }
            if (queued.value?.first == p.id) queued.value = null
            if (race.value == null && running.value) { line("No result from ${p.name} in time."); running.value = false }
            etaAt = 0
        }
    }

    fun best(r: JSONObject): Double {
        var b = 0.0
        for (k in listOf("up", "down")) r.optJSONObject(k)?.let { o -> o.keys().forEach { b = maxOf(b, o.optDouble(it)) } }
        return b
    }

    private fun verdict(r: JSONObject): String {
        val net = best(r)
        val disk = r.optDouble("diskWrite") * 8
        val links = listOfNotNull(r.optJSONObject("myLink")?.optInt("linkMbps"), r.optJSONObject("peerLink")?.optInt("linkMbps")).filter { it > 0 }
        val link = links.minOrNull() ?: 0
        return when {
            disk in 1.0..net -> "Bottleneck: this phone's storage"
            RouterLimit.limit() > 0 && net <= RouterLimit.limit() * 1.3 -> RouterLimit.line()
            link > 0 && net < link * 0.35 -> "Network: ${mb(net)} (well under what the Wi-Fi links could carry)"
            else -> "Network: ${mb(net)}"
        }
    }

    fun fmt(d: Double) = if (d >= 100) "%.0f".format(d) else "%.1f".format(d)
    /** A test's number on the screen (v0.2.5.5): whole, under 10 with one decimal. Mbit/s in; the log keeps the decimals. */
    fun whole(mbps: Double) = "${short(mbps / 8)} MB/s"
    fun short(mbs: Double) = if (mbs >= 9.95) "%.0f".format(mbs) else "%.1f".format(mbs)
    /** Everything on screen is in megabytes per second (speeds are measured in megabits). */
    fun mb(mbps: Double) = "${fmt(mbps / 8)} MB/s"
    /** "45.2 s" under a minute, "3 min 20 s" under an hour, "1 h 05 min" after that. */
    fun dur(ms: Long): String {
        if (ms < 60_000) return "%.1f s".format(ms / 1000.0)
        val s = ms / 1000
        if (s < 3600) return "${s / 60} min ${s % 60} s"
        return "${s / 3600} h %02d min".format(s % 3600 / 60)
    }
    /** A Wi-Fi link rate as the most it could carry, in MB/s. */
    fun link(mbps: Int) = "link up to ${fmt(mbps / 8.0)} MB/s"
}

fun Context.prefs() = getSharedPreferences("velox", Context.MODE_PRIVATE)
