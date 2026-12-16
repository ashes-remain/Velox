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
 */
object Budget {
    @Volatile private var end = Long.MAX_VALUE          // the whole run
    @Volatile private var stepEnd = Long.MAX_VALUE      // the current step
    @Volatile var stopped = false; private set
    private val cleanups = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun start(totalMs: Long) { stopped = false; end = now() + totalMs; stepEnd = end; cleanups.clear() }
    fun finish() { stopped = false; end = Long.MAX_VALUE; stepEnd = Long.MAX_VALUE; cleanups.clear() }
    val active get() = end != Long.MAX_VALUE

    /** Runs [block] with at most [ms] of the run's time; the next step can't be eaten into. */
    fun <T> step(ms: Long, block: () -> T): T {
        val prev = stepEnd
        stepEnd = minOf(end, prev, now() + ms)   // a step inside a step never outlasts it
        try { return block() } finally { stepEnd = prev }
    }

    fun left(): Long = if (stopped) 0 else (minOf(end, stepEnd) - now()).coerceAtLeast(0)
    fun over() = stopped || left() <= 0
    fun check() { if (stopped) throw OutOfTime("stopped"); if (left() <= 0) throw OutOfTime("not in time") }

    /** Caps a timeout to what's left. */
    fun cap(ms: Long): Long = minOf(ms, left())

    /** Something to undo if the run is stopped (a group, a hotspot, a joined network). */
    fun onStop(f: () -> Unit) { if (active) cleanups += f }

    /** The Stop button. */
    fun stop() {
        stopped = true
        Dbg.log("budget", "Stop pressed")
        for (f in cleanups) try { f() } catch (_: Exception) {}
        cleanups.clear()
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
            "Wi-Fi: ${Platform.linkInfo()}\nAddresses: " + try {
                java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.joinToString(", ") { ni ->
                    ni.name + "=" + ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().joinToString("/") { it.hostAddress ?: "" }
                }
            } catch (_: Exception) { "?" }
        return head + "\n\n" + synchronized(lines) { lines.joinToString("\n") }
    }
}
