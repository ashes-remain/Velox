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

class OutgoingJob(val title: String, val items: List<Src>, val ev: TransferEvent) {
    /** Continuing an interrupted transfer: same id and chunk size, only the missing pieces. */
    var resumeChunk = 0
    /** Its route is settled for this transfer (moved, or tried and failed): no second round by itself. */
    @Volatile var settled = false
    /** Broken links in a row without real progress in between, and where it was at the last one. */
    var breaks = 0
    /** All of them, never counted back. */
    @Volatile var cuts = 0
    var breakAt = 0L
    /** When it was sent off: who came first goes first, on both devices (v0.2.5.4). */
    @Volatile var at = now()
    /** A fresh test says the router and Wi-Fi Direct are about the same: one slow look isn't enough to move. */
    @Volatile var same = false
    /** Velox (or a rule) took it back to the router: that's no lost link. [again]: how often Auto has looked again. */
    @Volatile var home = false
    @Volatile var again = 0
    @Volatile var watched = false
    @Volatile var cutsSeen = 0
    /** Offers accepted so far: from the second on, "it's all there" means delivered. */
    var tries = 0
}

/** A batch in one line, the same on both devices: its folder, or the first file's name and how many more (never just "2 files"). */
fun batchTitle(paths: List<String>): String {
    val n = paths.size
    if (n == 0) return "files"
    if (n == 1) return paths[0].substringAfterLast('/')
    val top = paths[0].substringBefore('/', "")
    return if (top.isNotEmpty() && paths.all { it.startsWith("$top/") }) "$top ($n files)" else "${paths[0].substringAfterLast('/')} + ${n - 1} more"
}

/** One log line per finished transfer: what, how much, how long, how fast, over which link. */
private fun summary(ev: TransferEvent, who: String) = Dbg.log("xfer", "${if (ev.mine) "Sent" else "Received"} ${ev.files} file${if (ev.files == 1) "" else "s"} (${Platform.size(ev.total)}) ${if (ev.mine) "to" else "from"} $who in ${SpeedState.dur(ev.activeMs())}${if (ev.mbps() > 0) " · ${SpeedState.mb(ev.mbps())}" else ""} · ${ev.via}" +
    (if (ev.skipped > 0) " · ${Platform.size(ev.skipped)} was already there" else "") + " · ${ev.title}")

/** The link's real name when a Wi-Fi Direct group was joined as ordinary Wi-Fi (v0.2.2). */
/** A Wi-Fi Direct group joined as ordinary Wi-Fi is a hotspot, and is called one everywhere (v0.2.5.5, the owner's rule). */
internal const val JOINED_AS_WIFI = "Hotspot"
internal fun howText(p: Peer, route: String) = if (p.plat == "windows" && route != "router") p.nameOf(route) else if (p.linkHow.endsWith("_group") && route == "direct") JOINED_AS_WIFI else ""       // a hotspot is called Hotspot, however it's made (v0.2.5.4)

/** Whose storage held a big file back, in words, or null (v0.2.4). */
fun slowStorage(p: Peer, ev: TransferEvent): String? = if (ev.total < (200L shl 20) || !ev.diskSlow()) null
    else "${if (ev.otherDisk > ev.diskShare()) p.name else Core.myName}'s storage was the slow part"

/** Largest single file read or write (see Sender.stream). */
internal const val SLICE = 256 shl 10

object Tuning {
    /** Memory all streams of one transfer may hold at once: ~64 MB, less on phones that give apps little. */
    fun budget(): Long = minOf(64L shl 20, Runtime.getRuntime().maxMemory() / 4)

    /** Most streams that fit the memory budget with [chunk]-sized pieces (each stream holds one piece). */
    fun fit(streams: Int, chunk: Int): Int = streams.coerceAtMost(maxOf(1, (budget() / (chunk + (256 shl 10))).toInt())).coerceAtLeast(1)

    /**
     * Streams and piece size, chosen by Velox (v0.1.25: no Lab settings). Pieces are 1–2 MB, so 16 streams need
     * ~32 MB instead of the 256 MB that crashed v0.1.23. 8 streams for big jobs (4 on 2.4 GHz); 16 only where a
     * deep test on this route kept 16 (strong links only) and the link is still on 5/6 GHz.
     */
    fun pick(items: List<Src>, route: String = "router", peerId: String = ""): Pair<Int, Int> {
        val prefs = Core.ctx.getSharedPreferences("velox", Context.MODE_PRIVATE)
        val files = items.filter { !it.dir }
        val total = files.sumOf { it.size }
        val avg = if (files.isEmpty()) 0 else total / files.size
        var streams = when {
            total < 8L shl 20 -> 1
            avg < 4L shl 20 -> 2
            else -> 4
        }
        val chunk = if (avg < 4L shl 20) 1 shl 20 else 2 shl 20
        val learned = prefs.getInt("bs2_${peerId}_$route", 0)
        val fast = Platform.linkInfo().optInt("freq") >= 4900 || route != "router"
        if (total >= 64L shl 20) streams = if (learned == 16 && fast && route == "router") 16 else if (fast) 8 else 4
        return fit(streams, chunk) to chunk
    }
}

/** Reading the file itself failed (gone, changed, no permission): no other link helps. */
class SourceError(msg: String) : Exception(msg)
/** Writing here failed (storage full, say): waiting for the sender doesn't help. */
class SaveError(msg: String) : Exception(msg)

// ============================== SENDING ==============================
object Sender {
    private val active = ConcurrentHashMap<String, TransferEvent>()
    /** Offered, and no answer yet (v0.2.4): the other device is told so when it asks whether the file still comes. */
    private val offering = ConcurrentHashMap.newKeySet<String>()
    fun state(xfer: String) = if (xfer in offering) "offering" else if (active.containsKey(xfer)) "sending" else "waiting"
    private val jobs = ConcurrentHashMap<String, Pair<Peer, OutgoingJob>>()
    /**
     * Paused jobs. Pausing stops the data streams cleanly (nothing idles, nothing can time out), keeps the resume
     * records on both sides, and parks the job here. Resume (from either device, any time later) re-offers it and
     * only the missing pieces are sent. If the app restarts meanwhile, the card says Interrupted and Resume still works.
     */
    private val parked = ConcurrentHashMap<String, Pair<Peer, OutgoingJob>>()
    fun isParked(xfer: String) = parked.containsKey(xfer)
    fun jobOf(xfer: String): OutgoingJob? = jobs[xfer]?.second ?: parked[xfer]?.second
    /** The tries that send right now (v0.2.5): their connections can be closed from outside, never only asked to stop. */
    private val attempts = ConcurrentHashMap<String, Attempt>()

    /**
     * The running file goes over the link that's up now, without a stop (v0.2.5). "" when it does; a reason when that link
     * didn't carry it (the file goes on as before); null when this can't be done here (then [move]).
     */
    fun shift(p: Peer, ev: TransferEvent): String? {
        val a = attempts[ev.xfer] ?: return null
        if (!p.lanes || a.over || ev.paused) return null
        return a.add(p.route, p.routeIp ?: return null, p.factory())
    }
    /** What a router's stream may hold while a faster link is being set up (Linux doubles it). */
    const val THIN = 512 shl 10
    private val thinFor = ConcurrentHashMap.newKeySet<String>()
    fun isThin(p: Peer) = p.id in thinFor
    fun thin(p: Peer, on: Boolean) { if (on) thinFor += p.id else thinFor -= p.id; for (a in attempts.values) if (a.p === p) a.thin(on) }
    /** The other device got a whole piece over a new link. */
    fun onLane(xfer: String, n: Int) { attempts[xfer]?.arrived(n) }
    /** The other device says this try is over there: nothing waits for a dead connection (v0.2.5). */
    fun onLost(p: Peer, j: JSONObject) {
        val a = attempts[j.optString("xfer")] ?: return
        if (a.no == j.optInt("try")) a.broke("${p.name} says: ${j.optString("why").ifEmpty { "the link broke" }}")
    }

    /** Velox moves a running transfer onto the link that's up now ([route]): a clean stop, then on from there. */
    fun move(p: Peer, ev: TransferEvent, label: String, route: String) {
        val until = now() + 30_000
        // It may be between two links right now (the join cost this phone its router): then it goes on over the new one by itself.
        while (!ev.finished && now() < until && ev.startMs == 0L && !ev.byHand && ev.route != route) Thread.sleep(200)
        if (ev.finished || ev.paused || ev.route == route) return
        userPause(p, ev, true, moving = label)
        val end = now() + 15_000
        while (!isParked(ev.xfer) && !ev.finished && now() < end) Thread.sleep(100)
        if (!ev.finished) userPause(p, ev, false)
    }
    /** A transfer that's running or paused right now (its files mustn't be cleaned up). */
    fun busy(xfer: String) = active.containsKey(xfer) || parked.containsKey(xfer)

