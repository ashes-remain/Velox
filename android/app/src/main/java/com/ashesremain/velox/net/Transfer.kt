package com.ashesremain.velox.net

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import kotlin.concurrent.thread
import kotlin.math.abs

/** One item to send. [path] is relative, with '/' separators. */
class Src(val path: String, val size: Long, val mtime: Long, val dir: Boolean, val uri: Uri?, val file: File? = null)

class OutgoingJob(val title: String, val items: List<Src>, val ev: TransferEvent)

object Tuning {
    fun pick(items: List<Src>, route: String = "router"): Pair<Int, Int> {
        val prefs = Core.ctx.getSharedPreferences("velox", Context.MODE_PRIVATE)
        val files = items.filter { !it.dir }
        val total = files.sumOf { it.size }
        val avg = if (files.isEmpty()) 0 else total / files.size
        var streams = when {
            total < 8L shl 20 -> 1
            avg < 4L shl 20 -> 2
            else -> 4
        }
        var chunk = if (avg < 4L shl 20) 4 shl 20 else 8 shl 20
        // Best stream count learned by the route race for this route (Windows shares it).
        val learned = prefs.getInt("best_streams_$route", 0)
        if (learned > 0 && total >= 64L shl 20) streams = learned
        val ps = prefs.getInt("lab_streams", 0)
        val pc = prefs.getInt("lab_chunk_mb", 0)
        if (ps > 0) streams = ps
        if (pc > 0) chunk = pc shl 20
        return streams to chunk
    }
}

// ============================== SENDING ==============================
object Sender {
    private val active = ConcurrentHashMap<String, TransferEvent>()
    private val jobs = ConcurrentHashMap<String, Pair<Peer, OutgoingJob>>()
    private val pauseLock = Object()

    /** Pause or resume (from the other side). */
    fun setPaused(xfer: String, on: Boolean) {
        val ev = active[xfer] ?: return
        ev.applyPause(on)
        if (!on) synchronized(pauseLock) { pauseLock.notifyAll() }
    }

    /** The user pressed Pause/Resume on this device (works on both sending and receiving cards). */
    fun userPause(p: Peer, ev: TransferEvent, on: Boolean) {
        if (ev.finished) return
        ev.applyPause(on)
        if (ev.mine) { if (!on) synchronized(pauseLock) { pauseLock.notifyAll() } }
        else Receiver.setPaused(ev.xfer, on)
        Core.send(p, Proto.obj("t" to "pause", "xfer" to ev.xfer, "on" to on))
    }

    /** The user pressed Cancel on this device. */
    fun userCancel(p: Peer, ev: TransferEvent) {
        if (ev.finished) return
        if (!ev.mine) { Receiver.cancel(ev.xfer, notify = true); return }
        val queued = jobs[ev.xfer]
        if (queued != null && active[ev.xfer] == null) {
            p.queue.remove(queued.second)
            jobs.remove(ev.xfer)
            markCancelled(ev, "Cancelled")
            Core.pending[ev.xfer]?.complete(Proto.obj("t" to "reject", "reason" to "Cancelled"))
            return
        }
        ev.cancelled = true
        synchronized(pauseLock) { pauseLock.notifyAll() }
        Core.send(p, Proto.obj("t" to "cancel", "xfer" to ev.xfer))
        markCancelled(ev, "Cancelled")
    }

    /** The other side cancelled. */
    fun cancelRemote(xfer: String, who: String) {
        val ev = active[xfer] ?: jobs[xfer]?.second?.ev ?: return
        ev.cancelled = true
        synchronized(pauseLock) { pauseLock.notifyAll() }
        Core.pending[xfer]?.complete(Proto.obj("t" to "reject", "reason" to "Cancelled by $who"))
        Core.pending["done:$xfer"]?.complete(Proto.obj("ok" to false, "error" to "Cancelled by $who"))
        markCancelled(ev, "Cancelled by $who")
    }

    private fun markCancelled(ev: TransferEvent, msg: String) {
        if (ev.finished) return
        ev.applyPause(false)
        ev.status = msg; ev.finished = true; ev.ok = false; ev.endMs = now()
        History.touch()
    }

