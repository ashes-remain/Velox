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
            var total = 0L
            var first = 0L
            while (true) {
                val n = c.inp.read(buf)
                if (n < 0) break
                if (first == 0L) first = System.nanoTime()
                total += n
            }
            val end = System.nanoTime()
            var micros = if (first == 0L) 0 else (end - first) / 1000
            clock(params.optString("run"))?.let { k -> synchronized(k) {
                if (first != 0L) { if (k.first == 0L || first < k.first) k.first = first; if (end > k.last) k.last = end; micros = (k.last - k.first) / 1000 }
            } }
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

    /**
     * Measures one route. Quick (the race): with a known best stream count for the route, one 2 s run each way;
     * otherwise 4 and 8 streams for 1 s, then 2 s with the better. Deep (one route picked): 1, 2, 4, 8 streams, 3 s.
     */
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

    fun measure(ip: String, route: String, deep: Boolean, label: String, factory: SocketFactory = SocketFactory.getDefault(), peerId: String = ""): Triple<Double, Double, Int> {
        thrownOut = ""; about = false; low = null
        val own = try { java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.map { it.hostAddress } } catch (_: Exception) { emptyList() }
        if (ip in own || ip.startsWith("127.")) { SpeedState.line("$label: skipped ($ip is this device itself)"); return Triple(0.0, 0.0, 8) }
        Dbg.log("test", "$label: measured on $ip")
        val r = measureRaw(ip, route, deep, label, factory, peerId)
        val link = Platform.linkInfo().optInt("linkMbps")
        val top = maxOf(r.first, r.second)
        if (link > 0 && top > link * 1.2 && route != "direct" && route != "hotspot" || top > 4000.0) {
            thrownOut = if (route != "direct" && route != "hotspot" && link > 0) "impossible result thrown out (${SpeedState.fmt(top / 8)} MB/s on a ${SpeedState.fmt(link / 8.0)} MB/s link)"
                else "impossible result thrown out (${SpeedState.fmt(top / 8)} MB/s; over 500 MB/s isn't possible here)"
            SpeedState.line("$label: $thrownOut")
            return Triple(0.0, 0.0, r.third)
        }
        return r
    }

    private fun measureRaw(ip: String, route: String, deep: Boolean, label: String, factory: SocketFactory = SocketFactory.getDefault(), peerId: String = ""): Triple<Double, Double, Int> {
        var best = -1.0; var up = 0.0; var down = 0.0; var bestN = 8
        val saved = Core.ctx.prefs().getInt("bs2_${peerId}_$route", 0)
        // Measured the way transfers run: 8 streams (more if a test proved more), for a few seconds each way, so the
        // result is the steady speed, not a 2-second sprint. A link that gives nothing is dead and skipped.
        // Measured the way transfers run: always 8 streams in a quick test (old "best" counts were often noise).
        val first = 8
        // A deep test's first round only warms the link up: 2 s each way (v0.2.3; was 3-4).
        val secs0 = if (deep) 2 else if (route == "router") 3 else 4
        // A new link starts slow (Wi-Fi rate, TCP ramp-up): a warm-up second first, not counted. Before calling a
        // link dead, knock a few times and log exactly why it doesn't answer.
        if (route != "router") {
            var why = probe(ip, factory)
            var tries = 1
            while (why != null && tries < 4 && !Budget.over()) { Budget.sleep(1000); why = probe(ip, factory); tries++ }
            if (why != null) {
                Dbg.log("test", "$label: no answer from $ip after $tries tries: $why")
                if (Budget.active) { SpeedState.line("$label: no data gets through ($why); skipping"); return Triple(0.0, 0.0, first) }
            }
            // A link joined a moment ago often needs a few seconds before data flows: settle, then knock once more.
            // (It answered at the first knock: no warm-up second.)
            if (tries > 1 && upload(ip, 1, first, factory) <= 0 && Budget.active && !Budget.over()) {
                SpeedState.line("$label: settling in…")
                Budget.sleep(3000)
                upload(ip, 1, first, factory)
            }
        }
        SpeedState.line("$label: measuring upload, then download (about ${secs0 * 2 + 2} s)…")
        val u0 = upload(ip, secs0, first, factory)
        if (u0 <= 0 && Budget.active) { SpeedState.line("$label: no data gets through; skipping"); return Triple(0.0, 0.0, first) }
        var climbing = false; var prev = 0.0
        val d0 = download(ip, secs0, first, factory) { v -> climbing = prev > 0 && v > prev * 1.15; prev = v }
        if (deep && climbing) { Dbg.log("test", "$label: still speeding up, one second more"); upload(ip, 1, first, factory); download(ip, 1, first, factory) }
        up = u0; down = d0; bestN = first
        // A quick test: this one round is the result (Velox sends with 8 streams unless a deep test proved 16).
        if (!deep) {
            SpeedState.line("$label · $first streams: up ${SpeedState.mb(u0)} / down ${SpeedState.mb(d0)}")
            return Triple(up, down, if (saved == 16 && allow16()) 16 else first)
        }
        // v0.2.4: the first round only warms the link up; one counted round is the result. No comparing of stream counts
        // any more: over 33 tests it measured mostly its own noise. A second round only where it decides something.
        SpeedState.line("$label · warming up: up ${SpeedState.mb(u0)} / down ${SpeedState.mb(d0)}")
        val n = if (route == "router" && allow16()) 16 else 8
        val rounds = mutableListOf<Pair<Double, Double>>()
        for (k in 1..2) {
            if (k == 2 && !decides(route, minOf(rounds[0].first, rounds[0].second))) break
            if (Budget.left() < 7000) break
            val u = upload(ip, 3, n, factory); val d = download(ip, 3, n, factory)
            SpeedState.line("$label · ${if (k == 1) "measured" else "once more, it's close"}: up ${SpeedState.mb(u)} / down ${SpeedState.mb(d)}")
            if (u > 0 || d > 0) rounds += u to d
            if (rounds.isEmpty()) break
        }
        if (rounds.isEmpty()) return Triple(up, down, first)
        up = rounds.map { it.first }.average(); down = rounds.map { it.second }.average()
        if (rounds.size == 2) {
            // Two rounds more than 25 % apart: the result says "about", and Auto counts with the lower one.
            fun apart(a: Double, b: Double) = maxOf(a, b) > minOf(a, b) * 1.25
            about = apart(rounds[0].first, rounds[1].first) || apart(rounds[0].second, rounds[1].second)
            low = minOf(rounds[0].first, rounds[1].first) to minOf(rounds[0].second, rounds[1].second)
        }
        seen += minOf(up, down)
        return Triple(up, down, n)
    }

    /** This test's results so far (the slower direction). */
    private val seen = java.util.concurrent.CopyOnWriteArrayList<Double>()
    @Volatile private var about = false
    @Volatile private var low: Pair<Double, Double>? = null
    fun newTest() { seen.clear(); about = false; low = null }
    /** Marks a result whose two rounds were far apart. */
    fun tag(o: JSONObject) { if (about) { o.put("about", true); low?.let { o.put("low_up", it.first).put("low_down", it.second) } } }
    /** Close to another route's result, or the router close to one of Auto's two lines (30 and 50 MB/s). */
    private fun decides(route: String, v: Double): Boolean {
        fun close(a: Double, b: Double) = maxOf(a, b) < minOf(a, b) * Auto.EQUAL
        return v > 0 && (seen.any { close(it, v) } || route == "router" && (close(v, Auto.SLOW) || close(v, Auto.FINE)))
    }

    /** The other device's Wi-Fi link (band, link speed), or null. */
    fun peerLink(p: Peer): JSONObject? {
        val lf = java.util.concurrent.CompletableFuture<JSONObject>()
        Core.pending["linkinfo:" + p.id] = lf
        Core.send(p, Proto.obj("t" to "linkinfo_req"))
        return try { lf.get(3, TimeUnit.SECONDS).optJSONObject("wifi") } catch (_: Exception) { null } finally { Core.pending.remove("linkinfo:" + p.id) }
    }

    // ---------- client side (results in Mbit/s) ----------
    /**
     * Closes every socket of a measurement a few seconds after it should have ended. A write to a link that died
     * can otherwise block for minutes (this is what made tests hang).
     */
    private fun watchdog(socks: MutableList<java.net.Socket>, ms: Long) = thread(isDaemon = true) {
        val until = now() + ms
        try { while (now() < until && !Budget.stopped) Thread.sleep(100) } catch (_: InterruptedException) { return@thread }
        synchronized(socks) { socks.forEach { try { it.close() } catch (_: Exception) {} } }
    }

    /** Null if Velox on [ip] answers; otherwise why not (refused, timed out, no route…). */
    fun probe(ip: String, factory: SocketFactory = SocketFactory.getDefault()): String? = try {
        factory.createSocket().use { s -> s.connect(java.net.InetSocketAddress(ip, Proto.PORT), 2500) }
        null
    } catch (e: Exception) { e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "") }

    /**
     * How long to wait for the other side's count after sending stops. On a slow link the data still queued in the
     * sockets takes seconds to arrive (seen: a 2.4 GHz hotspot reported as "no data" because 4 s wasn't enough).
     */
    /** Send queue per test stream: plenty for full speed, and a slow link drains it in a second or two. */
    const val TEST_BUF = 1 shl 20
    private const val QUEUED = TEST_BUF.toLong()
    private fun drainMs(): Long = (Budget.left() - 2000).coerceIn(4_000, 20_000)

    fun upload(ip: String, secs: Int, streams: Int, factory: SocketFactory = SocketFactory.getDefault()): Double {
        val bytes = AtomicLong(0); val maxMicros = AtomicLong(0)
        val run = java.util.UUID.randomUUID().toString().take(12)
        // If the other side's count never comes back, what we sent (and for how long) still says the link works.
        val sent = AtomicLong(0); val sentMicros = AtomicLong(0)
        val socks = mutableListOf<java.net.Socket>()
        val drain = drainMs()
        val dog = watchdog(socks, secs * 1000L + drain + 2000)
        val ts = (0 until streams).map {
            thread(isDaemon = true) {
                var w = 0L; var t0 = 0L
                try {
                    val c = Proto.connect(ip, Proto.KIND_SINK, Proto.obj("secs" to secs, "run" to run), factory, 3000)
                    synchronized(socks) { socks += c.socket }
                    try { c.socket.sendBufferSize = TEST_BUF } catch (_: Exception) {}
                    t0 = System.nanoTime()
                    val end = t0 + secs * 1_000_000_000L
                    var tick = t0
                    while (System.nanoTime() < end) {
                        c.out.write(payload); w += payload.size
                        if (System.nanoTime() - tick > 1_000_000_000L) { tick = System.nanoTime(); Budget.progress() }
                    }
                    c.out.flush()
                    c.socket.shutdownOutput()
                    c.socket.soTimeout = drain.toInt()
                    val b = c.inp.readLong(); val us = c.inp.readLong()
                    bytes.addAndGet(b)
                    synchronized(maxMicros) { if (us > maxMicros.get()) maxMicros.set(us) }
                    c.close()
                } catch (_: Exception) {
                    // Minus what socket buffers hold (~8 MB a stream): a dead link that only filled them counts as 0.
                    val real = w - QUEUED
                    if (real > 0 && t0 > 0) { sent.addAndGet(real); val us = (System.nanoTime() - t0) / 1000; synchronized(sentMicros) { if (us > sentMicros.get()) sentMicros.set(us) } }
                }
            }
        }
        ts.forEach { it.join() }
        dog.interrupt()
        if (maxMicros.get() > 0) return bytes.get() * 8.0 / maxMicros.get()
        if (sentMicros.get() > 0 && sent.get() > 0) {
            Dbg.log("test", "upload: the other side's count didn't come back; counting what was sent")
            return sent.get() * 8.0 / sentMicros.get()
        }
        return 0.0
    }

    fun download(
        ip: String, secs: Int, streams: Int, factory: SocketFactory = SocketFactory.getDefault(),
        sampler: ((Double) -> Unit)? = null
    ): Double {
        val bytes = AtomicLong(0)
        val firstAll = AtomicLong(Long.MAX_VALUE); val lastAll = AtomicLong(0)
        val socks = mutableListOf<java.net.Socket>()
        val dog = watchdog(socks, secs * 1000L + drainMs() + 2000)
        val ts = (0 until streams).map {
            thread(isDaemon = true) {
                try {
                    val c = Proto.connect(ip, Proto.KIND_SOURCE, Proto.obj("secs" to secs), factory, 3000)
                    synchronized(socks) { socks += c.socket }
                    c.socket.soTimeout = 4_000
                    val buf = ByteArray(1 shl 20)
                    var tick = System.nanoTime()
                    while (true) {
                        val n = c.inp.read(buf)
                        if (n < 0) break
                        val t = System.nanoTime()
                        firstAll.updateAndGet { minOf(it, t) }; lastAll.updateAndGet { maxOf(it, t) }
                        bytes.addAndGet(n.toLong())
                        if (System.nanoTime() - tick > 1_000_000_000L) { tick = System.nanoTime(); Budget.progress() }
                    }
                    c.close()
                } catch (_: Exception) {}     // what arrived, arrived: it counts, also when the stream ends badly
            }
        }
        if (sampler != null) {
            thread(isDaemon = true) {
                var last = 0L
                while (ts.any { it.isAlive }) {
                    Thread.sleep(1000)
                    val b = bytes.get(); sampler((b - last) * 8.0 / 1_000_000); last = b
                }
            }
        }
        ts.forEach { it.join() }
        dog.interrupt()
        val us = (lastAll.get() - firstAll.get()) / 1000
        return if (bytes.get() <= 0 || us <= 0) 0.0 else bytes.get() * 8.0 / us
    }

    fun tcpRttMs(ip: String, factory: SocketFactory = SocketFactory.getDefault()): Double {
        val samples = (0 until 3).mapNotNull {
            try {
                val t0 = System.nanoTime()
                val c = Proto.connect(ip, Proto.KIND_SOURCE, Proto.obj("secs" to 1), factory, 2000)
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
        why.contains("impossible") -> "impossible"; why.contains("no data") -> "no_data"; else -> "not_set_up"
    }
    /** A result entry in words, for the card. */
    fun words(o: JSONObject): String {
        val n = o.optString("note")
        val w = if (n.isNotEmpty()) " ($n)" else ""
        return when (o.optString("state").ifEmpty { of(o.optBoolean("ok"), n) }) {
            "no_data" -> "set up, but no data got through" + if (n.isEmpty() || n.contains("no data")) "" else w
            "impossible" -> if (n.isNotEmpty()) n else "impossible result thrown out"
            "skipped" -> "skipped$w"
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
    val endurance = MutableStateFlow<List<Double>>(emptyList())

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
    fun testingWith(): String? = if (running.value) peer?.id else remote.value?.takeIf { now() - remoteAt < 30_000 }

    fun line(s: String, mirror: Boolean = true) {
        keep(s); Dbg.log("test", s)
        Budget.progress()
        LiveTest.feed(s)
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
    fun remoteEnded(p: Peer) { Routes.remoteDone(p, "its test ended"); endedAt[p.id] = now(); if (remote.value == p.id) remote.value = null }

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
        val t = if (prefix && running.value) "${p.name}: $s" else s
        keep(t); Dbg.log("test", "${p.name}: $s")
        Budget.progress()
        LiveTest.feed(s, remote = !running.value)
    }

    /** Stop pressed on the card of a test the other device runs. */
    fun stopRemote(p: Peer) {
        Core.send(p, Proto.obj("t" to if (p.plat == "windows") "race_stop" else "test_stop"))
        line("Asked ${p.name} to stop the test", mirror = false)
    }

    private fun historyFile() = File(Core.ctx.filesDir, "speed_history.jsonl")

    fun save(j: JSONObject) { try { historyFile().appendText(j.toString() + "\n") } catch (_: Exception) {} }

    fun historyText(): String = try { historyFile().readText() } catch (_: Exception) { "" }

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
        line(if (w.isEmpty()) "Race finished: no working route" else if (one) "Done: ${label(w)} measured" else j.optString("verdict").takeIf { "about the same" in it || " · " in it && "→" in it } ?: "Fastest route: ${label(w)}")
        LiveTest.end()
        // The results stay in the chat (both devices), with the whole log behind a tap.
        if (route1(j) != "current") Mover.forget(p)
        val card = ResultEvent.from(j, lines.value, p, there = p.plat == "windows")
        Auto.learn(p, card.data); p.add(card)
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
    fun leftText(): String { val s = ((etaAt - now()) / 1000).coerceAtLeast(0); return if (etaAt == 0L) "" else if (s < 45) "nearly done" else "about ${(s + 30) / 60} min left" }
    fun part(): Float { val a = (now() - startedAt).coerceAtLeast(0); val l = (etaAt - now()).coerceAtLeast(4_000); return if (startedAt == 0L) 0f else (a.toFloat() / (a + l)).coerceIn(0f, 0.97f) }
    @Volatile var limitSecs = 0

    /** The Stop button: ends the test now and undoes what it set up. */
    fun stop(p: Peer) {
        if (!running.value) return
        line("Stopping…")
        Budget.stop()
        if (p.plat == "windows") Core.send(p, Proto.obj("t" to "race_stop"))
        else PhoneSwitch.abortAll(p)
        running.value = false
        line("Stopped.")
    }

    fun startTest(p: Peer, route: String) {
        if (running.value) return
        // A new device has to accept this phone first (v0.2.4).
        if (p.control != null && p.control?.gate != "open") {
            peer = p; running.value = true; lines.value = emptyList(); stamped.value = emptyList(); linesFor = p.id
            thread(isDaemon = true) {
                var said = ""
                val ok = Trust.awaitOpen(p, "a speed test", { running.value }, 180_000) { if (it != said) { said = it; line(it, mirror = false) } }
                running.value = false
                if (ok) startTest(p, route) else line("${p.name} hasn't accepted this phone yet", mirror = false)
            }
            return
        }
        peer = p
        startedAt = now(); limitSecs = (LIMIT_MS / 1000).toInt()
        if (route == "router" && p.plat == "windows") { runFull(p); return }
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
                Budget.start(if (route == "current") LIMIT_MS else DEEP_MS)
                if (route != "current") Budget.idle(IDLE_MS)
                try { PhoneSwitch.runTest(p, route) }
                catch (e: OutOfTime) { line(when (e.message) { "stopped" -> "Stopped."; "stalled" -> "Nothing happened for 20 s: the test ended"; else -> "The test reached its 10-minute safety limit" }); LiveTest.end() }
                catch (e: Exception) { line("Test failed: ${e.message}") }
                // Behind the last log lines, in the same queue: it can't get there before them, or get lost (v0.2.3).
                finally { Budget.finish(); running.value = false; etaAt = 0; Core.mirrorMsg(p, Proto.obj("t" to "test_end")) }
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
                if (Routes.waitingForUser()) { lastSeen = now(); end += 250 }
            }
            if (race.value == null && running.value) { line("No result from ${p.name} in time."); running.value = false }
            etaAt = 0
        }
    }

    fun runFull(p: Peer) {
        if (running.value) return
        peer = p
        running.value = true; result.value = null; lines.value = emptyList()
        thread(isDaemon = true) {
            try {
                if (!Core.awaitControl(p, 20_000)) throw IllegalStateException("could not reach ${p.name}")
                val ip = p.ip ?: throw IllegalStateException("No address")
                val r = JSONObject()
                r.put("kind", "full"); r.put("peer", p.name); r.put("at", now()); r.put("route", p.route)
                val f = p.factory()
                line("Measuring latency…")
                val pings = (0 until 10).mapNotNull { Core.ping(p) }.sorted()
                r.put("rttMs", if (pings.isEmpty()) -1.0 else pings[pings.size / 2] / 1000.0)
                r.put("myLink", Platform.linkInfo())
                val lf = java.util.concurrent.CompletableFuture<JSONObject>()
                Core.pending["linkinfo:" + p.id] = lf
                Core.send(p, Proto.obj("t" to "linkinfo_req"))
                r.put("peerLink", try { lf.get(3, TimeUnit.SECONDS).optJSONObject("wifi") } catch (_: Exception) { null })
                Core.pending.remove("linkinfo:" + p.id)
                val up = JSONObject(); val down = JSONObject()
                for (s in listOf(1, 2, 4, 8)) {
                    line("Upload with $s stream${if (s > 1) "s" else ""}…")
                    up.put(s.toString(), Speed.upload(ip, 3, s, f))
                    result.value = JSONObject(r.toString()).put("up", up).put("down", down)
                    line("Download with $s stream${if (s > 1) "s" else ""}…")
                    down.put(s.toString(), Speed.download(ip, 3, s, f))
                    result.value = JSONObject(r.toString()).put("up", up).put("down", down)
                }
                r.put("up", up); r.put("down", down)
                line("Testing this phone's storage…")
                val (w, rd) = Speed.disk(Platform.receiveRoot())
                r.put("diskWrite", w); r.put("diskRead", rd)
                r.put("verdict", verdict(r))
                result.value = r
                save(r)
                line("Done.")
                p.add(InfoEvent("Speed test: best ${mb(best(r))}"))
            } catch (e: Exception) {
                line("Speed test failed: ${e.message}")
            } finally { running.value = false }
        }
    }

    fun runEndurance(p: Peer) {
        if (running.value) return
        running.value = true; endurance.value = emptyList(); lines.value = emptyList()
        thread(isDaemon = true) {
            try {
                val ip = p.ip ?: throw IllegalStateException("No address")
                line("60-second download with 4 streams…")
                val avg = Speed.download(ip, 60, 4, p.factory()) { s -> endurance.value = endurance.value + s }
                val e = endurance.value
                line("Average ${mb(avg)} · min ${mb(e.minOrNull() ?: 0.0)} · max ${mb(e.maxOrNull() ?: 0.0)}")
                save(Proto.obj("kind" to "endurance", "peer" to p.name, "at" to now(), "avg" to avg, "samples" to JSONArray(e)))
            } catch (ex: Exception) { line("Failed: ${ex.message}") } finally { running.value = false }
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
