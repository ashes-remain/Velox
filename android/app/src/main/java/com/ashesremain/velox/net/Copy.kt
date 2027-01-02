package com.ashesremain.velox.net

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import java.util.zip.CRC32
import javax.net.SocketFactory
import kotlin.concurrent.thread

/** How a piece of a file travels, written and read in one place: a real file (Lanes, Transfer) and the speed test use the same lines. */
object Pieces {
    /** Sends one piece. [beat]: the network took some of it. */
    internal inline fun write(c: Proto.Conn, raw: OutputStream, idx: Int, off: Long, a: ByteArray, len: Int, sum: Long, beat: () -> Unit) {
        c.out.writeInt(idx); c.out.writeLong(off); c.out.writeInt(len); c.out.writeInt(sum.toInt()); c.out.flush()
        var o = 0
        while (o < len) { val n = minOf(SLICE, len - o); raw.write(a, o, n); o += n; beat() }
    }
    /** Reads the body of a piece into [buf]; [got] hears of every bit as it arrives. */
    internal inline fun body(inp: DataInputStream, buf: ByteArray, len: Int, got: (Int) -> Unit) {
        var o = 0
        while (o < len) { val n = inp.read(buf, o, len - o); if (n < 0) throw java.io.EOFException(); o += n; got(n) }
    }
}

/**
 * The speed test copies a file (v0.2.5.5, the owner's idea): the same streams, pieces, checksums and buffers as a real one, made up
 * on one side and thrown away on the other. For each route and host 10 seconds one way, then 10 seconds back. The first three don't
 * count; the result is what arrived in the seven after them, divided by the time. Never made longer, never run again.
 */
object Copy {
    const val SECS = 10
    const val WARM = 3

    // ---------------- the sums (no phone needed: tested on their own; the PC has the same ones in Copy.cs) ----------------
    /** [mbps]: what the route carried, Mbit/s. [odd]: why it wasn't steady ("stall", "jump", "falling", "rising"), "" when it was. */
    class Result(val mbps: Double, val odd: String, val secs: List<Double>, val self: Boolean = false)

    /** [secs]: what arrived in each second (any unit), the first three included. */
    fun result(secs: List<Double>): Result {
        val c = secs.drop(WARM); if (c.isEmpty() || c.sum() <= 0) return Result(0.0, "", secs)
        return Result(c.average(), odd(c), secs)
    }
    /** Fixed before it was built: a second under half the middle one; the last three more than 15 % from the first three; more than two over 25 % off. */
    fun odd(c: List<Double>): String {
        if (c.size < 6) return ""
        val s = c.sorted(); val m = if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        if (m <= 0 || s.first() < m / 2) return "stall"
        if (c.count { kotlin.math.abs(it - m) > m * 0.25 } > 2) return "jump"
        val a = c.take(3).average(); val b = c.takeLast(3).average()
        return if (maxOf(a, b) > minOf(a, b) * 1.15) (if (b < a) "falling" else "rising") else ""
    }
    /** What a tap on the yellow mark says. */
    fun words(odd: String): String = when (odd) {
        "stall" -> "The copying almost stopped for a moment, so this number isn't 100 % reliable."
        "jump" -> "The speed kept jumping, so this number isn't 100 % reliable."
        "falling" -> "The speed was still falling at the end, so a long file may be slower."
        "rising" -> "The speed was still rising at the end, so a long file may be faster."
        "self" -> "One of the two devices couldn't keep up, so the route may carry more."
        else -> ""
    }

    // ---------------- the bar, on both devices ----------------
    /** [part] 0 to 1 over both ways, [way] "Red Magic → S9", [mbps] right now. */
    class Bar(val peer: String, val way: String, val part: Float, val mbps: Double, val at: Long = now())
    val bar = MutableStateFlow<Bar?>(null)
    /** The bar of the copy that runs with [p] now; one without news for 5 s is over. */
    fun barOf(b: Bar?, id: String) = b?.takeIf { it.peer == id && now() - it.at < 5_000 }
    private fun show(p: Peer, back: Boolean, mine: Boolean, sec: Double, mbps: Double) {
        bar.value = Bar(p.id, if (mine) "${Core.myName} → ${p.name}" else "${p.name} → ${Core.myName}", ((if (back) 0.5 else 0.0) + (sec / SECS).coerceIn(0.0, 1.0) / 2).toFloat(), mbps)
        Budget.progress()
    }

    // ---------------- the receiving side ----------------
    /** One way of one test, as it arrives. */
    private class Run(val id: String, val p: Peer, val back: Boolean) {
        val first = AtomicLong(0); val bins = AtomicLongArray(SECS); val last = AtomicLong(0)
        val net = AtomicLong(0); val own = AtomicLong(0); val conns: MutableSet<Proto.Conn> = ConcurrentHashMap.newKeySet()
        @Volatile var over = false
        val end = CompletableFuture<JSONObject>()
        /** False: the ten seconds are over. */
        fun got(n: Int): Boolean {
            val t = System.nanoTime(); first.compareAndSet(0L, t); last.set(t)
            val s = ((t - first.get()) / 1_000_000_000L).toInt()
            if (over || s >= SECS) return false
            bins.addAndGet(s.coerceAtLeast(0), n.toLong()); return true
        }
        fun mb(i: Int) = bins.get(i) / 1e6
        fun json() = Proto.obj("t" to "copy_end", "run" to id, "secs" to JSONArray((0 until SECS).map { Math.round(mb(it) * 100) / 100.0 }), "self" to share())
        /** Per cent of the time this device needed for itself and not for the network. */
        fun share() = (own.get() + net.get()).let { if (it <= 0) 0 else (own.get() * 100 / it).toInt() }
    }
    private val runs = ConcurrentHashMap<String, Run>()
    private val asked = ConcurrentHashMap<String, CompletableFuture<JSONObject>>()

