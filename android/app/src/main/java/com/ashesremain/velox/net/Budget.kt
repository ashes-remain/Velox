package com.ashesremain.velox.net

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Thrown when the Stop button was pressed or the time budget ran out. */
class OutOfTime(msg: String) : Exception(msg)

/**
 * One clock for route setups and tests. A test sets a hard end for the whole run and a share for each step; every
 * wait in a setup goes through [await] / [sleep], which give up as soon as the share ends or Stop is pressed. Outside
 * a test there is no limit unless a caller sets one (switching routes before a transfer gets 25 s).
 *
 * Each run belongs to the thread that started it and the threads it starts: a transfer running beside a test (or
 * a message arriving meanwhile) is never cut short by the test's clock.
 */
object Budget {
    private class Run(@Volatile var end: Long) {
        @Volatile var stepEnd = end
        @Volatile var stopped = false
        @Volatile var done = false
        /** v0.2.0 deep tests: the run gives up only after this long with nothing happening (0: no such rule). */
        @Volatile var idleMs = 0L
        @Volatile var lastProgress = now()
        val started = now()
        val cleanups = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    }
    private val cur = InheritableThreadLocal<Run?>()
    private val runs = java.util.concurrent.CopyOnWriteArrayList<Run>()
    private fun run(): Run? = cur.get()?.takeIf { !it.done }

    fun start(totalMs: Long) { val r = Run(now() + totalMs); cur.set(r); runs += r }
    fun finish() { cur.get()?.let { it.done = true; it.cleanups.clear(); runs -= it }; cur.set(null) }
    val active get() = run() != null
    /** Any run going on, on any thread (a setup or a test): for quiet mode. */
    fun anyActive() = runs.any { !it.done && !it.stopped && now() - it.started < 7 * 60_000L && now() < it.end + 30_000 }   // v0.2.1: a forgotten run can't keep the phone awake
    val stopped get() = run()?.stopped == true

    /** Runs [block] with at most [ms] of the run's time; the next step can't be eaten into. */
    fun <T> step(ms: Long, block: () -> T): T {
        val r = run() ?: return block()
        val prev = r.stepEnd
        r.stepEnd = minOf(r.end, prev, now() + ms)   // a step inside a step never outlasts it
        try { return block() } finally { r.stepEnd = prev }
    }

    fun left(): Long {
        val r = run() ?: return Long.MAX_VALUE / 4
        if (r.stopped) return 0
        var e = minOf(r.end, r.stepEnd)
        if (r.idleMs > 0) e = minOf(e, r.lastProgress + r.idleMs)
        return (e - now()).coerceAtLeast(0)
    }
    fun over() = stopped || left() <= 0
    /** Ran out because nothing happened for the idle time (not the hard limit). */
    fun stalled(): Boolean { val r = run() ?: return false; return r.idleMs > 0 && now() - r.lastProgress >= r.idleMs && now() < minOf(r.end, r.stepEnd) }
    fun check() { if (stopped) throw OutOfTime("stopped"); if (left() <= 0) throw OutOfTime(if (stalled()) "stalled" else "not in time") }

    /** This run waits as long as something keeps happening, and gives up after [ms] of silence. */
    fun idle(ms: Long) { run()?.let { it.idleMs = ms; it.lastProgress = now() } }

    /** Something happened (a log line, bytes moving, a prompt still open): the idle clock starts again. */
    fun progress() { val t = now(); for (r in runs) r.lastProgress = t }

    /**
     * v0.2.1: waiting for the user (the join pop-up) is never on the clock. Called in the wait loop: every run going on
     * keeps at least 90 s ahead, and the idle clock starts again, so the test resumes with its time intact.
     */
    @Volatile private var heldUntil = 0L
    fun hold() {
        val t = now()
        heldUntil = t + 2_500
        for (r in runs) { if (r.end < t + 90_000) r.end = t + 90_000; if (r.stepEnd < t + 90_000) r.stepEnd = t + 90_000; r.lastProgress = t }
    }

    /** v0.2.1: this run has at least [ms] left (a host keeps its group open until the joiner has really given up). */
    fun atLeast(ms: Long) { val r = run() ?: return; val t = now() + ms; if (r.end < t) r.end = t; if (r.stepEnd < t) r.stepEnd = t; r.lastProgress = now() }

    /** Caps a timeout to what's left. */
    fun cap(ms: Long): Long = minOf(ms, left())

    /** Something to undo if the run is stopped (a group, a hotspot, a joined network). */
    fun onStop(f: () -> Unit) { run()?.cleanups?.add(f) }

    /** This thread's run, to stop just that one later (null outside a run). */
    fun handle(): Any? = run()

    /** Stops one run (a switch the leader gave up on), leaving any others alone. */
    fun stopRun(h: Any?) {
        val r = h as? Run ?: return
        r.stopped = true
        for (f in r.cleanups) try { f() } catch (_: Exception) {}
        r.cleanups.clear()
    }

    /** The Stop button: stops every run going on. */
    fun stop() {
        Dbg.log("budget", "Stop pressed")
        for (r in runs) {
            r.stopped = true
            for (f in r.cleanups) try { f() } catch (_: Exception) {}
            r.cleanups.clear()
        }
        Routes.manualJoin.value = null
    }

    fun sleep(ms: Long) {
        val until = now() + cap(ms)
        while (now() < until && !stopped) Thread.sleep(minOf(200L, until - now()).coerceAtLeast(1))
    }