    private fun waitIfPaused(ev: TransferEvent) {
        while (ev.paused && !ev.cancelled) synchronized(pauseLock) { pauseLock.wait(500) }
    }

    /** Receiver-confirmed progress, so both devices show the same numbers. */
    fun onProgress(j: JSONObject) {
        active[j.optString("xfer")]?.confirmed?.set(j.optLong("done"))
    }

    fun enqueue(p: Peer, title: String, items: List<Src>) {
        val files = items.filter { !it.dir }
        val ev = TransferEvent(UUID.randomUUID().toString(), true, title, files.sumOf { it.size }, files.size)
        ev.status = "Queued"
        ev.paths = files.take(500).map { it.file?.absolutePath ?: it.uri.toString() }
        p.add(ev)
        val job = OutgoingJob(title, items, ev)
        jobs[ev.xfer] = p to job
        p.queue.add(job)
        synchronized(p) {
            if (p.worker?.isAlive != true) {
                p.worker = thread(name = "velox-send-${p.id.take(6)}", isDaemon = true) {
                    while (true) {
                        val job = p.queue.poll(60, TimeUnit.SECONDS) ?: break
                        try { if (!job.ev.finished) run(p, job) } catch (e: Exception) { if (!job.ev.cancelled) fail(job.ev, e.message ?: e.toString()) }
                        finally { jobs.remove(job.ev.xfer); History.touch() }
                    }
                }
            }
        }
    }

    private fun fail(ev: TransferEvent, msg: String) {
        if (ev.finished) return
        ev.status = "Failed: $msg"; ev.finished = true; ev.ok = false; ev.endMs = now()
    }

