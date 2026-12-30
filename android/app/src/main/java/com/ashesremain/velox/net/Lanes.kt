package com.ashesremain.velox.net

import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import javax.net.SocketFactory
import kotlin.concurrent.thread

/** This Velox can carry one file over two links at once, and says which pieces it has when one of them dies (0.2.5). */
val Peer.lanes: Boolean get() = version.isNotEmpty() && !Logs.newerThan("0.2.5", version)

/**
 * One way a running file goes: the router, or the faster link that takes over from it. Everything that can go wrong with a
 * link stays with the link: its streams end, its pieces are asked for again, and the file goes on over the other one.
 */
class Lane(val no: Int, val route: String, val ip: String, val factory: SocketFactory, val streams: Int) {
    val conns: MutableSet<Proto.Conn> = ConcurrentHashMap.newKeySet()
    /** The pieces given to this link. What of them arrived is only known once it ended well, or by asking. */
    val sent = ConcurrentLinkedQueue<LongArray>()
    val running = AtomicInteger(streams)
    /** Streams with something to do (not only waiting for pieces that may come back from the other link). */
    val busy = AtomicInteger(streams)
    val writing = AtomicInteger(0)
    val bornAt = now()
    /** When the network last took bytes. */
    @Volatile var at = now()
    /** The other device got a whole piece over it. */
    @Volatile var proven = no == 0
    @Volatile var dead = false

    /**
     * Lets go of this link with everything still queued in it (v0.2.5.3). An ordinary close hands the queue on: up to 48 MB went
     * out over the router after a file had moved, in the same air as the new link (seen 27 Dec: 13 MB/s on a link that does 60).
     */
    fun cut() { for (c in conns) { try { c.socket.setSoLinger(true, 0) } catch (_: Exception) {}; c.close() } }
}

