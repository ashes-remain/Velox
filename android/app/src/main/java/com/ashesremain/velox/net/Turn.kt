package com.ashesremain.velox.net

import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One thing at a time (v0.2.5.4, the owner's rule): the first come runs to its end, everything else queues, on both devices
 * and with any third one. A file, a speed test and a route picked by hand each need both of their devices; they get both or
 * neither. This is one device's desk, without any Android in it (tested on its own; the PC has the same one in Turn.cs).
 */
class Desk(private val clock: () -> Long) {
    class Hold(val id: String, val peer: String, val kind: String, val here: Boolean, val what: String) {
        @Volatile var seen = 0L
        /** A broken link keeps its place until then (0: it's simply held). */
        @Volatile var freeAt = 0L
        /** Since when it waited on this desk. */
        @Volatile var first = 0L
        /** Held here, and the other device hasn't said yes yet: nothing runs, so nobody is told that it does. */
        @Volatile var trial = false
        /** When its job was last looked for on this device. */
        @Volatile var looked = 0L
    }
    class Wait(val id: String, val peer: String, val kind: String, val since: Long, val first: Long) { @Volatile var at = 0L; @Volatile var elsewhere = false }
    @Volatile private var held: Hold? = null
    private val waits = LinkedHashMap<String, Wait>()
    /** What another device leads is visibly still going on here (data, a test, a question that waits for a tap). */
    var alive: (Hold) -> Boolean = { false }
    var lapsed: (Hold) -> Unit = {}
    /** A place held here needs a job that's still there (v0.2.5.5): one that ended without giving it back blocked everything. */
    var exists: (Hold) -> Boolean = { true }

    @Synchronized fun live(): Hold? {
        val h = held ?: return null; val t = clock()
        if (h.freeAt in 1..t) { held = null; return null }
        if (h.here && h.freeAt == 0L && t - h.looked > LOOK) { if (exists(h)) h.looked = t else { held = null; lapsed(h); return null } }
        if (!h.here && h.freeAt == 0L && t - h.seen > LEASE) { if (alive(h)) h.seen = t else { held = null; lapsed(h); return null } }
        return h
    }

    /**
     * [id] would like this device. Null: it's its turn. Else what's in the way: the [Hold] that runs, or the [Wait] that came
     * first. Who asked first is the same on both devices (the asker's own time, then its id), so two can't wait for each other.
     * A time from the future (that device's clock runs ahead) counts as the moment it asked here (v0.2.5.5), or it would be passed for ever.
     * One that waits for its *other* device ([elsewhere]) lets later ones pass, for two minutes; then its place is kept.
     */
    @Synchronized fun ask(id: String, peer: String, kind: String, here: Boolean, since: Long, elsewhere: Boolean, what: String): Any? {
        val t = clock(); val h = live()
        if (h?.id == id) { h.seen = t; h.freeAt = 0L; waits.remove(id); return null }
        waits.values.removeAll { t - it.at > GONE }
        val w = waits.getOrPut(id) { Wait(id, peer, kind, minOf(since, t), t) }; w.at = t; w.elsewhere = elsewhere
        if (h != null) return h
        waits.values.firstOrNull { it !== w && (it.since < w.since || it.since == w.since && it.id < id) && (!it.elsewhere || t - it.first > PATIENCE) }?.let { return it }
        waits.remove(id)
        held = Hold(id, peer, kind, here, what).also { it.seen = t; it.looked = t; it.first = w.first; it.trial = here }
        return null
    }

    /** Both devices are held: it really runs now. */
    @Synchronized fun sure(id: String) { held?.takeIf { it.id == id }?.trial = false }

    /** Over, or given back. [graceMs]: a break in the middle keeps the place that long. */
    @Synchronized fun done(id: String, graceMs: Long = 0L) {
        waits.remove(id)
        val h = held?.takeIf { it.id == id } ?: return
        if (graceMs > 0) h.freeAt = clock() + graceMs else held = null
    }
    /** The other device was busy: this one is free again at once, and the place in the row stays. */
    @Synchronized fun giveBack(id: String, peer: String, kind: String, since: Long) {
        val first = held?.takeIf { it.id == id }?.first?.takeIf { it > 0 } ?: clock()       // the two minutes don't start over with every try
        if (held?.id == id) held = null
        waits.getOrPut(id) { Wait(id, peer, kind, minOf(since, clock()), first) }.also { it.at = clock(); it.elsewhere = true }
    }

    companion object {
        /** Without a sign of life from the device that leads it, a place is free again after this. */
        const val LEASE = 30_000L
        const val GONE = 6_000L
        const val LOOK = 10_000L
        const val PATIENCE = 120_000L
        /** A link that breaks in the middle of a file keeps its place this long while the file goes on by itself. */
        const val GRACE = 30_000L
    }
}

/** The desk of this phone, and the talk with the other device's. */
object Turn {
    private val desk = Desk { now() }.also { d ->
        d.alive = { h ->
            val p = Core.peers.value.firstOrNull { it.id == h.peer }
            if (h.kind == "test") SpeedState.testingWith() == h.peer || Routes.waitingForUser()
            else p != null && Core.activeBulk.get() > 0 && Mover.liveWith(p).isNotEmpty()
        }
        // A pick has no job to look for: it's over after five minutes at the latest.
        d.exists = { h -> h.id in pinned || when (h.kind) { "file" -> Sender.isBusy(h.id); "test" -> SpeedState.running.value || SpeedState.queued.value != null; else -> now() - h.seen < 5 * 60_000L } }
        d.lapsed = { h -> if (h.here) Dbg.log("turn", "the ${word(h.kind)} with ${name(h.peer)} is over but still held this phone: let go of") else Dbg.log("turn", "no sign of ${name(h.peer)} for ${Desk.LEASE / 1000} s: its ${word(h.kind)} no longer holds this phone") }
    }
    private val keeping = ConcurrentHashMap<String, Long>()
    private fun name(id: String) = Core.allPeers().firstOrNull { it.id == id }?.name ?: "another device"
    private fun word(kind: String) = when (kind) { "test" -> "speed test"; "pick" -> "change of route"; else -> "file" }

    /** Its Velox is 0.2.5.5 or newer: it says when its hotspot is open, numbers its goodbyes and copies like a file in a test. */
    fun knows5(p: Peer) = p.version.isNotEmpty() && !Logs.newerThan("0.2.5.5", p.version)
    /** 0.2.5.6 or newer: signs of life over Bluetooth, and a question that comes twice gets its answer again. */
    fun knows6(p: Peer) = p.version.isNotEmpty() && !Logs.newerThan("0.2.5.6", p.version)
    /** The other device keeps a desk too (0.2.5.4 and newer). */
    fun knows(p: Peer) = p.version.isNotEmpty() && !Logs.newerThan("0.2.5.4", p.version)

    /** What runs here right now, whoever leads it. */
    fun live(): Desk.Hold? = desk.live()?.takeIf { !it.trial }
    private var told = ""
    /** Once a second: when what runs here begins or ends, the other devices hear of it (v0.2.5.5; 0.2.6 draws it). Only over connections that are open anyway. */
    fun tellBusy() {
        val h = live(); val id = h?.id ?: ""; if (id == told) return
        told = id; val w = h?.let { name(it.peer) } ?: ""
        for (q in Core.peers.value) if (q.control != null && q.id != h?.peer && knows5(q)) Core.send(q, Proto.obj("t" to "busy", "on" to (h != null), "with" to if (Trust.accepted(q)) w else ""))
    }
    /** Something with another device than [p] has this phone. */
    fun others(p: Peer): Boolean = live()?.let { it.peer != p.id } == true

    /** Who has to tap for the test that runs, "" when nobody has to. */
    private fun tapper(): String = if (Routes.manualJoin.value != null || Routes.asking.value) Core.myName else Routes.remoteJoin.value?.let { name(it.first) } ?: ""

    /** Another one only tries its luck here at this moment: that's over in a second, and no news for anybody (it made the lines flip). */
    private fun trying(b: Any) = b is Desk.Hold && b.trial
    /** What's in the way, in words that are true on both devices. */
    private fun why(b: Any): String = when (b) {
        is Desk.Hold -> { val o = name(b.peer); when (b.kind) {
            "test" -> tapper().let { if (it.isNotEmpty()) "the speed test needs a tap on $it" else "${Core.myName} is in a speed test with $o" }
            "pick" -> "${Core.myName} is changing its route with $o"
            else -> if (b.here) "${Core.myName} is sending a file to $o" else "${Core.myName} is receiving a file from $o"
        } }
        is Desk.Wait -> "a ${word(b.kind)} with ${name(b.peer)} came first"
        else -> ""
    }

    /**
     * Waits for the turn of [id] with [p] on both devices. "yes": both are held; "no": [live] said it's over; "gone": the
     * connection went meanwhile. [say] gets what it waits for, in words, "" when it's its turn.
     */
    fun take(p: Peer, kind: String, id: String, since: Long, what: String, live: () -> Boolean, say: (String) -> Unit): String {
        var elsewhere = false; var said = ""; var heard = 0L
        // The first reason stays until it's really over (v0.2.5.5): two that took turns made the line change six times a minute.
        fun tell(t: String) { if (t == said) heard = now(); if (t != said && (t.isEmpty() || said.isEmpty() || now() - heard > 5_000)) { said = t; heard = now(); Dbg.log("turn", if (t.isEmpty()) "$what: its turn now" else "$what: $t"); say(t) } }
        while (live()) {
            val no = desk.ask(id, p.id, kind, true, since, elsewhere, what)
            if (no == null) {
                // An older Velox has no desk: its own "busy" is all there is.
                if (!knows(p)) { desk.sure(id); if (said.isNotEmpty()) tell(""); return "yes" }
                val a = there(p, id, kind, since, what)
                if (a == null) {
                    desk.giveBack(id, p.id, kind, since)
                    if (p.control == null) { desk.done(id); return "gone" }
                } else if (a.optBoolean("ok")) { desk.sure(id); keep(p, id, kind, since, what); if (said.isNotEmpty()) tell(""); return "yes" }
                else { desk.giveBack(id, p.id, kind, since); elsewhere = true; if (!a.optBoolean("soon")) tell("Waiting: ${a.optString("why").ifEmpty { "${p.name} is busy" }}") }
            } else { elsewhere = false; if (!trying(no)) tell("Waiting: ${why(no)}") }
            Thread.sleep(600L + Crypto.rnd.nextInt(500))
        }
        done(p, id); sayEnd(p, id); return "no"
    }

    private fun there(p: Peer, id: String, kind: String, since: Long, what: String): JSONObject? {
        val f = CompletableFuture<JSONObject>(); val k = "turn:$id"
        Core.pending[k] = f
        return try { if (Core.send(p, Proto.obj("t" to "turn_ask", "id" to id, "kind" to kind, "since" to since, "age" to (now() - since).coerceAtLeast(0), "what" to what))) f.get(4, TimeUnit.SECONDS) else null }
        catch (_: Exception) { null } finally { Core.pending.remove(k, f) }
    }

    /** A sign of life every 5 s for the other device, as long as it runs here. */
    private fun keep(p: Peer, id: String, kind: String, since: Long, what: String) {
        val me = now(); keeping[id] = me
        thread(isDaemon = true, name = "velox-turn") {
            while (keeping[id] == me) {
                Thread.sleep(5_000)
                if (keeping[id] == me && desk.live()?.id == id) Core.send(p, Proto.obj("t" to "turn_ask", "id" to id, "kind" to kind, "since" to since, "age" to (now() - since).coerceAtLeast(0), "what" to what, "keep" to true)) else break
            }
            if (keeping[id] == me) sayEnd(p, id)
            keeping.remove(id, me)
        }
    }

    /** [id] is over (or a link broke in the middle: then its place is kept for [graceMs]). */
    fun done(p: Peer, id: String, graceMs: Long = 0L) {
        val mine = desk.live()?.let { it.id == id && !it.trial } == true
        if (graceMs > 0) thread(isDaemon = true) { Thread.sleep(graceMs / 2); while (id in pinned) { desk.done(id, graceMs); Thread.sleep(5_000) } }
        desk.done(id, graceMs)
        if (graceMs <= 0) { keeping.remove(id); if (mine) sayEnd(p, id) }
    }

    /** A test that belongs to a file runs: the file is stopped for it and keeps its place all the while. */
    fun pin(id: String, on: Boolean) { if (on) pinned += id else pinned -= id }
    private val pinned = ConcurrentHashMap.newKeySet<String>()

    // ---------------- the other device's side ----------------
    fun onAsk(p: Peer, cc: ControlConn, j: JSONObject) {
        val id = j.optString("id")
        // How long it has waited, not what its clock says: two clocks are never the same (v0.2.5.5).
        val since = if (j.has("age")) now() - j.optLong("age") else j.optLong("since")
        val no = desk.ask(id, p.id, j.optString("kind"), false, since, false, j.optString("what"))
        if (j.optBoolean("keep")) return
        cc.send(Proto.obj("t" to "turn_a", "id" to id, "ok" to (no == null), "soon" to (no != null && trying(no)), "why" to if (no == null) "" else why(no)))
    }
    fun onEnd(p: Peer, id: String) { desk.done(id); if (knows5(p)) Core.send(p, Proto.obj("t" to "turn_end_a", "id" to id)) }
    /** Over: said until the other device says it heard it (v0.2.5.5). One lost word held it for half a minute. */
    private fun sayEnd(p: Peer, id: String) {
        if (!knows(p)) return
        if (!knows5(p)) { Core.send(p, Proto.obj("t" to "turn_end", "id" to id)); return }
        val k = "turnend:$id"; val f = CompletableFuture<JSONObject>(); if (Core.pending.putIfAbsent(k, f) != null) return
        thread(isDaemon = true, name = "velox-turn-end") {
            try { for (n in 1..15) {
                if (n > 1 && desk.live()?.id == id) return@thread         // it runs again
                val went = Core.send(p, Proto.obj("t" to "turn_end", "id" to id))
                if (went && try { f.get(2, TimeUnit.SECONDS); true } catch (_: Exception) { false }) return@thread
                if (!went) Thread.sleep(2_000)
            } } finally { Core.pending.remove(k, f) }
        }
    }

    /** A file is offered: null when it may come now, else why not. One from an older Velox takes its turn here. */
    fun offered(p: Peer, xfer: String, title: String): String? {
        val h = desk.live()
        if (h?.id == xfer) return null
        if (h == null && knows(p)) return null
        val no = desk.ask(xfer, p.id, "file", false, now(), false, title) ?: return null
        return why(no)
    }
    /** A file that came from an older Velox is over here. */
    fun gone(xfer: String) = desk.done(xfer)
}

/**
 * A test counts only when nothing else had the air (v0.2.5.4). With 0.2.5.4 on both sides the desk sees to that; an older Velox can
 * still start something in the middle. Stopped or overlapped: what was known before the test is put back.
 */
object Unclean {
    private fun keys(p: Peer): List<String> = Core.ctx.prefs().all.keys.filter { k -> k == "aub" || k.contains(p.id) && listOf("rs_", "rt_", "hr_", "auh_", "aus_", "rf_").any { k.startsWith(it) } }
    fun keep(p: Peer): Map<String, Any?> { val all = Core.ctx.prefs().all; return keys(p).associateWith { all[it] } }
    fun back(p: Peer, was: Map<String, Any?>) {
        val e = Core.ctx.prefs().edit()
        for (k in keys(p)) if (k !in was) e.remove(k)
        for ((k, v) in was) when (v) { is String -> e.putString(k, v); is Float -> e.putFloat(k, v); is Long -> e.putLong(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v) }
        e.apply()
    }
    class Watch(private val p: Peer) {
        @Volatile private var on = true; @Volatile private var what = ""
        init { thread(isDaemon = true, name = "velox-clean-test") { while (on) {
            Thread.sleep(500)
            if (what.isEmpty() && Core.activeBulk.get() > 0) { what = "a file ran meanwhile"; Dbg.log("test", "a file runs during this test: its result won't be kept") }
        } } }
        fun end(): String { on = false; return what }
    }
    fun watch(p: Peer) = Watch(p)
}
