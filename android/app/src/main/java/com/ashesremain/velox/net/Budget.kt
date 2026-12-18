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
    private class Run(val end: Long) {
        @Volatile var stepEnd = end
        @Volatile var stopped = false
        @Volatile var done = false
        val cleanups = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    }
    private val cur = InheritableThreadLocal<Run?>()
    private val runs = java.util.concurrent.CopyOnWriteArrayList<Run>()
    private fun run(): Run? = cur.get()?.takeIf { !it.done }

    fun start(totalMs: Long) { val r = Run(now() + totalMs); cur.set(r); runs += r }
    fun finish() { cur.get()?.let { it.done = true; it.cleanups.clear(); runs -= it }; cur.set(null) }
    val active get() = run() != null
    val stopped get() = run()?.stopped == true

    /** Runs [block] with at most [ms] of the run's time; the next step can't be eaten into. */
    fun <T> step(ms: Long, block: () -> T): T {
        val r = run() ?: return block()
        val prev = r.stepEnd
        r.stepEnd = minOf(r.end, prev, now() + ms)   // a step inside a step never outlasts it
        try { return block() } finally { r.stepEnd = prev }
    }

    fun left(): Long { val r = run() ?: return Long.MAX_VALUE / 4; return if (r.stopped) 0 else (minOf(r.end, r.stepEnd) - now()).coerceAtLeast(0) }
    fun over() = stopped || left() <= 0
    fun check() { if (stopped) throw OutOfTime("stopped"); if (left() <= 0) throw OutOfTime("not in time") }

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
        val until = now() + cap(ms)
        while (true) {
            if (stopped) return null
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

    fun log(tag: String, msg: String) {
        val l = "${fmt.format(Date())} [$tag] $msg"
        synchronized(lines) { lines.addLast(l); while (lines.size > 1500) lines.removeFirst() }
        android.util.Log.d("Velox", l)
    }

    fun text(): String {
        val head = "Velox ${Proto.VERSION} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n" +
            "Wi-Fi: ${Platform.linkInfo().let { o -> listOf(o.optString("standard"), PhoneSwitch.bandText(o.optInt("freq")), SpeedState.link(o.optInt("linkMbps"))).filter { it.isNotEmpty() }.joinToString(" · ") }}\nAddresses: " + try {
                java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.joinToString(", ") { ni ->
                    ni.name + "=" + ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().joinToString("/") { it.hostAddress ?: "" }
                }
            } catch (_: Exception) { "?" }
        return head + "\n\n" + synchronized(lines) { lines.joinToString("\n") }
    }
}
