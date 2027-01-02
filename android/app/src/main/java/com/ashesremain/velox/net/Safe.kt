package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import kotlin.concurrent.thread

/**
 * Nothing is called received before it's really on the storage (v0.2.5.8). A write lands in the device's memory first; when the power goes at
 * that moment, a file with its real name could lack its last seconds. So: everything out to the storage, then the real name, then "received".
 * And after a restart in the middle of a file, the pieces that are here are read back and compared before it goes on. Safe.cs does the same on the PC.
 */
object Safe {
    /** This run of Velox: a record of another run is checked first, whatever ended it (power, crash, update). */
    val run: String = java.util.UUID.randomUUID().toString()
    /** Small files go out together: each one alone costs as much as a big one. */
    const val GROUP = 64; const val SMALL = 8L shl 20

    /** Out of the memory, onto the storage. */
    fun out(r: RandomAccessFile) { r.channel.force(true) }
    /** Many at once: the storage takes them in one go, one after the other each would wait for the last (300 small files: 46 s on a slow one). */
    fun <T> all(l: List<T>, f: (T) -> Unit) {
        if (l.size < 3) { l.forEach(f); return }
        val todo = java.util.concurrent.ConcurrentLinkedQueue(l); var bad: Throwable? = null
        (1..minOf(16, l.size)).map { thread(isDaemon = true, name = "velox-save") { while (true) { val x = todo.poll() ?: break; try { f(x) } catch (e: Throwable) { bad = e; break } } } }.forEach { it.join() }
        bad?.let { throw it }
    }
    /** The folder too: otherwise the new name can be lost though the file is there. Not every storage can. */
    fun folder(d: File?) {
        if (d == null) return
        try { val fd = android.system.Os.open(d.path, android.system.OsConstants.O_RDONLY, 0); try { android.system.Os.fsync(fd) } finally { android.system.Os.close(fd) } } catch (_: Throwable) {}
    }

    // ---------------- what's here already, read back ----------------
    class Check(val total: Long) { val read = AtomicLong(); val bad = AtomicInteger(); @Volatile var over = false
        fun percent() = if (total <= 0) 100 else (read.get() * 100 / total).toInt().coerceIn(0, 99) }
    private val checks = ConcurrentHashMap<String, Check>()

    /** Which of [pieces] aren't what arrived: number → checksum. Read from [part], a few at a time. */
    fun wrong(part: File, size: Long, chunk: Long, pieces: Map<Long, Long>, seen: (Int) -> Unit = {}): Set<Long> {
        val bad = ConcurrentHashMap.newKeySet<Long>(); val todo = java.util.concurrent.ConcurrentLinkedQueue(pieces.keys.sorted())
        val n = minOf(3, pieces.size); val ts = (0 until n).map { thread(isDaemon = true, name = "velox-check") {
            try { RandomAccessFile(part, "r").use { f ->
                val buf = ByteArray(1 shl 20); val crc = CRC32()
                while (true) {
                    val k = todo.poll() ?: break; val want = pieces[k]!!; var off = k * chunk; val end = minOf(size, off + chunk); crc.reset(); var ok = off < end
                    while (ok && off < end) { val r = synchronized(f) { f.seek(off); f.read(buf, 0, minOf(buf.size.toLong(), end - off).toInt()) }; if (r <= 0) { ok = false; break }; crc.update(buf, 0, r); off += r; seen(r) }
                    if (!ok || crc.value != want) bad += k
                }
            } } catch (_: Exception) { while (true) bad += todo.poll() ?: break }
        } }
        ts.forEach { it.join() }; return bad
    }

    /**
     * Before a file goes on after Velox was started anew. Null: nothing to check, or it's done. Else what the sender is told while it waits.
     */
    fun checking(xfer: String): String? {
        val say = { c: Check -> "${Core.myName} checks what's already here (${c.percent()} %)" }
        checks[xfer]?.let { if (!it.over) return say(it); checks.remove(xfer); return null }
        val rec = Resume.inRecord(xfer) ?: return null
        if (rec.optString("run") == run) return null
        val chunk = rec.optInt("chunk", 8 shl 20).toLong(); val files = rec.optJSONArray("files") ?: return null
        class Job(val o: JSONObject, val part: File, val size: Long, val sums: Map<Long, Long>)
        val jobs = ArrayList<Job>(); var total = 0L
        for (k in 0 until files.length()) {
            val o = files.getJSONObject(k); if (o.optBoolean("complete")) continue
            val s = o.optJSONObject("sums") ?: continue; val m = HashMap<Long, Long>(); for (x in s.keys()) m[x.toLong()] = s.getLong(x)
            if (m.isEmpty()) continue
            val size = o.getLong("size"); jobs += Job(o, File(o.getString("final") + ".velox-part"), size, m); total += m.keys.sumOf { minOf(chunk, size - it * chunk).coerceAtLeast(0) }
        }
        if (jobs.isEmpty()) return null
        val c = Check(total); checks[xfer] = c
        thread(isDaemon = true, name = "velox-check") {
            val t0 = now()
            try {
                for (j in jobs) {
                    val bad = wrong(j.part, j.size, chunk, j.sums) { c.read.addAndGet(it.toLong()) }; if (bad.isEmpty()) continue
                    c.bad.addAndGet(bad.size); val d = j.o.optJSONArray("done") ?: JSONArray(); val keep = JSONArray(); for (x in 0 until d.length()) if (d.getLong(x) !in bad) keep.put(d.getLong(x))
                    val s = j.o.getJSONObject("sums"); for (b in bad) s.remove(b.toString()); j.o.put("done", keep)
                }
                rec.put("run", run); Resume.putIn(xfer, rec)
                Dbg.log("xfer", "checked what's here of ${rec.optString("title")}: ${Platform.size(total)} in ${SpeedState.fmt((now() - t0) / 1000.0)} s, ${if (c.bad.get() == 0) "all of it right" else "${c.bad.get()} pieces wrong: they're sent again"}")
            } catch (e: Exception) { Dbg.log("xfer", "checking what's here: ${e.message}") }
            c.over = true
        }
        return say(c)
    }
}
