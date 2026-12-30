package com.ashesremain.velox.net

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * What Velox opens, written down before it asks Android for it (v0.2.5.4), in a file that outlives Velox. The next start, and
 * every clean start, compares it with what Android says: only what's in here is Velox's to close.
 */
object Opened {
    private fun load() = try { JSONArray(Core.ctx.prefs().getString("opened", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
    private fun items(): List<JSONObject> { val a = load(); return (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
    private fun save(l: List<JSONObject>) = Core.ctx.prefs().edit().putString("opened", JSONArray(l).toString()).commit()
    /** [kind]: "group" (hosted here), "joined" (another one's group), "lohs" (Android's local hotspot). */
    @Synchronized fun add(kind: String, name: String) { save(items().filter { it.optString("kind") != kind } + JSONObject().put("kind", kind).put("name", name).put("at", now())) }
    @Synchronized fun gone(vararg kinds: String) { val l = items(); if (l.any { it.optString("kind") in kinds }) save(l.filter { it.optString("kind") !in kinds }) }
    /** Did Velox open a group of this name? [host]: this phone is its owner. "?": Android picked the name. */
    @Synchronized fun knows(name: String, host: Boolean) = items().any { o -> o.optString("kind") == (if (host) "group" else "joined") && (o.optString("name") == name || o.optString("name") == "?") }
    @Synchronized fun has(kind: String) = items().any { it.optString("kind") == kind }
    fun clear() = save(emptyList())
}

/**
 * All Wi-Fi searches of the app go through here (v0.2.5.4). Android allows an app four in two minutes; joining, coming home and
 * looking for a group counted each for itself and used up the others' share. Two are always kept for coming home (v0.2.5.5): one was
 * enough only when it found the router.
 */
object Scans {
    private val times = ArrayDeque<Long>()
    @Volatile private var refusedAt = 0L
    /** Kept for the way home. */
    const val KEPT = 2
    /** How many of the four are left at [t]; two of them are only for the way home. */
    fun left(times: Collection<Long>, t: Long) = (4 - times.count { t - it < 120_000 }).coerceAtLeast(0)
    /** None left in these two minutes, not even for the way home. */
    @Synchronized fun empty() = left(times, now()) == 0
    /** True: a search runs (or a fresh one counts). False: none will come, so nobody waits for it. */
    @Suppress("DEPRECATION")
    @Synchronized fun ask(why: String, home: Boolean = false): Boolean {
        val t = now()
        while (times.isNotEmpty() && t - times.first() > 120_000) times.removeFirst()
        if (times.isNotEmpty() && t - times.last() < 5_000) return true
        if (!home && !Alerts.foreground && !Alerts.visible) { Dbg.log("search", "none for $why: Velox isn't on screen, and the few Android allows then are for the way home"); return false }
        val n = left(times, t)
        if (n <= (if (home) 0 else KEPT)) { Dbg.log("search", "none for $why: ${if (n == 0) "the four of these two minutes are used" else "${if (n == 1) "the last one is" else "the last $n are"} kept for the way home"}"); return false }
        if (!home && t - refusedAt < 20_000) { Dbg.log("search", "none for $why: Android refused one ${(t - refusedAt) / 1000} s ago"); return false }
        val ok = try { (Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).startScan() } catch (_: Exception) { false }
        if (ok) times.addLast(t) else refusedAt = t
        Dbg.log("search", if (ok) "for $why · ${left(times, t)} left in these two minutes" else "for $why · by Android: refused")
        return ok
    }
}

/**
 * Every route starts clean (v0.2.5.4, the owner's rule): before any change of route both devices ask their system, not Velox's
 * notes, what's still open, close what's Velox's, and look again until it's really gone. What's the user's own stays.
 * Nothing open costs one question and nothing else.
 */
object Clean {
    /** Something that's open. [mine]: Velox opened it. [what]: in words. */
    class Open(val kind: String, val what: String, val mine: Boolean)
    /** Counts the changes of route: an answer that belongs to an older one is closed, not used. */
    private val no = AtomicInteger((now() / 1000 % 1_000_000).toInt())
    fun next() = no.incrementAndGet()

    /** A leftover Velox can't close, for the line with one button on this phone. */
    class Stuck(val text: String, val button: String, val kind: String)
    val stuck = MutableStateFlow<Stuck?>(null)

    /** A file runs with [q] right now (or stands between two links): its link is nobody's leftover. */
    fun running(q: Peer) = Mover.liveWith(q).any { it.startMs > 0 || it.moving.isNotEmpty() } || Turn.live()?.let { it.kind == "file" && it.peer == q.id } == true
    private fun linked(q: Peer) = q.activeRoute != null && q.linkHow != "external"

    /** What's open on this phone and carries nothing that runs, asked from Android. [but]: the link with this one is wanted. */
    fun look(but: Peer? = null): List<Open> {
        val out = ArrayList<Open>()
        val used = Core.peers.value.any { linked(it) && (it === but || running(it)) }
        val g = if (used) null else Routes.group()
        if (g != null) out += if (g.mine) Open(if (g.host) "group" else "joined", if (g.host) "its Wi-Fi Direct group" else "the Wi-Fi Direct group it had joined", true)
            else Open("user", "its own Wi-Fi Direct link (not made by Velox)", false)
        if (PhoneHotspot.open() && !used) out += Open("lohs", "its hotspot", true)
        if (!used && Routes.onOtherGroup()) out += Open("wifi", "another phone's network", !Routes.joinedByHand())
        return out
    }

    /**
     * Cleans this phone. [why]: for whom, in the log and in the line a third device gets. [p]: whose turn it is. [byHand]: the
     * user picked the route, so a link of the user's own goes too. Returns what's still open after two tries (10 s at most).
     */
    @Synchronized fun here(p: Peer?, why: String, n: Int, byHand: Boolean = false, but: Peer? = null): List<Open> {
        val t0 = now(); val closed = ArrayList<String>()
        try {
            if (RouteSwitch.hasLeftover() && !RouteSwitch.inUse()) { RouteSwitch.leaveLeftovers(); closed += "PC hotspot connection" }
            // Every idle link of Velox's, also with a third device; only one with a running file is left alone.
            // A PC makes and closes its links itself: it's asked to, so it doesn't sit on a dead one.
            for (q in Core.peers.value) if (q.plat == "windows" && q.activeRoute != null && q !== but && !running(q)) {
                closed += "${if (q.linkLabel == "Hotspot") "the hotspot" else q.linkLabel} with ${q.name}"
                if (p != null && q !== p) q.add(InfoEvent("${q.linkLabel} was closed for $why"))
                if (Core.send(q, Proto.obj("t" to "route_close"))) { val u = now() + 5_000; while (q.activeRoute != null && now() < u) Thread.sleep(200) }
            }
            for (q in Core.peers.value) if (q.plat != "windows" && q.activeRoute != null && q !== but && !running(q)) {
                val what = "${if (q.linkLabel == "Hotspot") "the hotspot" else q.linkLabel} with ${q.name}"
                closed += what
                if (p != null && q !== p && q.linkHow != "external") q.add(InfoEvent("${q.linkLabel} was closed for $why"))
                PhoneSwitch.deactivate(q, say = false)
            }
        } catch (e: Exception) { Dbg.log("clean", e.toString()) }
        var left = look(but)
        for (k in 1..2) {
            val mine = left.filter { it.mine || byHand && it.kind == "user" }
            if (mine.isEmpty() || Budget.stopped) break
            for (o in mine) {
                if (k == 1) { closed += o.what; if (o.kind == "user") p?.add(InfoEvent("Your own Wi-Fi Direct link was closed for this")) }
                when (o.kind) {
                    "group", "joined", "user" -> Routes.dropGroup(hard = k == 2)
                    "lohs" -> PhoneHotspot.stopHosting()
                    "wifi" -> { PhoneSwitch.dropGroupWifi(); PhoneHotspot.dropJoined(); Routes.leaveAsks() }
                }
            }
            val until = now() + 5_000
            do { left = look(but); if (left.none { it.mine }) break; Thread.sleep(250) } while (now() < until && !Budget.stopped)
        }
        // Android needs a moment before the next group or join, or it lands on the wrong channel.
        if (closed.isNotEmpty()) { if (SpeedState.testingWith() != null) SpeedState.line("Closed leftovers: ${closed.distinct().joinToString(", ")}"); Budget.sleep(1500) }
        val bad = left.filter { it.mine }
        Dbg.log("clean", "for $why (no. $n): " + (if (closed.isEmpty()) "nothing open" else "closed ${closed.distinct().joinToString(", ")} · by Velox") +
            (if (left.isEmpty()) if (closed.isEmpty()) "" else ", nothing open now" else " · STILL OPEN: ${left.joinToString(", ") { it.what }}${if (bad.isNotEmpty()) " (tried twice in ${(now() - t0) / 1000} s)" else ""}") +
            " · ${if (Home.onRouter()) "on the router" else "on no router"}")
        if (bad.isNotEmpty()) say(bad.first())
        return left
    }

    /** Said once, on the device it's about, with one button to the right page; it goes by itself when the leftover is gone. */
    @Volatile private var notNow = 0L
    private fun say(o: Open) {
        if (stuck.value != null || now() < notNow) return
        notNow = now() + 5 * 60_000L       // "Not now" counts for a while
        stuck.value = if (o.kind == "lohs") Stuck("${Core.myName}'s hotspot is still on and Velox can't switch it off. Switch it off here.", "Open the hotspot page", o.kind)
            else Stuck("An old Wi-Fi Direct link is still open on ${Core.myName} and Velox can't close it. Turn Wi-Fi off and on once.", "Open Wi-Fi", o.kind)
        thread(isDaemon = true, name = "velox-stuck") {
            while (stuck.value != null) { Thread.sleep(2_000); if (look().none { it.mine }) { Dbg.log("clean", "the leftover is gone · by: not known"); stuck.value = null } }
        }
    }
    fun openPage(c: Context) {
        val s = stuck.value ?: return
        val l = if (s.kind == "lohs") listOf(Intent("android.settings.TETHER_SETTINGS"), Intent(Settings.ACTION_WIRELESS_SETTINGS)) else listOf(Intent(Settings.ACTION_WIFI_SETTINGS))
        for (i in l) try { c.startActivity(i.fresh()); return } catch (_: Exception) {}
    }

    /**
     * Both devices, together: each says "clean for no. N" before either opens or joins anything for it. No sign from the other
     * one in 3 s, or an older Velox there: this side goes on alone. Returns what's still open, with whose it is ("" when clean).
     */
    fun both(p: Peer, why: String, byHand: Boolean = false, test: Boolean = false): String {
        val n = next(); p.cleanNo = n; p.cleanFrom = false
        val f = CompletableFuture<JSONObject>(); val ack = CompletableFuture<JSONObject>()
        // An older Velox closes every link it has when it's asked, also one a file runs over: only for a test, as before.
        val asked = p.control != null && (Turn.knows(p) || test)
        if (asked) { Core.pending["clean:" + p.id] = f; Core.pending["cleana:" + p.id] = ack }
        var theirs: JSONObject? = null
        try {
            fun ask() = Core.send(p, Proto.obj("t" to "clean_slate", "n" to n, "why" to why, "hand" to byHand, "test" to test, "at" to now()))
            var on = p.control; val sent = asked && ask()
            val mine = here(p, why, n, byHand)
            if (sent) {
                var t0 = now()
                while (theirs == null && !Budget.stopped) {
                    // The connection it was asked on is gone: asked once more on the new one.
                    if (!ack.isDone && p.control != null && p.control !== on) { on = p.control; if (ask()) t0 = now() }
                    theirs = try { f.get(200, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
                    if (theirs?.has("n") == true && theirs!!.optInt("n") != n) theirs = null
                    val limit = if (!Turn.knows(p)) 6_000 else if (ack.isDone) 14_000 else 3_000
                    if (now() - t0 > limit) break
                }
                if (theirs != null && test) silent = ""
                if (theirs == null && !Budget.stopped) {
                    Dbg.log("clean", "${p.name} didn't answer for no. $n: going on alone")
                    if (test && Turn.knows(p)) silent = p.name
                }
            }
            val left = ArrayList<String>()
            for (o in mine) left += "${Core.myName}: ${o.what}"
            theirs?.optJSONArray("left")?.let { a -> for (i in 0 until a.length()) left += "${p.name}: ${a.optString(i)}" }
            return if (left.isEmpty()) "" else left.joinToString(", ") + " still open"
        } finally { if (asked) { Core.pending.remove("clean:" + p.id, f); Core.pending.remove("cleana:" + p.id, ack) } }
    }

    /** The other device didn't answer the last clean start of the test that runs now: whose, "" when it did (v0.2.5.5). */
    @Volatile private var silent = ""
    /** ... and something was measured after it. One that was asked again and answered, before anything was measured, spoils nothing. */
    @Volatile var dirty = ""; private set
    fun fresh() { silent = ""; dirty = "" }
    fun measured() { if (silent.isNotEmpty()) dirty = silent }

    /** The other device leads a change of route: this phone cleans up too, and says so. */
    fun onAsk(p: Peer, cc: ControlConn, j: JSONObject) {
        val n = j.optInt("n")
        // It gave up on this request long ago and went on alone (v0.2.5.5): cleaning now would close what it has opened since.
        val late = cc.late(j)
        if (n != 0 && (late > 10_000 || p.cleanNo > n && p.cleanNo - n < 1000 && p.cleanFrom)) { Dbg.log("clean", "${p.name}'s request no. $n came ${late / 1000} s late: refused"); cc.send(Proto.obj("t" to "clean_done", "n" to n, "late" to true)); return }
        if (n == 0) { cc.send(Proto.obj("t" to "clean_done", "closed" to JSONArray(here(p, "a speed test with ${p.name}", 0, but = p.takeIf { it.plat == "windows" }).map { it.what }))); return }
        cc.send(Proto.obj("t" to "clean_ack", "n" to n)); p.cleanNo = n; p.cleanFrom = true
        val left = here(p, j.optString("why").replace("with ${Core.myName}", "with ${p.name}").ifEmpty { "a route with ${p.name}" }, n, j.optBoolean("hand"), but = p.takeIf { it.plat == "windows" })
        val a = Proto.obj("t" to "clean_done", "n" to n, "left" to JSONArray(left.map { it.what }))
        if (!cc.send(a)) Core.send(p, a)
    }
}

/** A settings page opens on itself, never on the page Android happened to have open there last (v0.2.5.4). */
fun Intent.fresh(): Intent = addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