    /** Waits for [f] up to [ms] (capped), in small slices so Stop is immediate. Null on timeout. */
    fun <T> await(f: Future<T>, ms: Long): T? {
        var until = now() + cap(ms)
        while (true) {
            if (stopped) return null
            // A wait for the user (the join pop-up, here or on the other device) holds every wait meanwhile.
            if (now() < heldUntil) until = maxOf(until, now() + 1_000)
            val slice = minOf(200L, until - now())
            if (slice <= 0) return null
            try { return f.get(slice, TimeUnit.MILLISECONDS) }
            catch (_: TimeoutException) {}
            catch (e: ExecutionException) { throw (e.cause as? Exception) ?: e }
        }
    }
}

/** What Velox did, step by step: "More → Copy debug log" puts it on the clipboard. */
object Dbg {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    private val full = SimpleDateFormat("yyyyMMdd HH:mm:ss.SSS", Locale.US)
    /** v0.2.0: the log is also written to a file per day and kept for a day, so it survives restarts, Quit and updates. */
    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var loaded = false

    /**
     * Which device this work is about (v0.2.4): threads started from it inherit it, so nobody has to say it at every line.
     * It stands at the end of the line in the file (" @1a2b3c4d") and never in what's copied.
     */
    private val about = InheritableThreadLocal<String?>()
    fun with(p: Peer?) { about.set(p?.id?.takeIf { !it.startsWith("bt-") }?.replace("-", "")?.take(8)) }
    private val mark = Regex(" @([0-9a-f]{8})$")
    fun whose(l: String): String = mark.find(l)?.groupValues?.get(1) ?: ""
    fun plain(l: String) = l.replace(mark, "")

    private fun dir(): java.io.File? = try { java.io.File(Core.ctx.filesDir, "logs").also { it.mkdirs() } } catch (_: Throwable) { null }

    /** Marks the start in the file, and drops what's older than a day. */
    fun load() {
        if (loaded) return
        loaded = true
        disk.execute {
            try {
                val d = dir() ?: return@execute
                d.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 26 * 3600_000L) it.delete() }
                val pr = Core.ctx.prefs(); val was = pr.getString("log_ver", "") ?: ""
                if (was != Proto.VERSION) pr.edit().putString("log_ver", Proto.VERSION).apply()
                val had = d.listFiles()?.any { it.length() > 0 } == true
                if (had) java.io.File(d, "vlx-${day.format(Date())}.log").appendText("${fmt.format(Date())} [log] ──── " +
                    (if (was.isNotEmpty() && was != Proto.VERSION) "Updated from Velox $was to ${Proto.VERSION}" else "Velox ${Proto.VERSION} started again") + " (lines above are from before) ────\n")
            } catch (_: Throwable) {}
        }
    }

    fun log(tag: String, msg: String) {
        val l = "${synchronized(fmt) { fmt.format(Date()) }} [$tag] $msg"
        android.util.Log.d("Velox", l)
        val who = about.get(); val out = l + if (who == null) "" else msg.split('\n').let { if (it.size > 1) "" else " @$who" }
        synchronized(lines) { lines.addLast(out); while (lines.size > 3000) lines.removeFirst() }
        try {
            disk.execute { try { dir()?.let { java.io.File(it, "vlx-${day.format(Date())}.log").appendText(out + "\n") } } catch (_: Throwable) {} }
        } catch (_: Throwable) {}
    }

    class Line(val at: Long, val text: String)
    /** Every line kept, oldest first, from the files (what's in memory is only the newest part). Lines of another day start with it. */
    fun all(): List<Line> {
        try { disk.submit {}.get(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {}
        val today = day.format(Date()); val out = ArrayList<Line>(); var last = 0L
        for (f in dir()?.listFiles()?.filter { it.name.startsWith("vlx-") }?.sortedBy { it.name } ?: emptyList()) {
            val d = f.name.substring(4, 12)
            try { f.forEachLine { l ->
                val t = if (l.length > 12 && l[2] == ':' && l[5] == ':') try { full.parse("$d ${l.substring(0, 12)}")!!.time } catch (_: Exception) { last } else last
                last = t; out += Line(t, (if (d == today) "" else "$d ") + l)
            } } catch (_: Exception) {}
        }
        return out
    }

    /** What stands on top of every log: this phone, its Wi-Fi and what's switched on. */
    fun head(): String = "Velox ${Proto.VERSION} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n" +
        "Wi-Fi: ${Platform.linkInfo().let { o -> if (o.optInt("linkMbps") <= 0) (if (!Radios.wifiOn()) "off" else "not on a network (Wi-Fi Direct only)") else listOf(Beacon.wifiSsid(), o.optString("standard"), PhoneSwitch.bandText(o.optInt("freq")), SpeedState.link(o.optInt("linkMbps"))).filter { it.isNotEmpty() }.joinToString(" · ") }}" +
        " · Bluetooth: ${if (Radios.btOn()) "on" else "off"} · Location: ${if (Radios.locationOn()) "on" else "off"}\nAddresses: " + try {
            java.net.NetworkInterface.getNetworkInterfaces().toList().filter { ni -> ni.isUp && !ni.isLoopback && listOf("rmnet", "r_rmnet", "ccmni", "epdg", "dummy").none { ni.name.startsWith(it) } }.joinToString(", ") { ni ->
                ni.name + "=" + ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().joinToString("/") { it.hostAddress ?: "" }
            }
        } catch (_: Exception) { "?" }
}