/** One try at sending a job: its pieces, and the links they go over. */
class Attempt(
    val p: Peer, val job: OutgoingJob, val chunk: Int, val no: Int,
    val chunks: ConcurrentLinkedQueue<LongArray>, private val remaining: ConcurrentHashMap<Int, AtomicInteger>,
    /** The receiver's "it's all here". */
    private val done: CompletableFuture<JSONObject>
) {
    val ev = job.ev
    val list = CopyOnWriteArrayList<Lane>()
    private val readers = ConcurrentHashMap<Int, Sender.Reader>()
    private val asking = AtomicInteger(0)
    private val lock = Object()
    /** Over, whatever the reason; [why] is set when it didn't end by itself. */
    @Volatile var over = false; private set
    @Volatile var why = ""; private set
    /** Reading the file itself failed: another link doesn't help. */
    @Volatile var source = false; private set
    @Volatile var pausedStop = false; private set
    @Volatile private var ended = false

    private fun wake() = synchronized(lock) { lock.notifyAll() }
    private fun delivered() = done.isDone && done.getNow(null)?.optBoolean("ok") == true

    /** Sends everything over the first link (and whatever joins it). Returns when nothing runs any more. */
    fun run(first: Lane) {
        start(first)
        thread(isDaemon = true, name = "velox-watchman") { Dbg.with(p); watch() }
        synchronized(lock) { while (list.any { it.running.get() > 0 } || asking.get() > 0) lock.wait(250) }
        ended = true
        for (r in readers.values) r.close()
        // Every stream ended well, and there are pieces nobody took: a link went away at the very end.
        if (!over && !pausedStop && !ev.paused && chunks.isNotEmpty() && !delivered()) broke("the link ended before the file")
    }

    private fun start(l: Lane) {
        list += l
        repeat(l.streams) {
            thread(isDaemon = true) {
                Dbg.with(p)
                try { stream(l) } catch (e: Throwable) {
                    if (e !is java.io.IOException && e !is SourceError) Dbg.log("send", android.util.Log.getStackTraceString(e).take(3000))
                    if (e is SourceError) { source = true; broke(e.message ?: e.toString()) } else lost(l, e.message ?: e.javaClass.simpleName)
                } finally { l.running.decrementAndGet(); wake() }
            }
        }
    }

    /**
     * The file goes over [ip] too, and once a piece has arrived there, only there. No stop and no new offer. "" when it did,
     * else why not (then nothing has changed).
     */
    fun add(route: String, ip: String, factory: SocketFactory): String {
        val l = synchronized(this) {
            if (over || ended || ev.paused) return "the file isn't running right now"
            if (list.any { !it.dead && it.running.get() > 0 && it.ip == ip }) return ""
            Lane((list.maxOfOrNull { it.no } ?: 0) + 1, route, ip, factory, Tuning.fit(Tuning.pick(job.items, route, p.id).first, chunk)).also { start(it) }
        }
        while (!l.proven && !l.dead && !over && !ended) Thread.sleep(50)
        return if (l.proven || delivered() || ended && !over) "" else if (l.dead) "no data got through on it" else why.ifEmpty { "the file stopped" }
    }

    /** The other device has a whole piece from link [n]: the others are let go of at once, and what they still held goes over [n]. */
    fun arrived(n: Int) {
        val l = list.firstOrNull { it.no == n } ?: return
        if (l.proven || l.dead || over) return
        l.proven = true
        ev.route = l.route; ev.streams = l.streams; ev.how = howText(p, l.route)
        asking.incrementAndGet()        // the new link's streams don't end while the old ones' pieces are on their way back
        val old = synchronized(this) { list.filter { it !== l && !it.dead }.onEach { it.dead = true } }
        for (o in old) o.cut()
        ev.settleAt = now() + Pace.SETTLE_MS
        Dbg.log("xfer", "${p.nameOf(l.route)} carries ${ev.title} now, without a stop (${SpeedState.fmt((now() - l.bornAt) / 1000.0)} s after it joined)")
        if (ev.moveAct == "skip") Mover.note(p, ev, "On ${if (p.asWifi && l.route == "direct") "Hotspot" else p.nameOf(l.route)}", "")      // it said "setting it up" for 13 s more (v0.2.5.6)
        Hop.log(p); Core.tick.value = now()
        for (o in old) missing(o, "")
        asking.decrementAndGet(); wake()
    }

    private fun buffer(c: Proto.Conn, bytes: Int) { if (!Proto.autoBuffers) try { c.socket.sendBufferSize = bytes } catch (_: Exception) {} }
    /** The router's streams hold little while a faster link is being set up, so there's little to throw away when it's there (v0.2.5.3). */
    fun thin(on: Boolean) { for (l in list) if (l.route == "router") for (c in l.conns) buffer(c, if (on) Sender.THIN else Proto.SOCK_BUF) }

    /** This try is over (the link broke, on this side or the other). */
    fun broke(reason: String) {
        synchronized(this) { if (over || ended) return; over = true; why = reason }
        for (l in list) for (c in l.conns) c.close()
        wake()
    }

    /** One link died. Another one still runs: the file goes on there, with the pieces that didn't arrive. */
    private fun lost(l: Lane, reason: String) {
        asking.incrementAndGet()
        try { lostNow(l, reason) } finally { asking.decrementAndGet(); wake() }
    }
    private fun lostNow(l: Lane, reason: String) {
        synchronized(this) { if (l.dead || over || ended) return; l.dead = true }
        for (c in l.conns) c.close()
        if (delivered() || ev.paused || pausedStop || ev.cancelled) { wake(); return }
        val others = list.filter { it !== l && !it.dead && it.running.get() > 0 }
        if (others.isEmpty() || !p.lanes) { broke(reason); return }
        Dbg.log("xfer", "${p.nameOf(l.route)} stopped carrying ${ev.title} ($reason): going on over ${p.nameOf(others[0].route)}")
        ev.turns += 2
        if (l.proven && ev.route == l.route) { ev.settleAt = now() + Pace.SETTLE_MS; ev.route = others[0].route; ev.how = howText(p, ev.route) }
        missing(l, reason)
    }

    /** What didn't arrive over [l] goes back in the queue, once none of its streams holds a piece any more. */
    private fun missing(l: Lane, reason: String) {
        asking.incrementAndGet()
        thread(isDaemon = true) {
            Dbg.with(p)
            try {
                val until = now() + 20_000
                while (l.running.get() > 0 && now() < until) Thread.sleep(20)
                Thread.sleep(200)           // what had arrived over there is being written
                if (over || delivered() || ev.paused || pausedStop || ev.cancelled) return@thread
                val have = have() ?: have()
                if (have == null) broke("${reason.ifEmpty { "the link changed" }}, and ${p.name} doesn't say what arrived") else again(l, have)
            } catch (e: Throwable) { broke(e.message ?: e.toString()) } finally { asking.decrementAndGet(); wake() }
        }
    }

    /** What has arrived, piece by piece, from the other device. */
    private fun have(): JSONObject? {
        val f = CompletableFuture<JSONObject>(); val k = "have:${ev.xfer}"
        Core.pending[k] = f
        try { return if (!Core.send(p, Proto.obj("t" to "xfer_have", "xfer" to ev.xfer))) null else try { f.get(4, TimeUnit.SECONDS) } catch (_: Exception) { null } } finally { Core.pending.remove(k, f) }
    }

    private fun again(l: Lane, have: JSONObject) {
        if (have.optBoolean("gone")) { broke("${p.name} has stopped receiving it"); return }
        val whole = HashSet<Int>(); have.optJSONArray("skip")?.let { for (i in 0 until it.length()) whole += it.getInt(i) }
        val h = have.optJSONObject("have") ?: JSONObject()
        val got = HashMap<Int, HashSet<Long>>()
        for (k in h.keys()) { val a = h.getJSONArray(k); got[k.toInt()] = (0 until a.length()).mapTo(HashSet()) { a.getLong(it) } }
        var n = 0
        while (true) {
            val ck = l.sent.poll() ?: break
            val i = ck[0].toInt()
            if (i in whole || got[i]?.contains(ck[1] / chunk) == true) continue
            remaining[i]?.incrementAndGet(); ev.done.addAndGet(-ck[2]); chunks.add(ck); n++
        }
        if (n > 0) Dbg.log("xfer", "$n pieces didn't arrive over ${p.nameOf(l.route)}: sent again")
    }

    /** Nothing goes through for 5 s: the link is closed, never waited for (v0.2.5; before, a dead one held a file for minutes). */
    private fun watch() {
        var conf = ev.confirmed.get(); var confAt = now(); var pausedAt = 0L
        while (!ended && !over) {
            Thread.sleep(if (ev.paused) 100 else 500)
            // Pause (v0.2.5.3): a second to end well, then the streams go with their queues. Before, 70 MB still went out after it.
            // What's lost with them comes again after Resume.
            if (ev.paused || pausedStop) {
                if (pausedAt == 0L) pausedAt = now()
                if (now() - pausedAt > 1_000) { pausedStop = true; for (l in list) if (l.running.get() > 0) l.cut() }
            } else pausedAt = 0L
            // The end of a file: all of it is in Android's own buffer, nothing writes any more, and a dead link would go unnoticed.
            // What counts then is what the other device says it has (seen on the PC's run-through: 43 s of nothing).
            val c = ev.confirmed.get(); if (c != conf || ev.paused || asking.get() > 0) { conf = c; confAt = now() }
            val live = list.filter { !it.dead && it.running.get() > 0 }
            if (live.isNotEmpty() && chunks.isEmpty() && live.all { it.writing.get() == 0 && now() - it.at > 8_000 } && now() - confAt > 8_000 && !delivered()) {
                for (l in live) lost(l, "the last pieces didn't arrive for ${(now() - confAt) / 1000} s"); confAt = now(); continue
            }
            for (l in list) {
                if (l.dead || l.running.get() == 0) continue
                val quiet = now() - l.at
                // A new link while another one carries the file: nothing is lost by waiting, and some need seconds before anything flows
                // (v0.2.5.6; 30 Dec: closed after 5 s, and the first data came 2 s later). 15 s from its first second.
                // Only as long as the other one really has something to carry: at the end of a file what this one holds is waited for.
                if (!l.proven && now() - l.bornAt < 15_000 && !chunks.isEmpty() && list.any { it !== l && !it.dead && it.running.get() > 0 && now() - it.at < 3_000 }) continue
                if (l.writing.get() > 0 && quiet > 5_000) {
                    // A slow storage over there can hold everything up for a moment: if Velox still answers on that link, 20 s.
                    // (Not for a new link that hasn't brought anything yet: the other one is waiting for its pieces.)
                    if (!ev.paused && l.proven && quiet < 20_000 && Speed.probe(l.ip, l.factory) == null) continue
                    if (l.writing.get() > 0 && now() - l.at > 5_000) lost(l, "nothing got through for ${(now() - l.at) / 1000} s")
                } else if (!l.proven && (now() - l.bornAt > 6_000 && quiet > 3_000 || now() - l.bornAt > 45_000)) lost(l, "no data on it after ${(now() - l.bornAt) / 1000} s")
            }
        }
    }

    /** Pieces may still come back from the other link: this one waits for them instead of ending. */
    private fun mayComeBack(l: Lane) = asking.get() > 0 || list.any { it !== l && !it.dead && it.busy.get() > 0 }

    private fun stream(l: Lane) {
        val c = Proto.connect(l.ip, Proto.KIND_DATA, Proto.obj("xfer" to ev.xfer, "from" to Core.myId, "try" to no, "lane" to l.no), l.factory)
        l.conns += c; l.at = now()
        if (l.route == "router" && Sender.isThin(p)) buffer(c, Sender.THIN)
        var idle = false
        fun word(w: Long) { c.out.writeInt(w.toInt()); c.out.writeLong(0); c.out.writeInt(0); c.out.writeInt(0); c.out.flush() }
        // Memory runs low: this stream bows out (its piece goes back in the queue) while others carry on.
        fun bowOut(ck: LongArray?): Boolean {
            if (l.running.get() <= 1) return false
            ck?.let { chunks.add(it) }
            Dbg.log("send", "memory is low: one stream less")
            word(Proto.END_INDEX); c.socket.shutdownOutput(); return true
        }
        try {
            if (l.dead || over) return
            val raw = c.socket.getOutputStream()
            val bb = try { ByteBuffer.allocate(chunk) } catch (e: OutOfMemoryError) { if (bowOut(null)) return else throw e }
            val crc = CRC32()
            while (true) {
                if (over || l.dead || ev.cancelled) return
                if (ev.paused || pausedStop) {
                    // Tell the receiver this stream ends because of a pause (not an error), then stop.
                    pausedStop = true
                    word(Proto.PAUSE_INDEX); c.socket.shutdownOutput()
                    if (!goodbye(c, l, 1_000)) try { c.socket.setSoLinger(true, 0) } catch (_: Exception) {}
                    return
                }
                val ck = chunks.poll()
                if (ck == null) {
                    if (!idle) { idle = true; l.busy.decrementAndGet() }
                    if (!mayComeBack(l)) break
                    Thread.sleep(30); continue
                }
                if (idle) { idle = false; l.busy.incrementAndGet() }
                val idx = ck[0].toInt(); val off = ck[1]; val len = ck[2].toInt()
                val t0 = System.nanoTime()
                try {
                    val r = readers[idx] ?: synchronized(readers) { readers.getOrPut(idx) { Sender.Reader(job.items[idx]) } }
                    bb.clear()
                    var pos = off
                    // Read in 256 KB slices: a FileChannel read into a heap buffer makes a hidden copy as big as the
                    // request, per thread (this doubled memory in v0.1.23 and crashed at 16 streams × 8 MB).
                    while (bb.position() < len) {
                        bb.limit(minOf(len, bb.position() + SLICE))
                        val n = r.ch.read(bb, pos)
                        if (n < 0) throw SourceError("${job.items[idx].path} got shorter while sending")
                        pos += n
                    }
                    crc.reset(); crc.update(bb.array(), 0, len)
                } catch (e: OutOfMemoryError) { if (bowOut(ck)) return else throw e }
                catch (e: SourceError) { throw e }
                catch (e: Exception) {
                    if (over || l.dead) { chunks.add(ck); return }
                    throw SourceError(if (e is SecurityException) "Android no longer lets Velox read ${job.items[idx].path} (a shared file is only readable while Velox stays open): share it again" else "can't read ${job.items[idx].path} (${e.message ?: e.javaClass.simpleName})")
                }
                val t1 = System.nanoTime()
                l.sent += ck; ev.done.addAndGet(len.toLong())
                l.at = now(); l.writing.incrementAndGet()
                try {
                    Pieces.write(c, raw, idx, off, bb.array(), len, crc.value) { l.at = now() }
                } finally { l.writing.decrementAndGet() }
                ev.diskNs.addAndGet(t1 - t0); ev.netNs.addAndGet(System.nanoTime() - t1)
                if (remaining[idx]?.decrementAndGet() == 0) readers.remove(idx)?.close()
            }
            word(Proto.END_INDEX); c.socket.shutdownOutput()
            // Its last bytes are there when the receiver closes the connection.
            goodbye(c, l, 30_000)
        } finally { if (!idle) l.busy.decrementAndGet(); l.conns -= c; c.close() }
    }

    /** Waits until the other side has read everything and closes. */
    private fun goodbye(c: Proto.Conn, l: Lane, ms: Long): Boolean {
        c.socket.soTimeout = minOf(1000L, ms).toInt()
        val until = now() + ms
        while (now() < until && !l.dead && !over) {
            try { if (c.inp.read() < 0) return true } catch (_: java.net.SocketTimeoutException) { if (delivered()) return true }
            catch (_: java.io.IOException) { return false }
        }
        return false
    }
}