    private fun run(p: Peer, job: OutgoingJob) {
        val ev = job.ev
        val xfer = ev.xfer
        val (streams, chunk) = Tuning.pick(job.items, p.route)
        ev.streams = streams
        val arr = JSONArray()
        job.items.forEachIndexed { i, s ->
            val o = Proto.obj("i" to i, "path" to s.path, "mtime" to s.mtime)
            if (s.dir) o.put("dir", true) else o.put("size", s.size)
            arr.put(o)
        }
        val offer = Proto.obj("t" to "offer", "xfer" to xfer, "files" to arr, "streams" to streams, "chunk" to chunk)

        // Offer / wait loop
        var reply: JSONObject
        while (true) {
            if (!Core.awaitControl(p, 30_000)) { fail(ev, "${p.name} is not connected"); return }
            val f = CompletableFuture<JSONObject>()
            Core.pending[xfer] = f
            p.offerOutstanding = true
            Core.send(p, offer)
            reply = try { f.get(30, TimeUnit.SECONDS) } catch (e: Exception) { Proto.obj("t" to "timeout") }
            Core.pending.remove(xfer)
            if (ev.finished) { p.offerOutstanding = false; return }
            when (reply.optString("t")) {
                "accept" -> break
                "already" -> {
                    p.offerOutstanding = false
                    ev.skipped = ev.total; ev.done.set(ev.total); ev.confirmed.set(ev.total)
                    ev.ok = true; ev.finished = true; ev.endMs = now()
                    ev.status = "Already on ${p.name}"
                    ev.detail = "nothing to send (${ev.files} file${if (ev.files == 1) "" else "s"} already there)"
                    History.touch(); return
                }
                "wait", "timeout" -> { ev.status = "Waiting for the link…"; Thread.sleep(2000) }
                else -> { p.offerOutstanding = false; fail(ev, reply.optString("reason", "Declined")); return }
            }
        }
        p.offerOutstanding = false

        val skip = HashSet<Int>()
        reply.optJSONArray("skip")?.let { for (k in 0 until it.length()) skip.add(it.getInt(k)) }
        val chunks = ConcurrentLinkedQueue<LongArray>() // [index, offset, len]
        val remainingChunks = ConcurrentHashMap<Int, AtomicInteger>()
        var skippedBytes = 0L
        job.items.forEachIndexed { i, s ->
            if (s.dir) return@forEachIndexed
            if (i in skip) { skippedBytes += s.size; return@forEachIndexed }
            var off = 0L
            var n = 0
            while (off < s.size) {
                val len = minOf(chunk.toLong(), s.size - off)
                chunks.add(longArrayOf(i.toLong(), off, len)); off += len; n++
            }
            if (n > 0) remainingChunks[i] = AtomicInteger(n)
        }
        ev.done.set(skippedBytes)
        ev.skipped = skippedBytes
        if (skip.isNotEmpty()) ev.detail = "${skip.size} already there, skipped"
        // Now that duplicates are known: a big job to a PC may switch to a faster route first.
        val left = ev.total - skippedBytes
        if (p.plat == "android") PhoneSwitch.prepare(p, left) else RouteSwitch.prepare(p, left)
        if (ev.finished) return
        val doneF = CompletableFuture<JSONObject>()
        Core.pending["done:$xfer"] = doneF
        active[xfer] = ev
        Core.activeBulk.incrementAndGet()
        ev.status = if (ev.paused) "Paused" else "Sending"
        ev.startMs = now()
        ev.route = p.route
        val readers = ConcurrentHashMap<Int, Reader>()
        val error = AtomicBoolean(false)
        var errMsg = ""
        try {
            val ip = p.ip ?: throw IllegalStateException("No address for ${p.name}")
            val factory = p.factory()
            val threads = (0 until streams).map {
                thread(isDaemon = true) {
                    try {
                        stream(ip, factory, xfer, job.items, chunks, remainingChunks, readers, chunk, ev, error)
                    } catch (e: Exception) {
                        if (error.compareAndSet(false, true)) errMsg = e.message ?: e.toString()
                    }
                }
            }
            threads.forEach { it.join() }
            if (ev.cancelled) return
            if (error.get()) {
                Core.send(p, Proto.obj("t" to "cancel", "xfer" to xfer))
                fail(ev, errMsg); return
            }
            ev.status = "Finishing…"
            val r = try { doneF.get(180, TimeUnit.SECONDS) } catch (e: Exception) { Proto.obj("ok" to false, "error" to "No final report") }
            if (ev.finished) return
            ev.endMs = now(); ev.ok = r.optBoolean("ok")
            if (ev.ok) { ev.confirmed.set(ev.total); PhoneSwitch.record(p, ev.route, ev.total - ev.skipped, ev.activeMs()) }
            PhoneSwitch.busy()
            ev.finished = true
            ev.status = if (ev.ok) "Delivered" else "Failed: ${r.optString("error")}"
            if (ev.ok) {
                val parts = mutableListOf<String>()
                parts += "dates ${r.optInt("datesOk")}/${r.optInt("datesOk") + r.optInt("datesFailed")} kept"
                if (r.optInt("renamed") > 0) parts += "${r.optInt("renamed")} renamed"
                if (ev.detail.isNotEmpty()) parts += ev.detail
                ev.detail = parts.joinToString(" · ")
            }
        } finally {
            readers.values.forEach { it.close() }
            Core.pending.remove("done:$xfer")
            active.remove(xfer)
            Core.activeBulk.decrementAndGet()
            RouteSwitch.idle(p)
        }
    }

    class Reader(val src: Src) {
        private var pfd: ParcelFileDescriptor? = null
        private var fis: FileInputStream? = null
        val ch: FileChannel
        init {
            if (src.file != null) {
                fis = FileInputStream(src.file)
            } else {
                pfd = Core.ctx.contentResolver.openFileDescriptor(src.uri!!, "r")
                fis = FileInputStream(pfd!!.fileDescriptor)
            }
            ch = fis!!.channel
        }
        fun close() { try { fis?.close() } catch (_: Exception) {}; try { pfd?.close() } catch (_: Exception) {} }
    }