    /** Pause or resume (from the other side). */
    fun setPaused(p: Peer, xfer: String, on: Boolean) {
        val ev = active[xfer] ?: parked[xfer]?.second?.ev ?: jobs[xfer]?.second?.ev
        if (ev == null) {
            // Resumed on the other device, but this one restarted since: continue from the kept record.
            if (!on && Resume.hasOut(xfer)) Resume.continueNow(p, xfer)
            return
        }
        if (ev.moving.isEmpty() && ev.paused != on) said(ev, on, "on ${p.name}")
        if (on) ev.applyPause(true) else unpark(p, ev)
    }

    /** Who pressed Pause or Resume, and where, stands in the log (v0.2.5.2): without it a pause looked like a fault. */
    fun said(ev: TransferEvent, on: Boolean, where: String) {
        if (!on) ev.resumedAt = now()
        val who = Core.peers.value.firstOrNull { q -> q.events.value.any { it === ev } }?.name
        Dbg.log("xfer", "${if (on) "paused" else "resumed"} by hand $where: ${ev.title}${if (who == null) "" else if (ev.mine) " to $who" else " from $who"} at ${Platform.size(ev.shown())}")
    }

    /** A resume for a job that is still here (parked or running): use it instead of starting a second one. */
    fun resumeExisting(xfer: String): Boolean {
        parked[xfer]?.let { unpark(it.first, it.second.ev); return true }
        return active.containsKey(xfer) || jobs.containsKey(xfer)
    }

    /** The user pressed Pause/Resume on this device (works on both sending and receiving cards). */
    fun userPause(p: Peer, ev: TransferEvent, on: Boolean, moving: String = "") {
        if (ev.finished) {
            // An interrupted card: Resume continues from what was kept.
            if (!on && Resume.canContinue(ev.xfer)) Resume.continueNow(p, ev.xfer)
            return
        }
        if (moving.isEmpty() && ev.moving.isEmpty() && ev.paused != on) said(ev, on, "on this phone")
        ev.moving = if (on) moving else ""
        Core.send(p, Proto.obj("t" to "pause", "xfer" to ev.xfer, "on" to on, "moving" to ev.moving))
        if (ev.mine) { if (on) ev.applyPause(true) else unpark(p, ev) }
        else Receiver.userPause(p, ev, on)
    }

    /** Puts a paused job back in the queue (it continues from where it stopped). */
    private fun unpark(p: Peer, ev: TransferEvent) {
        ev.applyPause(false)
        val (pp, job) = parked.remove(ev.xfer) ?: return
        ev.status = "Continuing…"
        pp.toBottom(ev)     // a continued transfer is the newest thing in the chat again (v0.2.2)
        job.at = now()      // it stood aside: a new place in the row, not its old one (v0.2.5.5)
        jobs[ev.xfer] = pp to job
        pp.queue.add(job)
        startWorker(pp)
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
        parked.remove(ev.xfer)
        Core.send(p, Proto.obj("t" to "cancel", "xfer" to ev.xfer))
        markCancelled(ev, "Cancelled")
    }

    /** The other side cancelled. */
    fun cancelRemote(xfer: String, who: String) {
        val ev = active[xfer] ?: jobs[xfer]?.second?.ev ?: parked.remove(xfer)?.second?.ev ?: return
        ev.cancelled = true
        Core.pending[xfer]?.complete(Proto.obj("t" to "reject", "reason" to "Cancelled by $who"))
        Core.pending["done:$xfer"]?.complete(Proto.obj("ok" to false, "error" to "Cancelled by $who"))
        markCancelled(ev, "Cancelled by $who")
    }

    private fun markCancelled(ev: TransferEvent, msg: String) {
        Resume.deleteOut(ev.xfer)
        if (ev.finished) return
        ev.applyPause(false)
        ev.cancelled = true
        ev.status = msg; ev.finished = true; ev.ok = false; ev.endMs = now()
        History.touch()
    }


    /** Receiver-confirmed progress, so both devices show the same numbers. */
    fun onProgress(j: JSONObject) {
        active[j.optString("xfer")]?.confirmed?.set(j.optLong("done"))
    }

    /** A connected device that files are queued for (a device that's away doesn't count), or null. */
    fun waitingFor(): String? = jobs.values.firstOrNull { !it.second.ev.finished && !it.second.ev.paused && it.first.control != null }?.first?.name

    fun isBusy(xfer: String) = active.containsKey(xfer) || jobs.containsKey(xfer) || parked.containsKey(xfer)

    /** Connected again: a job resumed while the other device was away goes on now. */
    fun onReconnect(p: Peer) {
        for ((x, pj) in parked) if (pj.first === p && !pj.second.ev.paused) unpark(p, pj.second.ev)
    }

    fun enqueue(p: Peer, title: String, items: List<Src>) = enqueueWith(p, title, items, UUID.randomUUID().toString(), 0)

    fun enqueueResume(p: Peer, xfer: String, title: String, items: List<Src>, chunk: Int) = enqueueWith(p, title, items, xfer, chunk)

    /** Connects on its own when the device is only nearby over Bluetooth (PC: hotspot first; phone: Wi-Fi Direct). */
    fun autoConnect(p: Peer) {
        // The router gets 5 s at most, and none when it's already known to be gone (v0.2.5: it was 10 s, three times over).
        if (Home.expected(p) && !p.stuck && Home.both(p, "before a new link over Bluetooth", 5_000)) return
        if (p.control != null || !p.btHeard) return
        try { if (p.plat == "windows") Beacon.connectToPc(p, 0) else { if (!PhoneSwitch.activate(p, home = false) && p.control == null) PhoneSwitch.lastFail.ifEmpty { null }?.let { Dbg.log("route", "connecting by itself: $it") } } }
        catch (e: Exception) { Dbg.log("route", "connecting by itself: ${e.message}") }
        if (p.activeRoute != null) p.linkMine = true
    }

    private fun enqueueWith(p: Peer, title: String, items: List<Src>, xfer: String, chunk: Int) {
        val files = items.filter { !it.dir }
        val ev = TransferEvent(xfer, true, title, files.sumOf { it.size }, files.size)
        ev.status = if (chunk > 0) "Continuing…" else "Queued"
        ev.paths = files.take(500).map { it.file?.absolutePath ?: it.uri.toString() }
        ev.names = files.take(200).map { it.path }
        if (chunk > 0) p.events.value.filterIsInstance<TransferEvent>().filter { it.xfer == xfer }.forEach { Core.remove(p, it) }
        p.add(ev)
        val job = OutgoingJob(title, items, ev).apply { resumeChunk = chunk }
        Quiet.touch()
        jobs[ev.xfer] = p to job
        p.queue.add(job)
        startWorker(p)
    }