    private fun run(id: String, p: Peer, back: Boolean): Run = runs[id] ?: synchronized(runs) { runs.getOrPut(id) {
        runs.entries.removeIf { it.value.over && System.nanoTime() - it.value.last.get() > 120_000_000_000L }
        Run(id, p, back).also { r -> thread(isDaemon = true, name = "velox-copy") { Dbg.with(p); judge(r) } }
    } }

    /** Counts the ten seconds, says how it goes on both devices, and ends it. Nothing for eight seconds: the link carries nothing. */
    private fun judge(r: Run) {
        val born = System.nanoTime()
        while (true) {
            Thread.sleep(250)
            val t = System.nanoTime(); val f = r.first.get()
            if (f == 0L) { if (t - born > 8_000_000_000L) break else continue }
            val s = (t - f) / 1e9
            if (s >= SECS || r.end.isDone) break
            // The last whole second, or what there is of the first one.
            val i = s.toInt(); val v = if (i == 0) (if (s > 0.3) r.mb(0) / s else 0.0) else r.mb(i - 1) * (1 - (s - i)) + r.mb(i)
            show(r.p, r.back, false, s, v * 8)
            Core.send(r.p, Proto.obj("t" to "copy_live", "run" to r.id, "back" to r.back, "s" to s, "v" to v))
        }
        r.over = true
        val j = r.json(); r.end.complete(j)
        Core.send(r.p, j)
        for (c in r.conns) c.close()
    }

    /** One stream of pieces, read the way Receiver.handleData reads a file's, only that nothing is saved. */
    private fun take(c: Proto.Conn, r: Run, max: Int) {
        r.conns += c
        try {
            WifiLocks.movedAt = now()
            val buf = ByteArray(max); val crc = CRC32()
            while (!r.over) {
                val t0 = System.nanoTime()
                val idx = c.inp.readInt().toLong() and 0xFFFFFFFFL; c.inp.readLong(); val len = c.inp.readInt(); val sum = c.inp.readInt().toLong() and 0xFFFFFFFFL
                if (idx == Proto.END_INDEX) break
                if (len < 0 || len > max) break
                var on = true
                Pieces.body(c.inp, buf, len) { n -> on = r.got(n) && on }
                val t1 = System.nanoTime()
                crc.reset(); crc.update(buf, 0, len)
                if (crc.value != sum) Dbg.log("test", "a piece of the test arrived damaged")
                r.net.addAndGet(t1 - t0); r.own.addAndGet(System.nanoTime() - t1)
                if (!on) break
                WifiLocks.movedAt = now()
            }
        } catch (_: Exception) {} finally { r.conns -= c; c.close() }
    }

    // ---------------- the sending side ----------------
    private val made = ByteArray(2 shl 20).also { kotlin.random.Random.nextBytes(it) }
    /** One stream of pieces, sent the way Attempt.stream sends a file's. Ends when the other side has its ten seconds. */
    private fun give(c: Proto.Conn, no: Int, chunk: Int, stop: () -> Boolean, own: AtomicLong, net: AtomicLong) {
        val raw = c.socket.getOutputStream(); val crc = CRC32(); val a = made.copyOf(chunk); var off = no * chunk.toLong()
        val end = System.nanoTime() + (SECS + 2) * 1_000_000_000L
        try {
            while (System.nanoTime() < end && !stop()) {
                val t0 = System.nanoTime()
                crc.reset(); crc.update(a, 0, chunk)
                val t1 = System.nanoTime()
                Pieces.write(c, raw, 0, off, a, chunk, crc.value) { }
                off += chunk; WifiLocks.movedAt = now()
                own.addAndGet(t1 - t0); net.addAndGet(System.nanoTime() - t1)
            }
        } catch (_: Exception) {} finally { try { c.socket.setSoLinger(true, 0) } catch (_: Exception) {}; c.close() }
    }