    private fun stream(
        ip: String, factory: javax.net.SocketFactory, xfer: String, items: List<Src>, chunks: ConcurrentLinkedQueue<LongArray>,
        remaining: ConcurrentHashMap<Int, AtomicInteger>, readers: ConcurrentHashMap<Int, Reader>,
        chunkSize: Int, ev: TransferEvent, error: AtomicBoolean
    ) {
        val c = Proto.connect(ip, Proto.KIND_DATA, Proto.obj("xfer" to xfer, "from" to Core.myId), factory)
        try {
            val bb = ByteBuffer.allocate(chunkSize)
            val crc = CRC32()
            while (!error.get()) {
                waitIfPaused(ev)
                if (ev.cancelled) { c.close(); return }
                val ck = chunks.poll() ?: break
                val idx = ck[0].toInt(); val off = ck[1]; val len = ck[2].toInt()
                val r = readers[idx] ?: synchronized(readers) { readers.getOrPut(idx) { Reader(items[idx]) } }
                bb.clear(); bb.limit(len)
                var pos = off
                while (bb.hasRemaining()) {
                    val n = r.ch.read(bb, pos)
                    if (n < 0) throw IllegalStateException("${items[idx].path} got shorter while sending")
                    pos += n
                }
                crc.reset(); crc.update(bb.array(), 0, len)
                c.out.writeInt(idx); c.out.writeLong(off); c.out.writeInt(len); c.out.writeInt(crc.value.toInt())
                c.out.write(bb.array(), 0, len)
                ev.done.addAndGet(len.toLong())
                if (remaining[idx]?.decrementAndGet() == 0) { readers.remove(idx)?.close() }
            }
            c.out.writeInt(-1); c.out.writeLong(0); c.out.writeInt(0); c.out.writeInt(0)
            c.out.flush()
            c.socket.shutdownOutput()
            c.socket.soTimeout = 30_000
            try { while (c.inp.read() >= 0) {} } catch (_: Exception) {}
        } finally { c.close() }
    }
}

// ============================== RECEIVING ==============================
class InFile(val index: Int, val final: File, val size: Long, val mtime: Long) {
    val part = File(final.path + ".velox-part")
    var raf: RandomAccessFile? = null
    val remaining = AtomicLong(size)
}

class Incoming(
    val peer: Peer, val xfer: String, val streams: Int, val files: Map<Int, InFile>,
    val dirs: List<Pair<File, Long>>, val ev: TransferEvent, val renamed: Int, val chunk: Int
) {
    val ended = AtomicInteger(0)
    val finished = AtomicBoolean(false)
    val datesOk = AtomicInteger(0)
    val datesFailed = AtomicInteger(0)
    val pendingFiles = AtomicInteger(files.values.count { it.size > 0 })
    val scan = ConcurrentLinkedQueue<String>()
}

object Receiver {
    private val incoming = ConcurrentHashMap<String, Incoming>()

    fun setPaused(xfer: String, on: Boolean) { incoming[xfer]?.ev?.applyPause(on) }

