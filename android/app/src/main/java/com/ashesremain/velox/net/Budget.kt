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
     * keeps at least 30 s ahead, and the idle clock starts again, so the test resumes with its time intact.
     */
    @Volatile private var heldUntil = 0L
    fun hold() {
        val t = now()
        heldUntil = t + 2_500
        for (r in runs) { if (r.end < t + 30_000) r.end = t + 30_000; if (r.stepEnd < t + 30_000) r.stepEnd = t + 30_000; r.lastProgress = t }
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
    /** v0.2.0: the log is also written to a file per day and kept for a day, so it survives restarts, Quit and updates. */
    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var loaded = false

    private fun dir(): java.io.File? = try { java.io.File(Core.ctx.filesDir, "logs").also { it.mkdirs() } } catch (_: Throwable) { null }

    /** Reads what earlier runs wrote today and yesterday (the last ~1500 lines), once, at start. */
    fun load() {
        if (loaded) return
        loaded = true
        disk.execute {
            try {
                val d = dir() ?: return@execute
                // Older than a day: gone.
                d.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 26 * 3600_000L) it.delete() }
                val old = d.listFiles()?.sortedBy { it.name }?.flatMap { f -> f.readLines().map { (if (f.name.contains(day.format(Date()))) "" else f.name.substring(4, 12) + " ") + it } } ?: emptyList()
                synchronized(lines) {
                    val now = lines.toList(); lines.clear()
                    for (l in old.takeLast(1500)) lines.addLast(l)
                    if (old.isNotEmpty()) lines.addLast("${fmt.format(Date())} [log] ──── Velox started again (lines above are from before) ────")
                    for (l in now) lines.addLast(l)
                    while (lines.size > 3000) lines.removeFirst()
                }
            } catch (_: Throwable) {}
        }
    }

    fun log(tag: String, msg: String) {
        val l = "${fmt.format(Date())} [$tag] $msg"
        synchronized(lines) { lines.addLast(l); while (lines.size > 3000) lines.removeFirst() }
        android.util.Log.d("Velox", l)
        try {
            disk.execute {
                try { dir()?.let { java.io.File(it, "vlx-${day.format(Date())}.log").appendText(l + "\n") } } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    fun text(): String {
        val head = "Velox ${Proto.VERSION} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n" +
            "Wi-Fi: ${Platform.linkInfo().let { o -> if (o.optInt("linkMbps") <= 0) (if (!Radios.wifiOn()) "off" else "not on a network (Wi-Fi Direct only)") else listOf(o.optString("standard"), PhoneSwitch.bandText(o.optInt("freq")), SpeedState.link(o.optInt("linkMbps"))).filter { it.isNotEmpty() }.joinToString(" · ") }}\nAddresses: " + try {
                java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.joinToString(", ") { ni ->
                    ni.name + "=" + ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().joinToString("/") { it.hostAddress ?: "" }
                }
            } catch (_: Exception) { "?" }
        return head + "\n\n" + synchronized(lines) { lines.joinToString("\n") }
    }
}