    private fun startWorker(p: Peer) {
        synchronized(p) {
            if (p.worker?.isAlive != true) {
                p.worker = thread(name = "velox-send-${p.id.take(6)}", isDaemon = true) {
                    Dbg.with(p)
                    while (true) {
                        val job = p.queue.poll(60, TimeUnit.SECONDS) ?: break
                        try { if (!job.ev.finished) run(p, job) } catch (e: Throwable) {
                            // Logged with the exact line (so "Collect both logs" shows it); the card says what happened.
                            Dbg.log("send", android.util.Log.getStackTraceString(e).take(3000))
                            if (!job.ev.cancelled) fail(job.ev, e.message ?: e.toString())
                        }
                        finally {
                            // Broken off, or between two links: its place is kept for a moment. Paused by hand, or over: the next one's turn.
                            val goesOn = !job.ev.finished && !job.ev.cancelled && !job.ev.byHand
                            Turn.done(p, job.ev.xfer, if (goesOn) Desk.GRACE else 0L)
                            jobs.remove(job.ev.xfer); History.touch()
                        }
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
        var (streams, picked) = Tuning.pick(job.items, p.route, p.id)
        val chunk = if (job.resumeChunk > 0) job.resumeChunk else picked
        streams = Tuning.fit(streams, chunk)
        ev.streams = streams
        val arr = JSONArray()
        job.items.forEachIndexed { i, s ->
            val o = Proto.obj("i" to i, "path" to s.path, "mtime" to s.mtime)
            if (s.dir) o.put("dir", true) else o.put("size", s.size)
            arr.put(o)
        }
        val offer = Proto.obj("t" to "offer", "xfer" to xfer, "files" to arr, "streams" to streams, "chunk" to chunk, "resume" to (job.resumeChunk > 0), "title" to ev.title)
        // Which try this is: a late word about an older one can't end it.
        val tryNo = 1 + Crypto.rnd.nextInt(1_000_000_000); offer.put("try", tryNo)

        // Both phones finish "Preparing this phone" first (v0.2.0).
        Prep.waitReady(p, ev)
        // Offer / wait loop
        var reply: JSONObject
        var byBt = false
        var silent = 0; var waits = 0
        while (true) {
            // Not connected: never just waiting (v0.2.5). Every way is tried again and again until one stands.
            if (!Core.awaitControl(p, 1_500)) { if (!reachIt(p, ev) { byBt = true }) return }
            // A new device has to accept this phone first; the file waits, nothing is refused by silence (v0.2.4).
            if (!Trust.awaitOpen(p, ev.title, { !ev.finished }) { ev.status = it }) {
                if (ev.finished) return
                fail(ev, "${p.name} said not now"); return
            }
            if (p.control == null) continue
            // One thing at a time (v0.2.5.4): both devices, or it queues, and the card says for what.
            when (Turn.take(p, "file", xfer, job.at, ev.title, { !ev.finished && !ev.cancelled && !ev.paused }) { w -> ev.status = w.ifEmpty { "Queued" }; Core.tick.value = now() }) {
                "gone" -> continue
                "no" -> {
                    if (ev.finished || ev.cancelled) return
                    // Paused while it waited: it's parked like any other, and queues again after Resume.
                    job.resumeChunk = chunk; parked[xfer] = p to job; ev.status = "Paused"; return
                }
            }
            Visit.only(p)
            if (ev.status.startsWith("Waiting") || ev.status.startsWith("Connecting")) ev.status = "Queued"
            val f = CompletableFuture<JSONObject>()
            Core.pending[xfer] = f
            p.offerOutstanding = true
            offering += xfer
            // The answer can only come over the connection it was asked on. A new one is there (the link broke, the phone came
            // home)? Then it's asked again at once, not after the 30 s are over (v0.2.4: seen as 18 s of nothing).
            val on = p.control; val went = Core.send(p, offer); val until = now() + if (went) 30_000 else 600
            var got: JSONObject? = null; var moved = !went
            while (got == null && now() < until && !ev.finished) {
                got = try { f.get(400, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
                if (got == null && p.control != null && p.control !== on) { moved = true; break }
            }
            reply = got ?: Proto.obj("t" to if (moved) "moved" else "timeout")
            offering -= xfer
            Core.pending.remove(xfer)
            if (ev.finished) { p.offerOutstanding = false; return }
            when (reply.optString("t")) {
                "accept" -> break
                "moved" -> continue
                "already" -> {
                    p.offerOutstanding = false
                    Resume.deleteOut(xfer)
                    // Broken off right at the end, and all of it had arrived.
                    if (job.tries > 0) {
                        ev.done.set(ev.total); ev.confirmed.set(ev.total); ev.ok = true; ev.finished = true; ev.endMs = now(); if (ev.startMs == 0L) ev.startMs = ev.endMs
                        ev.status = "Delivered"; ev.detail = ""; Dbg.log("xfer", "all of ${ev.title} is on ${p.name}")
                        History.touch(); return
                    }
                    ev.skipped = ev.total; ev.done.set(ev.total); ev.confirmed.set(ev.total)
                    ev.ok = true; ev.finished = true; ev.endMs = now()
                    ev.status = "Already on ${p.name}"
                    ev.detail = "nothing to send (${ev.files} file${if (ev.files == 1) "" else "s"} already there)"
                    History.touch(); return
                }
                // The sender's card says why it's waiting.
                "wait" -> {
                    // Nobody keeps this phone while the other one is busy. An older Velox has no queue: asked again after 5, 10, 20, then every 30 s.
                    Turn.done(p, xfer); val old = !Turn.knows(p)
                    ev.status = "Waiting: ${reply.optString("why").ifEmpty { "${p.name} is busy with another transfer" }}${if (old) " (older Velox there)" else ""}"
                    val gap = if (old) listOf(5, 10, 20, 30).getOrElse(waits) { 30 } * 1000L else 1_500L; waits++
                    val until1 = now() + gap; while (now() < until1 && !ev.finished && !ev.wantRetry) Thread.sleep(200); ev.wantRetry = false
                }
                "timeout" -> {
                    ev.status = "Waiting for the link…"; Thread.sleep(2000)
                    // Offered twice into silence although the link stands (v0.2.4): the link is made new, once.
                    if (++silent == 2 && p.control != null) {
                        Dbg.log("xfer", "${p.name} didn't answer two offers for ${ev.title}: starting again from the router")
                        if (p.activeRoute != null && p.plat == "android") PhoneSwitch.deactivate(p, say = false)
                        else if (p.activeRoute != null) Core.sendAny(p, Proto.obj("t" to "route_close"))
                        else p.control?.close()
                        Home.both(p, "after two silent offers")
                    }
                }
                else -> { p.offerOutstanding = false; fail(ev, reply.optString("reason", "Declined")); return }
            }
        }
        p.offerOutstanding = false
        job.tries++

        val skip = HashSet<Int>()
        reply.optJSONArray("skip")?.let { for (k in 0 until it.length()) skip.add(it.getInt(k)) }
        // Continuing: pieces the receiver already has, per file.
        val have = HashMap<Int, HashSet<Long>>()
        reply.optJSONObject("have")?.let { h -> for (k in h.keys()) { val a = h.getJSONArray(k); have[k.toInt()] = (0 until a.length()).map { a.getLong(it) }.toHashSet() } }
        val chunks = ConcurrentLinkedQueue<LongArray>() // [index, offset, len]
        val remainingChunks = ConcurrentHashMap<Int, AtomicInteger>()
        var skippedBytes = 0L
        job.items.forEachIndexed { i, s ->
            if (s.dir) return@forEachIndexed
            if (i in skip) { skippedBytes += s.size; return@forEachIndexed }
            var off = 0L
            var n = 0
            val got = have[i]
            while (off < s.size) {
                val len = minOf(chunk.toLong(), s.size - off)
                if (got != null && (off / chunk) in got) skippedBytes += len
                else { chunks.add(longArrayOf(i.toLong(), off, len)); n++ }
                off += len
            }
            if (n > 0) remainingChunks[i] = AtomicInteger(n)
        }
        ev.done.set(skippedBytes)
        ev.skipped = skippedBytes
        if (skip.isNotEmpty() && ev.firstMs == 0L) ev.detail = "${skip.size} already there, skipped"
        if (have.isNotEmpty() && ev.firstMs == 0L) ev.detail = "continued: ${Platform.size(skippedBytes)} was already there"
        Resume.saveOut(p, job, chunk)
        // Now that duplicates are known: a big job to a PC may switch to a faster route first.
        val left = ev.total - skippedBytes
        // The file comes first (v0.2.3): with a shared router it starts there at once and the link you picked (or a
        // faster one, on Auto) is set up next to it; no question holds it.
        ev.status = "Queued"
        Mover.begin(p, job, left)
        if (ev.finished) return
        if (p.route != "router" && !Core.reachable(p, 10_000)) {
            ev.detail = "the ${p.linkLabel} link didn't answer; using the router"
            if (p.plat == "android") PhoneSwitch.deactivate(p, say = false)
            else { Core.sendAny(p, Proto.obj("t" to "route_close")); p.routeIp = null; p.routeFactory = null; p.activeRoute = null }
            Core.awaitControl(p, 15_000)
        }
        val doneF = CompletableFuture<JSONObject>()
        Core.pending["done:$xfer"] = doneF
        active[xfer] = ev
        Core.activeBulk.incrementAndGet()
        // The stream count goes with the route actually used (it may have switched after the offer).
        val n2 = Tuning.fit(Tuning.pick(job.items, p.route, p.id).first, chunk)
        if (n2 != streams) { streams = n2; ev.streams = n2; Core.send(p, Proto.obj("t" to "xfer_streams", "xfer" to xfer, "n" to n2)) }
        ev.status = "Sending"
        ev.begin()
        ev.route = p.route
        ev.how = howText(p, ev.route)
        if (job.tries > 1) Dbg.log("xfer", "${ev.title} goes on over ${ev.via} at ${Platform.size(ev.shown())}" + if (ev.resumedAt > 0) " · ${SpeedState.fmt((now() - ev.resumedAt) / 1000.0)} s after Resume" else "")
        ev.resumedAt = 0
        Hop.log(p)
        // Velox went against the pick, because the file comes first: said once, quietly, on its card (v0.2.4).
        // (A picked link that's only being set up now is no refusal: Mover says it if it fails.)
        if (p.manualRoute == "router" && ev.route != "router" && ev.moveNote.isEmpty()) Mover.note(p, ev, "${p.nameOf(p.manualRoute!!)} didn't answer, so it went over ${ev.via}")
        else if (byBt && ev.route != "router" && p.manualRoute == null && ev.moveNote.isEmpty()) Mover.note(p, ev, "The router didn't connect the two, so it went over ${ev.via}")
        Pace.start(p, ev)
        MidSwitch.watch(p, ev)
        if (ev.route == "router") Tdls.checkFar(p, ev)
        try {
            val ip = p.ip ?: throw IllegalStateException("No address for ${p.name}")
            val a = Attempt(p, job, chunk, tryNo, chunks, remainingChunks, doneF)
            attempts[xfer] = a
            try { a.run(Lane(0, p.route, ip, p.factory(), streams)) } finally { attempts.remove(xfer, a); if (attempts.values.none { it.p === p }) thinFor -= p.id }
            if (ev.cancelled) { Resume.deleteOut(xfer); return }
            // Everything sent: the receiver's word that it's there. No word means it's asked for again, never waited out.
            val r = if (doneF.isDone) doneF.getNow(null)
                else if (a.source || a.pausedStop || ev.paused) null
                else if (a.over) try { doneF.get(500, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }     // it may say why it stopped (storage full)
                else { ev.status = "Finishing…"; lastWord(p, a, doneF) }
            if (r == null && (a.pausedStop || ev.paused) && !a.source) {
                // Paused: the streams stopped. Park the job; Resume picks it up from here.
                job.resumeChunk = chunk
                Resume.saveOut(p, job, chunk)
                parked[xfer] = p to job
                ev.status = "Paused"
                ev.detail = "paused at ${Platform.size(ev.shown())}; press Resume to continue (also after the app restarts)"
                if (!ev.paused) thread(isDaemon = true) { Thread.sleep(300); unpark(p, ev) }  // resumed while stopping
                return
            }
            if (r == null) {
                val errMsg = a.why.ifEmpty { "no final word from ${p.name}" }; val source = a.source
                // The link broke, not the file: it goes on from where it was, over whatever connects the two next (v0.2.3).
                if (ev.shown() - job.breakAt > (32L shl 20)) job.breaks = 0
                if (!source && !ev.cancelled && job.breaks < 8) {
                    job.breaks++; job.cuts++; ev.turns += 2; job.breakAt = ev.shown()
                    Dbg.log("xfer", "the ${ev.via} link broke at ${Platform.size(ev.shown())} ($errMsg): going on by itself (${job.breaks})")
                    Core.sendAny(p, Proto.obj("t" to "xfer_stop", "xfer" to xfer, "reason" to errMsg, "again" to true))
                    // Broken twice in a row on this link without getting further: it isn't one (v0.2.4). Home, and on from there.
                    if (p.route != "router" && (job.breaks >= 2 || !Core.reachable(p, 2_500))) {
                        if (p.plat == "android") PhoneSwitch.deactivate(p, say = false)
                        else { Core.sendAny(p, Proto.obj("t" to "route_close")); p.routeIp = null; p.routeFactory = null; p.activeRoute = null }
                        Mover.note(p, ev, "The ${ev.via} link broke · going on over what's left")
                    }
                    job.resumeChunk = chunk
                    Resume.saveOut(p, job, chunk)
                    ev.startMs = 0; ev.status = "Reconnecting…"; ev.detail = ""
                    parked[xfer] = p to job
                    thread(isDaemon = true) { Thread.sleep(if (job.breaks <= 1) 300L else 1000L * job.breaks); if (!ev.cancelled) unpark(p, ev) }
                    return
                }
                // Keep the record: the receiver keeps its half-file, and both get "Continue?" next time.
                // A failing send tells the receiver (v0.2.0): its card ends too, instead of waiting for bytes.
                Core.sendAny(p, Proto.obj("t" to "xfer_stop", "xfer" to xfer, "reason" to errMsg))
                ev.status = "Interrupted: $errMsg"; ev.finished = true; ev.ok = false; ev.endMs = now()
                ev.detail = "you'll be asked to continue when ${p.name} is back"
                return
            }
            if (ev.finished) return
            ev.endMs = now(); ev.ok = r.optBoolean("ok")
            // One speed on both devices: the receiver's (data that actually arrived, from its first byte).
            if (ev.ok && r.optLong("active") > 0) { ev.startMs = ev.endMs - r.optLong("active"); ev.pausedMs = 0; ev.pauseStart = 0 }
            if (ev.ok) Resume.deleteOut(xfer)
            if (ev.ok) { ev.confirmed.set(ev.total); PhoneSwitch.record(p, ev.route, ev.total - ev.skipped, ev.activeMs(), true, ev.diskSlow(), ev); Mover.finished(p, ev) }
            PhoneSwitch.busy()
            if (ev.ok) ev.whole(r.optLong("whole"))
            ev.finished = true
            if (ev.ok) summary(ev, p.name) else Dbg.log("xfer", "sending ${ev.title} to ${p.name} failed: ${r.optString("error")}")
            ev.status = if (ev.ok) "Delivered" else "Failed: ${r.optString("error")}"
            if (ev.ok) {
                val parts = mutableListOf<String>()
                parts += "dates ${r.optInt("datesOk")}/${r.optInt("datesOk") + r.optInt("datesFailed")} kept"
                if (r.optLong("setup") >= 3000) parts += "${SpeedState.fmt(r.optLong("setup") / 1000.0)} s to set up the link first"
                if (r.optInt("renamed") > 0) parts += "${r.optInt("renamed")} renamed"
                if (ev.detail.isNotEmpty() && !ev.detail.startsWith("paused at") && !ev.detail.startsWith("you'll be asked")) parts += ev.detail
                slowStorage(p, ev)?.let { parts += it }
                ev.detail = parts.joinToString(" · ")
            }
        } finally {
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

    /** The receiver's final word. A piece may still be on its way to a slow storage there: as long as it says so, it's waited for. */
    private fun lastWord(p: Peer, a: Attempt, f: CompletableFuture<JSONObject>): JSONObject? {
        val t0 = now(); var had = a.ev.confirmed.get(); var hadAt = t0
        while (now() - t0 < 180_000 && !a.ev.finished) {
            try { return f.get(5, TimeUnit.SECONDS) } catch (_: java.util.concurrent.TimeoutException) {} catch (_: Exception) { return null }
            if (!p.lanes) continue
            val g = CompletableFuture<JSONObject>(); val k = "alive:${a.ev.xfer}:s"
            Core.pending[k] = g
            val state = try { if (Core.send(p, Proto.obj("t" to "xfer_there", "xfer" to a.ev.xfer))) g.get(5, TimeUnit.SECONDS).optString("state") else "" } catch (_: Exception) { "" } finally { Core.pending.remove(k, g) }
            // "Saving", but nothing more arrives there: its side of the link is as dead as this one.
            a.ev.confirmed.get().let { if (it != had) { had = it; hadAt = now() } }
            if (state != "saving" || now() - hadAt > 60_000) { Dbg.log("xfer", "no final word from ${p.name} (${state.ifEmpty { "no answer" }}): offered again"); return null }
        }
        return null
    }

    /**
     * No connection to [p] (v0.2.5): the watchman for a file that waits. Wi-Fi and Bluetooth are asked for once; then the
     * other device is reached over whatever there is, at once and every 10 s, until it stands. False: the file ended meanwhile.
     */
    private fun reachIt(p: Peer, ev: TransferEvent, overBt: () -> Unit): Boolean {
        var asked = false; var askedBt = false; var next = 0L; var saidAt = 0L; var said = ""; var going: Thread? = null; val t0 = now()
        fun say(card: String, log: String) {
            ev.status = card
            if (log != said || now() - saidAt > 30_000) { said = log; saidAt = now(); Dbg.log("xfer", "${ev.title} waits for ${p.name}: $log") }
        }
        while (!Core.awaitControl(p, 1_000)) {
            if (ev.finished) return false
            if (ev.wantRetry) { ev.wantRetry = false; asked = false; askedBt = false; next = 0L }
            // Just in time (v0.2.0): Wi-Fi off → Android's Wi-Fi sheet; Bluetooth off → its one-tap Allow.
            // Nothing waits for the answer (v0.2.5.2; seen 27 Dec: 16 s for a Bluetooth nobody needed, the router was back after 4):
            // the file goes on the moment any connection stands. A phone on its way home isn't asked for Bluetooth at all.
            if (!asked) { asked = true; Radios.askWifi() }
            // A router known to pass nothing between these two isn't waited for (v0.2.5.3). "Cancel" on the home screen's hint doesn't
            // count here: a file that has no other way asks once.
            if (!askedBt && !p.btHeard && !Radios.btOn() && !Home.going && now() - t0 > (if (p.stuck) 300 else if (Home.onRouter()) 6_000 else 1_500)) { askedBt = true; Radios.needBt(0) }
            Quiet.touch()       // Bluetooth looks at full power while a file waits
            val other = Visit.busyWith(p); val home = Home.onRouter()
            val fast = if (p.plat == "windows") "its hotspot" else "Wi-Fi Direct"
            if (going?.isAlive == true) { say(if (home) "Connecting over Bluetooth…" else "Router gone · connecting over $fast…", "connecting over Bluetooth, for $fast"); continue }
            when {
                !Radios.wifiOn() -> say("Wi-Fi is off: turn it on to connect (no network needed)", "this phone's Wi-Fi is off")
                other != null && !home -> say("Waiting: ${other.name} still has a file on its way", "${other.name} has a file on its way over the fast link")
                !p.btHeard && !Radios.btOn() -> say("Waiting for ${p.name}. Bluetooth is off: with it, Velox can find it", (if (home) "it doesn't answer on the router" else "this phone is on no router") + ", and Bluetooth is off")
                !p.btHeard -> say("Waiting for ${p.name}", (if (home) "it doesn't answer on the router" else "this phone is on no router") + ", and it isn't heard over Bluetooth")
                other == null && now() >= next && (now() - t0 > 3_000 || !home || p.stuck) -> {
                    overBt(); going = thread(isDaemon = true, name = "velox-reach") { Dbg.with(p); try { autoConnect(p) } finally { next = now() + 10_000 } }
                }
                else -> say("Waiting for ${p.name}", "trying again every 10 s")
            }
        }
        return !ev.finished
    }
}

// ============================== RECEIVING ==============================
class InFile(val index: Int, val final: File, val size: Long, val mtime: Long) {
    val part = File(final.path + ".velox-part")
    var raf: RandomAccessFile? = null
    val remaining = AtomicLong(size)
    /** Pieces received (index = offset / chunk), for resuming. */
    val doneChunks: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    /** Their checksums: after a restart they're read back and compared (v0.2.5.8). */
    val sums = ConcurrentHashMap<Long, Long>()
    @Volatile var complete = false
}

class Incoming(
    val peer: Peer, val xfer: String, @Volatile var streams: Int,
    /** Every file of the transfer, the finished ones too: what isn't in here is forgotten at the next break (seen 26 Dec). */
    val files: Map<Int, InFile>,
    val dirs: List<Pair<File, Long>>, val ev: TransferEvent, val renamed: Int, val chunk: Int,
    /** The sender's number for this try (0: an older Velox). */
    val tryNo: Int = 0
) {
    /** The links that have brought a whole piece. */
    val lanes: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    val ended = AtomicInteger(0)
    val finished = AtomicBoolean(false)
    val datesOk = AtomicInteger(0)
    val datesFailed = AtomicInteger(0)
    val pendingFiles = AtomicInteger(files.values.count { it.size > 0 && !it.complete })
    /** Files that haven't got all their pieces yet, and small ones that have and wait for the others of their group (v0.2.5.8). */
    val filling = AtomicInteger(pendingFiles.get())
    val group = ArrayList<InFile>()
    val syncNs = java.util.concurrent.atomic.AtomicLong()
    val scan = ConcurrentLinkedQueue<String>()
    /** The connections this attempt runs over: closed with it, so none of them writes into the next one (v0.2.4). */
    val conns: MutableSet<Proto.Conn> = ConcurrentHashMap.newKeySet()
    /** The clock starts at the first byte, not at the offer (setting up a route isn't transfer time). */
    val gotData = AtomicBoolean(false)
    @Volatile var setupMs = 0L
}

object Receiver {
    private val incoming = ConcurrentHashMap<String, Incoming>()
    /** Paused transfers whose streams have stopped: the card stays, the half-files and record are kept. */
    private val parked = ConcurrentHashMap<String, TransferEvent>()
    fun busy(xfer: String) = incoming.containsKey(xfer) || parked.containsKey(xfer)
    fun isParked(xfer: String) = parked.containsKey(xfer)

    /** The sender changed the stream count after the offer (its route switched). */
    fun setStreams(xfer: String, n: Int) { if (n > 0) incoming[xfer]?.let { it.streams = n; it.ev.streams = n } }

    fun setPaused(xfer: String, on: Boolean, p: String = "the other device") {
        val ev = incoming[xfer]?.ev ?: parked[xfer] ?: return
        if (ev.moving.isEmpty() && ev.paused != on && ev.startMs > 0) Sender.said(ev, on, "on ${p}")
        ev.applyPause(on)
        if (!on && parked.containsKey(xfer)) ev.status = "Continuing…"
    }

    fun userPause(p: Peer, ev: TransferEvent, on: Boolean) {
        ev.applyPause(on)
        if (!on && parked.containsKey(ev.xfer)) ev.status = if (p.control != null) "Continuing…" else "Will continue when ${p.name} is back"
    }

    /** Tries that ended here and that the sender may not know about: it's told at once, or on the next connection (v0.2.5). */
    private val lostAt = ConcurrentHashMap<String, JSONObject>()
    private fun tellLost(p: Peer, xfer: String) { val j = lostAt[xfer] ?: return; if (Core.send(p, j)) lostAt.remove(xfer, j) }

    /** Which pieces are here: the sender asks when one of two links died. */
    fun onHave(p: Peer, xfer: String) {
        val inc = incoming[xfer] ?: run { Core.send(p, Proto.obj("t" to "xfer_have_a", "xfer" to xfer, "gone" to true)); return }
        val whole = JSONArray(); val have = JSONObject()
        for (f in inc.files.values) if (f.complete || f.size == 0L) whole.put(f.index) else if (f.doneChunks.isNotEmpty()) have.put(f.index.toString(), JSONArray(f.doneChunks.toList()))
        Core.send(p, Proto.obj("t" to "xfer_have_a", "xfer" to xfer, "skip" to whole, "have" to have))
    }
    /** The sender has sent everything and heard nothing: "saving" while pieces are still being written here. */
    fun state(xfer: String): String { val i = incoming[xfer] ?: return "gone"; return if (i.conns.isNotEmpty()) "saving" else "waiting" }

    /** Connected again: ask the sender to go on with anything resumed here while it was away. */
    fun onReconnect(p: Peer) {
        for ((x, ev) in parked) if (p.events.value.contains(ev)) tellLost(p, x)
        for ((x, ev) in parked) if (!ev.paused && p.events.value.contains(ev)) Core.send(p, Proto.obj("t" to "pause", "xfer" to x, "on" to false))
    }

    /**
     * The link broke (v0.2.3): everything is kept and the card waits for the sender, who goes on by itself over the next
     * link. Only after 2 minutes without it does the card say Interrupted.
     */
    private fun hold(inc: Incoming, why: String) {
        if (!inc.finished.compareAndSet(false, true)) return
        incoming.remove(inc.xfer)
        Core.activeBulk.decrementAndGet()
        for (c in inc.conns) try { c.close() } catch (_: Exception) {}
        flush(inc)
        for (f in inc.files.values) try { f.raf?.close(); f.raf = null } catch (_: Exception) {}
        Resume.saveIn(inc)
        val ev = inc.ev
        // Velox changes the route itself: that's no broken link (v0.2.5.3), here or in the log file's name.
        Dbg.log("xfer", "the link with ${inc.peer.name} ${if (ev.moving.isNotEmpty()) "changes" else "broke"} at ${Platform.size(ev.done.get())} ($why): waiting for it to go on")
        ev.applyPause(false); ev.startMs = 0
        parked[inc.xfer] = ev
        ev.status = "Waiting for ${inc.peer.name}…"; ev.detail = ""
        lostAt[inc.xfer] = Proto.obj("t" to "xfer_lost", "xfer" to inc.xfer, "try" to inc.tryNo, "why" to why)
        tellLost(inc.peer, inc.xfer)
        History.touch(); Core.tick.value = now()
        thread(isDaemon = true, name = "xfer-hold") {
            val until = now() + 120_000
            while (now() < until && parked[inc.xfer] === ev) Thread.sleep(1000)
            if (parked[inc.xfer] === ev && !ev.paused && parked.remove(inc.xfer, ev)) {
                ev.status = "Interrupted: $why"; ev.detail = "kept ${Platform.size(ev.done.get())}; you'll be asked to continue"
                ev.finished = true; ev.ok = false; ev.endMs = now(); if (ev.startMs == 0L) ev.startMs = ev.endMs
                History.touch(); Core.tick.value = now()
            }
        }
    }

    /** All streams stopped because of a pause: keep everything and wait for Resume. */
    private fun park(inc: Incoming) {
        if (!inc.finished.compareAndSet(false, true)) return
        incoming.remove(inc.xfer)
        Core.activeBulk.decrementAndGet(); flush(inc)
        for (f in inc.files.values) try { f.raf?.close(); f.raf = null } catch (_: Exception) {}
        Resume.saveIn(inc)
        val ev = inc.ev
        if (!Turn.knows(inc.peer)) Turn.gone(inc.xfer)
        if (!ev.paused) ev.applyPause(true)
        parked[inc.xfer] = ev
        ev.status = "Paused"
        ev.detail = "paused at ${Platform.size(ev.done.get())}; press Resume to continue (also after the app restarts)"
        History.touch()
    }

    fun onOffer(p: Peer, cc: ControlConn, j: JSONObject) {
        val xfer = j.getString("xfer")
        // Offered again (v0.2.4): the sender has given up on the try this device still waits for (its "link broke" got
        // lost). What's here is kept, and this offer is the one that counts. Before, both waited for each other for ever.
        val again = incoming[xfer]?.also { hold(it, "${p.name} offers it again") } != null
        // Swiped away while something ran: it finishes that and quits; nothing new comes in (v0.2.2).
        if (Core.closing) { cc.send(Proto.obj("t" to "reject", "xfer" to xfer, "reason" to "Velox on ${Core.myName} is closing")); return }
        Quiet.touch()
        Turn.offered(p, xfer, j.optString("title").ifEmpty { "a file" })?.let { cc.send(Proto.obj("t" to "wait", "xfer" to xfer, "why" to it)); return }
        if (Core.activeBulk.get() > 0 || (!Turn.knows(p) && p.offerOutstanding && Core.myId < p.id)) {
            if (!Turn.knows(p)) Turn.gone(xfer)
            val why = if (incoming.isNotEmpty()) "${Core.myName} is receiving another transfer" else if (Core.activeBulk.get() > 0) "${Core.myName} is busy with another transfer" else "both sent at once; this one goes next"
            cc.send(Proto.obj("t" to "wait", "xfer" to xfer, "why" to why)); return
        }
        // Velox was started anew since: what's here is read back first (v0.2.5.8). The sender asks again meanwhile.
        if (j.optBoolean("resume") || again) Safe.checking(xfer)?.let { if (!Turn.knows(p)) Turn.gone(xfer); cc.send(Proto.obj("t" to "wait", "xfer" to xfer, "why" to it)); return }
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
            // A file as it's offered: already here (same name, size and date), or needed.
            fun fresh(o: JSONObject) {
                val i = o.getInt("i"); val mtime = o.optLong("mtime", 0); val size = o.getLong("size")
                total += size; count++
                var f = File(root, Platform.safeRel(o.getString("path")))
                if (f.exists()) {
                    if (f.length() == size && abs(f.lastModified() - mtime) <= 2000) { skip.put(i); files[i] = InFile(i, f, size, mtime).apply { complete = true; remaining.set(0) }; return }
                    f = Platform.uniqueName(f)
                }
                need += size
                files[i] = InFile(i, f, size, mtime)
            }
            // Continuing an interrupted transfer: reuse the kept half-files and say which pieces are here.
            val rec = if (j.optBoolean("resume") || again) Resume.inRecord(xfer)?.takeIf { j.optBoolean("resume") || it.optInt("chunk") == j.optInt("chunk") } else null
            val haveJ = JSONObject()
            if (rec != null) {
                val chunk = rec.optInt("chunk", 8 shl 20).toLong()
                val ra = rec.getJSONArray("files")
                for (k in 0 until ra.length()) {
                    val o = ra.getJSONObject(k)
                    val i = o.getInt("i"); val size = o.getLong("size")
                    total += size; count++
                    if (o.optBoolean("complete")) { skip.put(i); files[i] = InFile(i, File(o.getString("final")), size, o.optLong("mtime")).apply { complete = true; remaining.set(0) }; continue }
                    val f = InFile(i, File(o.getString("final")), size, o.optLong("mtime"))
                    val d = o.optJSONArray("done")
                    if (f.part.exists() && d != null) for (x in 0 until d.length()) f.doneChunks.add(d.getLong(x))
                    o.optJSONObject("sums")?.let { s -> for (x in s.keys()) if (x.toLong() in f.doneChunks) f.sums[x.toLong()] = s.getLong(x) }
                    var got = 0L
                    for (c in f.doneChunks) got += minOf(chunk, size - c * chunk).coerceAtLeast(0)
                    f.remaining.set(size - got)
                    need += size - got
                    if (f.doneChunks.isNotEmpty()) haveJ.put(i.toString(), JSONArray(f.doneChunks.toList()))
                    files[i] = f
                }
                rec.optJSONArray("dirs")?.let { da -> for (k in 0 until da.length()) { val o = da.getJSONObject(k); dirs += File(o.getString("path")) to o.optLong("mtime") } }
                // Files the record doesn't know (0.2.4 forgot the finished ones at the second break): looked up like new ones.
                for (k in 0 until arr.length()) { val o = arr.getJSONObject(k); if (!o.optBoolean("dir") && o.getInt("i") !in files) fresh(o) }
            }
            if (rec == null) for (k in 0 until arr.length()) {
                val o = arr.getJSONObject(k)
                if (o.optBoolean("dir")) dirs += File(root, Platform.safeRel(o.getString("path"))) to o.optLong("mtime", 0) else fresh(o)
            }
            val free = root.usableSpace
            if (free < need + (50L shl 20)) {
                cc.send(Proto.obj("t" to "reject", "xfer" to xfer,
                    "reason" to "Not enough space on ${Core.myName}: needs ${Platform.size(need)}, ${Platform.size(free)} free"))
                return
            }
            // The sender's own name for the batch (v0.2.2); an older Velox doesn't send one.
            val names = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { !it.optBoolean("dir") }.map { it.optString("path") }
            val title = if (count == 1) names.firstOrNull()?.substringAfterLast('/') ?: "file" else j.optString("title").ifEmpty { batchTitle(names) }
            if (count > 0 && files.values.all { it.complete } && dirs.isEmpty()) {
                // Everything is already here: say so, nothing to receive.
                val ev = TransferEvent(xfer, false, title, total, count)
                ev.skipped = total; ev.done.set(total); ev.ok = true; ev.finished = true; ev.startMs = 0
                ev.status = "Already here"; ev.detail = "nothing to receive ($count file${if (count == 1) "" else "s"} already saved)"
                val old = parked.remove(xfer)
                if (old == null) p.add(ev) else { old.applyPause(false); old.done.set(total); old.ok = true; old.finished = true; old.endMs = now(); if (old.startMs == 0L) old.startMs = old.endMs; old.status = "Received"; old.detail = ""; old.paths = files.values.sortedBy { it.index }.take(500).map { it.final.absolutePath }; History.touch() }
                Resume.deleteIn(xfer, parts = false)
                cc.send(Proto.obj("t" to "already", "xfer" to xfer))
                // Asked for, and it had come before: the installer opens all the same.
                if (count == 1) velox(files.values.first().final, p)
                return
            }
            // Continuing a paused transfer: keep the same card.
            val reuse = parked.remove(xfer)
            val ev = reuse ?: TransferEvent(xfer, false, title, total, count)
            ev.names = names.take(200)
            if (reuse != null) { ev.applyPause(false); ev.status = "Receiving"; ev.confirmed.set(-1) }
            ev.done.set(total - need)
            ev.skipped = total - need
            if (skip.length() > 0 && ev.firstMs == 0L) ev.detail = "${skip.length()} already there, skipped"
            if (rec != null && ev.firstMs == 0L) ev.detail = "continued: ${Platform.size(total - need)} was already here"
            for (f in files.values) {
                f.final.parentFile?.mkdirs()
                if (f.size == 0L || f.complete) continue
                val raf = RandomAccessFile(f.part, "rw")
                if (raf.length() != f.size) raf.setLength(f.size)
                f.raf = raf
            }
            val inc = Incoming(p, xfer, j.optInt("streams", 1), files, dirs, ev, 0, rec?.optInt("chunk") ?: j.optInt("chunk", 8 shl 20), j.optInt("try"))
            lostAt.remove(xfer)
            for (f in files.values) if (!f.complete && (f.size == 0L || f.remaining.get() <= 0L)) finishFile(inc, f)
            incoming[xfer] = inc
            Core.activeBulk.incrementAndGet()
            ev.status = "Receiving"; ev.begin(); ev.streams = inc.streams
            ev.route = Routes.realRoute(Proto.routeOf(cc.remoteIp), inc.peer.plat)
            ev.paths = files.values.sortedBy { it.index }.take(500).map { it.final.absolutePath }
            if (count > 1) {
                val top = arr.getJSONObject(0).getString("path").substringBefore('/', "")
                if (top.isNotEmpty()) ev.folder = File(root, Platform.safeRel(top)).absolutePath
            }
            if (rec != null) p.events.value.filterIsInstance<TransferEvent>().filter { it.xfer == xfer && it !== ev }.forEach { Core.remove(p, it) }
            if (reuse == null || !p.events.value.contains(ev)) p.add(ev) else p.toBottom(ev)
            Resume.saveIn(inc)
            cc.send(Proto.obj("t" to "accept", "xfer" to xfer, "skip" to skip, "have" to haveJ))
            // Watchdog (v0.2.0, ghost transfers): nothing arriving for 10 s says so; for 30 s it checks with the sender,
            // and a transfer the sender no longer has ends as "Stopped" (the resume record stays).
            thread(isDaemon = true, name = "xfer-watchdog") { watch(p, inc) }
            thread(isDaemon = true, name = "velox-progress") {
                var n = 0
                while (!inc.finished.get()) {
                    Thread.sleep(400)
                    if (inc.finished.get()) break
                    Core.send(p, Proto.obj("t" to "progress", "xfer" to xfer, "done" to ev.done.get()))
                    if (++n % 5 == 0) Resume.saveIn(inc)  // keep the resume record current (every 2 s)
                }
            }
        } catch (e: Exception) {
            cc.send(Proto.obj("t" to "reject", "xfer" to xfer, "reason" to "Receiver error: ${e.message}"))
        } finally {
            // Everything was here already, or it was refused: nothing runs, so it holds nobody up (v0.2.5.5). It blocked the next one for 30 s.
            if (!incoming.containsKey(xfer) && !Turn.knows(p)) Turn.gone(xfer)
        }
    }

    /**
     * A Velox from another device (v0.2.5.5): looked at, asked for or not. Only the one you asked for opens by itself, and only
     * when it comes from the device you asked.
     */
    private fun velox(f: File, p: Peer) {
        if (!f.name.startsWith("Velox", true) || !f.name.endsWith(".apk", true)) return
        val asked = Core.apkAskedOf == p.id && now() - Core.apkAskedAt < 15 * 60_000L
        if (asked) { Core.apkAskedAt = 0L; Core.apkAskedOf = "" }
        Logs.received(f, p, asked)
    }

    private fun watch(p: Peer, inc: Incoming) {
        val ev = inc.ev
        var last = ev.done.get(); var since = now(); var said = false
        while (!inc.finished.get()) {
            Thread.sleep(1000)
            val d = ev.done.get()
            // Paused, and the streams don't end by themselves (the sender is gone): they're closed, everything is kept.
            if (ev.paused && ev.pauseStart > 0 && now() - ev.pauseStart > 12_000 && inc.conns.isNotEmpty()) for (c in inc.conns) c.close()
            if (d != last || ev.paused) { last = d; since = now(); if (said && !ev.finished && ev.status.startsWith("Waiting for")) { ev.status = "Receiving"; said = false; Core.tick.value = now() }; continue }
            val quiet = now() - since
            if (quiet >= 10_000 && !said) {
                said = true
                Dbg.log("xfer", "nothing from ${p.name} for ${quiet / 1000} s")
                ev.status = if (d <= ev.skipped) "Waiting for ${p.name} to start sending…" else "Waiting for ${p.name}…"; Core.tick.value = now()
            }
            // Every connection is gone and no new one came: nothing to wait for here.
            if (quiet >= 6_000 && inc.conns.isEmpty() && inc.gotData.get()) { hold(inc, "the link broke"); return }
            if (quiet >= 15_000) {
                val f = CompletableFuture<JSONObject>()
                Core.pending["alive:${inc.xfer}"] = f
                val asked = Core.send(p, Proto.obj("t" to "xfer_alive", "xfer" to inc.xfer))
                val a = if (asked) try { f.get(6, TimeUnit.SECONDS) } catch (_: Exception) { null } else null
                Core.pending.remove("alive:${inc.xfer}")
                if (a?.optString("state") == "offering") { hold(inc, "${p.name} is offering it again"); return }
                if (a?.optBoolean("alive") == true && a.optString("state") == "waiting" && inc.tryNo > 0 && inc.gotData.get()) { hold(inc, "${p.name} isn't sending any more"); return }
                if (a?.optBoolean("alive") == true) { Dbg.log("xfer", "${p.name} still has it: waiting on"); since = now(); continue }
                if (a == null) { hold(inc, "${p.name} didn't answer"); return }
                Dbg.log("xfer", "${p.name} ${if (a == null) "didn't answer" else "no longer has it"}: stopping (the record stays to continue later)")
                fail(inc, "Stopped: nothing arrived for 30 s", notifyPeer = asked)
                return
            }
        }
    }

    /** The sender's transfer failed on its side: end this card now (the half-files and the record stay). */
    fun stopped(xfer: String, reason: String, who: String, again: Boolean = false) {
        val inc = incoming[xfer] ?: return
        if (again) { hold(inc, reason.ifEmpty { "the link broke" }); return }
        Dbg.log("xfer", "$who stopped sending ($reason)")
        fail(inc, "Stopped on $who${if (reason.isNotEmpty()) ": $reason" else ""}", notifyPeer = false)
    }

    /** Transfers that were complete a moment ago: a stream that comes late is read to its end, not cut off. */
    private val doneLately = ConcurrentHashMap<String, Long>()
    private class BadPiece(msg: String) : Exception(msg)

    fun handleData(c: Proto.Conn, pre: JSONObject) {
        val xfer = pre.optString("xfer")
        val inc = incoming[xfer] ?: run {
            if (now() - (doneLately[xfer] ?: 0L) < 60_000) try { c.socket.soTimeout = 10_000; val b = ByteArray(1 shl 16); while (c.inp.read(b) >= 0) {} } catch (_: Exception) {}
            c.close(); return
        }
        // A stream of an older try: its pieces come again with the new one.
        val t = pre.optInt("try"); if (t > 0 && inc.tryNo > 0 && t != inc.tryNo) { c.close(); return }
        val lane = pre.optInt("lane")
        val route = c.socket.inetAddress?.hostAddress?.let { if (it == inc.peer.routeIp) inc.peer.route else Routes.realRoute(Proto.routeOf(it), inc.peer.plat) }
        // The route actually used (a switch can happen after the offer): the pair's shared state first.
        if (lane == 0 && route != null) inc.ev.route = route
        inc.conns += c
        if (inc.finished.get()) { c.close(); return }
        val buf = ByteArray(maxOf(inc.chunk, 1 shl 20))
        val crc = CRC32()
        try {
            while (true) {
                val idx = c.inp.readInt().toLong() and 0xFFFFFFFFL
                val off = c.inp.readLong()
                val len = c.inp.readInt()
                val sum = c.inp.readInt().toLong() and 0xFFFFFFFFL
                val t0 = System.nanoTime()
                if (idx == Proto.END_INDEX) break
                if (idx == Proto.PAUSE_INDEX) {
                    // The sender paused: this stream ends cleanly; when all have, the transfer is parked.
                    c.close(); inc.conns -= c
                    inc.ev.applyPause(true)
                    streamEnded(inc)
                    return
                }
                if (len < 0 || len > buf.size) throw BadPiece("a piece with a wrong length ($len)")
                Pieces.body(c.inp, buf, len) { }
                val t1 = System.nanoTime()
                crc.reset(); crc.update(buf, 0, len)
                if (crc.value != sum) throw BadPiece("a piece arrived damaged (checksum)")
                if (inc.finished.get()) { if (doneLately.containsKey(xfer)) continue else throw java.io.IOException("this try is over") }
                val f = inc.files[idx.toInt()] ?: throw BadPiece("${inc.peer.name} sent file number $idx, and this device doesn't know it")
                val piece = off / inc.chunk
                // The same piece over both links: once is enough.
                if (!f.complete && piece !in f.doneChunks) {
                    // Written in 256 KB slices, for the same reason as reading (the hidden copy stays small).
                    var done = 0
                    try {
                        val ch = f.raf?.channel ?: throw java.nio.channels.ClosedChannelException()
                        while (done < len) {
                            val bb = ByteBuffer.wrap(buf, done, minOf(SLICE, len - done))
                            var pos = off + done
                            while (bb.hasRemaining()) pos += ch.write(bb, pos)
                            done = (pos - off).toInt()
                        }
                    } catch (e: java.nio.channels.ClosedChannelException) { if (!f.complete) throw e }
                    catch (e: Exception) { throw SaveError("can't save ${f.final.name} (${e.message ?: e.javaClass.simpleName})") }
                }
                inc.ev.netNs.addAndGet(t1 - t0); inc.ev.diskNs.addAndGet(System.nanoTime() - t1)
                if (inc.gotData.compareAndSet(false, true)) {
                    inc.ev.how = howText(inc.peer, inc.ev.route); Hop.log(inc.peer); Pace.start(inc.peer, inc.ev); Routes.remoteDone(inc.peer, "its file is arriving"); MidSwitch.watch(inc.peer, inc.ev)
                    val t2 = now() - (System.nanoTime() - t0) / 1_000_000      // when its first byte came, not when the whole piece was here (v0.2.5.6)
                    if (inc.ev.startMs > 0) inc.setupMs = t2 - inc.ev.startMs
                    inc.ev.firstByte(t2)
                }
                // The first whole piece over a new link: the sender may let go of the old one now.
                if (lane > 0 && inc.lanes.add(lane)) {
                    if (Core.send(inc.peer, Proto.obj("t" to "xfer_lane", "xfer" to xfer, "lane" to lane))) {
                        if (route != null) { inc.ev.settleAt = now() + Pace.SETTLE_MS; inc.ev.route = route; inc.ev.how = howText(inc.peer, route) }
                        Dbg.log("xfer", "${inc.ev.title} arrives over ${inc.ev.via} now, without a stop"); Core.tick.value = now()
                    } else inc.lanes.remove(lane)
                }
                f.sums[piece] = crc.value
                if (f.doneChunks.add(piece)) {
                    inc.ev.done.addAndGet(len.toLong())
                    if (f.remaining.addAndGet(-len.toLong()) == 0L) { finishFile(inc, f); if (inc.pendingFiles.get() == 0) complete(inc) }
                }
            }
            c.close(); inc.conns -= c
            streamEnded(inc)
        } catch (e: Exception) {
            c.close(); inc.conns -= c
            if (inc.finished.get()) return
            if (e is BadPiece) { Dbg.log("xfer", "${inc.ev.title}: ${e.message}"); hold(inc, e.message!!); return }
            // A pause can reach us as a closed stream: give the pause message a moment before calling it a failure. The other
            // streams of a dead link end in the same moment; another link goes on (v0.2.5).
            if (!inc.ev.paused) Thread.sleep(1500)
            if (inc.finished.get()) return
            if (inc.ev.paused && !inc.ev.cancelled) streamEnded(inc)
            else if (e is SaveError || inc.ev.cancelled) fail(inc, e.message ?: e.toString())
            else if (inc.conns.isEmpty()) hold(inc, e.message ?: "the link broke")
        }
    }

    /** All its pieces are here: a big one goes out to the storage at once, small ones together, and the last one takes the rest along (v0.2.5.8). */
    private fun finishFile(inc: Incoming, f: InFile) {
        if (f.size <= 0) { try { f.final.createNewFile(); f.complete = true; named(inc, f) } catch (e: Exception) { fail(inc, e.message ?: e.toString()) }; return }
        val last = inc.filling.decrementAndGet() <= 0
        val go = synchronized(inc.group) { inc.group += f; if (last || f.size >= Safe.SMALL || inc.group.size >= Safe.GROUP) ArrayList(inc.group).also { inc.group.clear() } else null }
        if (go != null) save(inc, go)
    }
    /** What's still waiting for its group, before this try ends. */
    private fun flush(inc: Incoming) { val go = synchronized(inc.group) { ArrayList(inc.group).also { inc.group.clear() } }; if (go.isNotEmpty()) save(inc, go) }
    private fun save(inc: Incoming, l: List<InFile>) {
        val t0 = System.nanoTime()
        try {
            val s = inc.ev.status; if (l.any { it.size >= 256L shl 20 } && s == "Receiving") inc.ev.status = "Saving…"
            Safe.all(l) { f -> val r = f.raf ?: RandomAccessFile(f.part, "rw"); Safe.out(r); r.close(); f.raf = null }
            for (f in l) if (!f.part.renameTo(f.final)) throw IllegalStateException("rename failed for ${f.final.name}")
            for (d in l.mapNotNull { it.final.parentFile }.distinct()) Safe.folder(d)
            if (inc.ev.status == "Saving…") inc.ev.status = s
            inc.syncNs.addAndGet(System.nanoTime() - t0)
            for (f in l) { f.complete = true; named(inc, f) }
        } catch (e: Exception) { fail(inc, e.message ?: e.toString()) }
    }

    private fun named(inc: Incoming, f: InFile) {
        try {
            if (Platform.setDate(f.final, f.mtime)) inc.datesOk.incrementAndGet() else inc.datesFailed.incrementAndGet()
            inc.scan.add(f.final.absolutePath)
            if (f.size > 0) inc.pendingFiles.decrementAndGet()        // last: at zero, everything about every file is done
        } catch (e: Exception) {
            fail(inc, e.message ?: e.toString())
        }
    }

    /**
     * One data stream ended. Everything here: done. Paused: parked when the last one has ended. Otherwise the sender isn't
     * finished: another link goes on, or it offers what's missing again (v0.2.5; never "incomplete" with the parts thrown away).
     */
    private fun streamEnded(inc: Incoming) {
        val n = inc.ended.incrementAndGet()
        if (inc.finished.get()) return
        if (inc.pendingFiles.get() == 0) { complete(inc); return }
        val all = n >= inc.streams && inc.conns.isEmpty()
        if (inc.ev.paused && !inc.ev.cancelled) {
            if (all) park(inc) else thread(isDaemon = true) { Thread.sleep(800); if (inc.conns.isEmpty() && inc.ev.paused && !inc.finished.get()) park(inc) }
        } else if (inc.conns.isEmpty()) thread(isDaemon = true) {
            Thread.sleep(3000)
            if (inc.conns.isEmpty() && !inc.finished.get() && !inc.ev.paused) hold(inc, "the sender ended before everything was here")
        }
    }

    private fun complete(inc: Incoming) {
        if (inc.finished.get()) return
        doneLately[inc.xfer] = now(); if (doneLately.size > 50) doneLately.entries.removeIf { now() - it.value > 60_000 }
        if (!inc.finished.compareAndSet(false, true)) return
        incoming.remove(inc.xfer)
        Core.activeBulk.decrementAndGet()
        if (!Turn.knows(inc.peer)) Turn.gone(inc.xfer)
        val ok = inc.pendingFiles.get() == 0
        Resume.deleteIn(inc.xfer, parts = false)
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
        val active = ev.activeMs(); val span = ev.endMs - ev.startMs
        if (ok) { PhoneSwitch.record(inc.peer, ev.route, ev.total - ev.skipped, active, false, ev.diskSlow(), ev); ev.whole() }
        if (ok && inc.syncNs.get() > 200_000_000L) Dbg.log("xfer", "${ev.title}: ${SpeedState.fmt(inc.syncNs.get() / 1e9)} s to get it onto the storage for good (all streams together)")
        if (ok) summary(ev, inc.peer.name) else Dbg.log("xfer", "receiving ${ev.title} from ${inc.peer.name} ended incomplete")
        if (ok && inc.files.size == 1) velox(inc.files.values.first().final, inc.peer)
        val dOk = inc.datesOk.get(); val dFail = inc.datesFailed.get()
        ev.status = if (ok) "Received" else "Failed: incomplete"
        val parts = mutableListOf("dates $dOk/${dOk + dFail} kept")
        if (inc.setupMs >= 3000) parts += "${SpeedState.fmt(inc.setupMs / 1000.0)} s to set up the link first"
        if (ev.detail.isNotEmpty() && !ev.detail.startsWith("paused at") && !ev.detail.startsWith("you'll be asked")) parts += ev.detail
        slowStorage(inc.peer, ev)?.let { parts += it }
        ev.detail = parts.joinToString(" · ")
        Core.send(inc.peer, Proto.obj("t" to "done", "xfer" to inc.xfer, "ok" to ok, "files" to inc.files.size,
            "bytes" to ev.done.get(), "ms" to span, "active" to active, "whole" to ev.activeMs(), "setup" to inc.setupMs, "datesOk" to dOk, "datesFailed" to dFail,
            "renamed" to inc.renamed, "error" to if (ok) null else "incomplete"))
    }

    private fun fail(inc: Incoming, msg: String, notifyPeer: Boolean = true) {
        if (!inc.finished.compareAndSet(false, true)) return
        incoming.remove(inc.xfer)
        Core.activeBulk.decrementAndGet()
        if (!Turn.knows(inc.peer)) Turn.gone(inc.xfer)
        val cancelled = msg.startsWith("Cancelled")
        if (cancelled) { cleanup(inc); Resume.deleteIn(inc.xfer, parts = true) }
        else {
            // Interrupted, not cancelled: keep the half-files and the record, to continue later.
            for (f in inc.files.values) try { f.raf?.close(); f.raf = null } catch (_: Exception) {}
            Resume.saveIn(inc)
        }
        inc.ev.applyPause(false)
        inc.ev.status = if (cancelled || msg.startsWith("Stopped")) msg else "Interrupted: $msg"
        if (!cancelled) inc.ev.detail = "kept ${Platform.size(inc.ev.done.get())}; you'll be asked to continue"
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
        parked.remove(xfer)?.let { ev ->
            val p = Core.peers.value.firstOrNull { it.events.value.contains(ev) }
            if (notify && p != null) Core.send(p, Proto.obj("t" to "cancel", "xfer" to xfer))
            Resume.deleteIn(xfer, parts = true)
            ev.applyPause(false); ev.cancelled = true
            ev.status = if (notify) "Cancelled" else "Cancelled by ${p?.name ?: "the sender"}"
            ev.finished = true; ev.ok = false; ev.endMs = now()
            History.touch(); return
        }
        val inc = incoming[xfer] ?: return
        if (notify) Core.send(inc.peer, Proto.obj("t" to "cancel", "xfer" to xfer))
        fail(inc, if (notify) "Cancelled" else "Cancelled by ${inc.peer.name}", notifyPeer = false)
    }
}