    fun onOffer(p: Peer, cc: ControlConn, j: JSONObject) {
        val xfer = j.getString("xfer")
        incoming[xfer]?.let { return }
        if (Core.activeBulk.get() > 0 || (p.offerOutstanding && Core.myId < p.id)) {
            cc.send(Proto.obj("t" to "wait", "xfer" to xfer)); return
        }
        try {
            val root = Platform.receiveRoot()
            root.mkdirs()
            val arr = j.getJSONArray("files")
            val files = HashMap<Int, InFile>()
            val dirs = mutableListOf<Pair<File, Long>>()
            val skip = JSONArray()
            var need = 0L
            var total = 0L
            var count = 0
            for (k in 0 until arr.length()) {
                val o = arr.getJSONObject(k)
                val i = o.getInt("i")
                val rel = Platform.safeRel(o.getString("path"))
                val mtime = o.optLong("mtime", 0)
                if (o.optBoolean("dir")) { dirs += File(root, rel) to mtime; continue }
                val size = o.getLong("size")
                total += size; count++
                var f = File(root, rel)
                if (f.exists()) {
                    if (f.length() == size && abs(f.lastModified() - mtime) <= 2000) { skip.put(i); continue }
                    f = Platform.uniqueName(f)
                }
                need += size
                files[i] = InFile(i, f, size, mtime)
            }
            val free = root.usableSpace
            if (free < need + (50L shl 20)) {
                cc.send(Proto.obj("t" to "reject", "xfer" to xfer,
                    "reason" to "Not enough space on ${Core.myName}: needs ${Platform.size(need)}, ${Platform.size(free)} free"))
                return
            }
            val title = if (count == 1) arr.getJSONObject(0).getString("path").substringAfterLast('/') else "$count files"
            if (count > 0 && files.isEmpty() && dirs.isEmpty()) {
                // Everything is already here: say so, nothing to receive.
                val ev = TransferEvent(xfer, false, title, total, count)
                ev.skipped = total; ev.done.set(total); ev.ok = true; ev.finished = true; ev.startMs = 0
                ev.status = "Already here"; ev.detail = "nothing to receive ($count file${if (count == 1) "" else "s"} already saved)"
                p.add(ev)
                cc.send(Proto.obj("t" to "already", "xfer" to xfer))
                return
            }
            val ev = TransferEvent(xfer, false, title, total, count)
            ev.done.set(total - need)
            ev.skipped = total - need
            if (skip.length() > 0) ev.detail = "${skip.length()} already there, skipped"
            for (f in files.values) {
                f.final.parentFile?.mkdirs()
                if (f.size == 0L) continue
                val raf = RandomAccessFile(f.part, "rw")
                raf.setLength(f.size)
                f.raf = raf
            }
            val inc = Incoming(p, xfer, j.optInt("streams", 1), files, dirs, ev, 0, j.optInt("chunk", 8 shl 20))
            for (f in files.values) if (f.size == 0L) finishFile(inc, f)
            incoming[xfer] = inc
            Core.activeBulk.incrementAndGet()
            ev.status = "Receiving"; ev.startMs = now(); ev.streams = inc.streams
            ev.route = Proto.routeOf(cc.remoteIp)
            ev.paths = files.values.sortedBy { it.index }.take(500).map { it.final.absolutePath }
            if (count > 1) {
                val top = arr.getJSONObject(0).getString("path").substringBefore('/', "")
                if (top.isNotEmpty()) ev.folder = File(root, Platform.safeRel(top)).absolutePath
            }
            p.add(ev)
            cc.send(Proto.obj("t" to "accept", "xfer" to xfer, "skip" to skip))
            thread(isDaemon = true, name = "velox-progress") {
                while (!inc.finished.get()) {
                    Thread.sleep(400)
                    if (!inc.finished.get()) Core.send(p, Proto.obj("t" to "progress", "xfer" to xfer, "done" to ev.done.get()))
                }
            }
        } catch (e: Exception) {
            cc.send(Proto.obj("t" to "reject", "xfer" to xfer, "reason" to "Receiver error: ${e.message}"))
        }
    }

    fun handleData(c: Proto.Conn, pre: JSONObject) {
        val inc = incoming[pre.optString("xfer")] ?: run { c.close(); return }
        // The route actually used (a switch can happen after the offer).
        c.socket.inetAddress?.hostAddress?.let { inc.ev.route = Proto.routeOf(it) }
        val buf = ByteArray(maxOf(inc.chunk, 1 shl 20))
        val crc = CRC32()
        try {
            while (true) {
                val idx = c.inp.readInt().toLong() and 0xFFFFFFFFL
                val off = c.inp.readLong()
                val len = c.inp.readInt()
                val sum = c.inp.readInt().toLong() and 0xFFFFFFFFL
                if (idx == Proto.END_INDEX) break
                if (len < 0 || len > buf.size) throw IllegalStateException("bad chunk length $len")
                c.inp.readFully(buf, 0, len)
                crc.reset(); crc.update(buf, 0, len)
                if (crc.value != sum) throw IllegalStateException("checksum mismatch")
                val f = inc.files[idx.toInt()] ?: throw IllegalStateException("unknown file $idx")
                val ch = f.raf!!.channel
                val bb = ByteBuffer.wrap(buf, 0, len)
                var pos = off
                while (bb.hasRemaining()) pos += ch.write(bb, pos)
                inc.ev.done.addAndGet(len.toLong())
                if (f.remaining.addAndGet(-len.toLong()) == 0L) finishFile(inc, f)
            }
            c.close()
            if (inc.ended.incrementAndGet() >= inc.streams) complete(inc)
        } catch (e: Exception) {
            c.close()
            fail(inc, e.message ?: e.toString())
        }
    }