    // ---------------- the other device's requests ----------------
    fun serveSink(c: Proto.Conn, j: JSONObject) { val p = peer(j) ?: return c.close(); take(c, run(j.optString("run"), p, false), 4 shl 20) }
    fun serveSource(c: Proto.Conn, j: JSONObject) {
        val p = peer(j) ?: return c.close(); val id = j.optString("run")
        give(c, j.optInt("no"), j.optInt("chunk", 2 shl 20).coerceIn(1 shl 16, 4 shl 20), { false }, AtomicLong(), AtomicLong())
        if (id.isEmpty()) Dbg.log("test", "${p.name}: a copy without a number")
    }
    private fun peer(j: JSONObject) = Core.allPeers().firstOrNull { it.id == j.optString("from") }
    /** The other side receives and says how it goes. */
    fun onLive(p: Peer, j: JSONObject) = show(p, j.optBoolean("back"), true, j.optDouble("s"), j.optDouble("v") * 8)
    fun onEnd(j: JSONObject) { asked[j.optString("run")]?.complete(j) }
    fun onAsk(p: Peer, j: JSONObject) { runs[j.optString("run")]?.takeIf { it.end.isDone }?.let { Core.send(p, it.json()) } }

    // ---------------- the leader ----------------
    /** One way: [back] false = this device sends. Null: nothing came through, or the other device never said what arrived. */
    private fun way(p: Peer, ip: String, f: SocketFactory, streams: Int, chunk: Int, back: Boolean, label: String): Result? {
        val id = java.util.UUID.randomUUID().toString().take(12); val end = CompletableFuture<JSONObject>(); asked[id] = end
        val own = AtomicLong(0); val net = AtomicLong(0); val r = if (back) run(id, p, true) else null
        val conns = java.util.concurrent.CopyOnWriteArrayList<Proto.Conn>()
        try {
            show(p, back, !back, 0.0, 0.0)
            repeat(streams) { no ->
                thread(isDaemon = true, name = "velox-copy-$no") {
                    try {
                        val c = Proto.connect(ip, if (back) Proto.KIND_SOURCE else Proto.KIND_SINK, Proto.obj("copy" to true, "run" to id, "from" to Core.myId, "no" to no, "chunk" to chunk), f)
                        conns += c
                        if (r != null) take(c, r, 4 shl 20) else give(c, no, chunk, { end.isDone }, own, net)
                    } catch (e: Exception) { Dbg.log("test", "$label: stream $no: ${e.message}") }
                }
            }
            val until = now() + SECS * 1000L + 9_000
            var j: JSONObject? = null; var said = 0L
            while (j == null && now() < until && !Budget.stopped) {
                j = try { (r?.end ?: end).get(250, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
                // Its word got lost: asked for.
                if (j == null && r == null && now() > until - 6_000 && now() - said > 1_500) { said = now(); Core.send(p, Proto.obj("t" to "copy_q", "run" to id)) }
            }
            r?.over = true
            if (Budget.stopped) throw OutOfTime("stopped")
            if (j == null) { Dbg.log("test", "$label: ${p.name} didn't say what arrived"); return null }
            val a = j.optJSONArray("secs") ?: return null; val secs = (0 until a.length()).map { a.optDouble(it, 0.0) }
            val x = result(secs)
            // Made up fast enough? A device that is busy with itself for more than half of the time was the slow part, not the route.
            val here = if (r != null) r.share() else (own.get() + net.get()).let { if (it <= 0) 0 else (own.get() * 100 / it).toInt() }
            val there = if (r != null) 0 else j.optInt("self")
            val self = maxOf(here, there) > 50
            Dbg.log("test", "$label: ${if (back) p.name else Core.myName} → ${if (back) Core.myName else p.name}, MB/s each second: ${secs.joinToString(" ") { SpeedState.fmt(it) }} · the first $WARM don't count · result ${SpeedState.fmt(x.mbps)}" +
                (if (x.odd.isEmpty()) ", steady" else ", not steady (${x.odd})") + " · $streams streams · busy with itself: ${Core.myName} $here %${if (r == null) ", ${p.name} $there %" else ""}")
            return Result(x.mbps * 8, x.odd.ifEmpty { if (self) "self" else "" }, secs, self)
        } finally { asked.remove(id); for (c in conns) c.close(); if (back || Budget.stopped) bar.value = null }
    }

    /** 10 seconds there, 10 seconds back. Mbit/s; 0 when nothing got through. */
    fun both(p: Peer, ip: String, f: SocketFactory, streams: Int, chunk: Int, label: String): Pair<Result, Result> {
        val none = Result(0.0, "", emptyList())
        try {
            var a = way(p, ip, f, streams, chunk, false, label) ?: none
            if (a.mbps <= 0 && Speed.probe(ip, f) != null) return none to none
            Budget.sleep(300)
            var b = way(p, ip, f, streams, chunk, true, label) ?: none
            // One way missing, or under a tenth of the other one (v0.2.5.6; 30 Dec: 0.4 against 26.6): that's looked at once more.
            val low = minOf(a.mbps, b.mbps); val high = maxOf(a.mbps, b.mbps)
            if (high > 0 && low * 10 < high && Speed.probe(ip, f) == null) {
                val back = b.mbps < a.mbps
                Dbg.log("test", "$label: ${if (low <= 0) "one way wasn't measured" else "one way is under a tenth of the other"}: once more"); Budget.progress(); Budget.sleep(1_000)
                way(p, ip, f, streams, chunk, back, label)?.let { x -> if (back && x.mbps > b.mbps) b = x else if (!back && x.mbps > a.mbps) a = x }
            }
            return a to b
        } finally { bar.value = null }
    }
}