    private fun finishFile(inc: Incoming, f: InFile) {
        try {
            if (f.size > 0) {
                f.raf?.close(); f.raf = null
                if (!f.part.renameTo(f.final)) throw IllegalStateException("rename failed for ${f.final.name}")
                inc.pendingFiles.decrementAndGet()
            } else {
                f.final.createNewFile()
            }
            if (Platform.setDate(f.final, f.mtime)) inc.datesOk.incrementAndGet() else inc.datesFailed.incrementAndGet()
            inc.scan.add(f.final.absolutePath)
        } catch (e: Exception) {
            fail(inc, e.message ?: e.toString())
        }
    }

    private fun complete(inc: Incoming) {
        if (!inc.finished.compareAndSet(false, true)) return
        incoming.remove(inc.xfer)
        Core.activeBulk.decrementAndGet()
        val ok = inc.pendingFiles.get() == 0
        if (!ok) cleanup(inc)
        // Empty folders and folder dates, deepest first (best effort)
        for ((d, _) in inc.dirs) d.mkdirs()
        for ((d, t) in inc.dirs.sortedByDescending { it.first.path.count { c -> c == '/' } }) if (t > 0) d.setLastModified(t)
        val paths = inc.scan.toTypedArray()
        if (paths.isNotEmpty()) try { MediaScannerConnection.scanFile(Core.ctx, paths, null, null) } catch (_: Exception) {}
        val ev = inc.ev
        ev.applyPause(false)
        ev.endMs = now(); ev.finished = true; ev.ok = ok
        History.touch()
        RouteSwitch.idle(inc.peer)
        PhoneSwitch.busy()
        if (ok) PhoneSwitch.record(inc.peer, ev.route, ev.total - ev.skipped, ev.activeMs())
        val dOk = inc.datesOk.get(); val dFail = inc.datesFailed.get()
        ev.status = if (ok) "Received" else "Failed: incomplete"
        val parts = mutableListOf("dates $dOk/${dOk + dFail} kept")
        if (ev.detail.isNotEmpty()) parts += ev.detail
        ev.detail = parts.joinToString(" · ")
        Core.send(inc.peer, Proto.obj("t" to "done", "xfer" to inc.xfer, "ok" to ok, "files" to inc.files.size,
            "bytes" to ev.done.get(), "ms" to (ev.endMs - ev.startMs), "datesOk" to dOk, "datesFailed" to dFail,
            "renamed" to inc.renamed, "error" to if (ok) null else "incomplete"))
    }

    private fun fail(inc: Incoming, msg: String, notifyPeer: Boolean = true) {
        if (!inc.finished.compareAndSet(false, true)) return
        incoming.remove(inc.xfer)
        Core.activeBulk.decrementAndGet()
        cleanup(inc)
        inc.ev.applyPause(false)
        inc.ev.status = if (msg.startsWith("Cancelled")) msg else "Failed: $msg"
        inc.ev.finished = true; inc.ev.ok = false; inc.ev.endMs = now()
        History.touch()
        if (notifyPeer) Core.send(inc.peer, Proto.obj("t" to "done", "xfer" to inc.xfer, "ok" to false, "error" to msg))
        RouteSwitch.idle(inc.peer)
    }

    private fun cleanup(inc: Incoming) {
        for (f in inc.files.values) {
            try { f.raf?.close() } catch (_: Exception) {}
            if (f.part.exists()) f.part.delete()
        }
    }

    /** Cancels a transfer being received. [notify] tells the sender (when this device's user cancelled). */
    fun cancel(xfer: String, notify: Boolean) {
        val inc = incoming[xfer] ?: return
        if (notify) Core.send(inc.peer, Proto.obj("t" to "cancel", "xfer" to xfer))
        fail(inc, if (notify) "Cancelled" else "Cancelled by ${inc.peer.name}", notifyPeer = false)
    }
}
