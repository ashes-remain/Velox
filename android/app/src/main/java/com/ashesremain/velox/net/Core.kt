package com.ashesremain.velox.net

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory
import kotlin.concurrent.thread

fun now() = System.currentTimeMillis()

sealed class Event { abstract val time: Long }
class TextEvent(val mine: Boolean, val text: String, override val time: Long = now(), val id: String = java.util.UUID.randomUUID().toString()) : Event() {
    /** Not sent yet: waits for the device to connect. */
    @Volatile var pending = false
}
class ResumeEvent(val xfer: String, val title: String, override val time: Long = now()) : Event() {
    @Volatile var text = ""
    @Volatile var answered = false
}
/**
 * A speed test's results, kept in the chat on both devices: a short summary, and the whole log behind a tap.
 */
class ResultEvent(val title: String, val lines: List<String>, val log: List<String>, override val time: Long = now(), val data: JSONObject? = null) : Event() {
    companion object {
        /**
         * Builds the card from a race result and the log as it was shown. v0.2.3: a section per route with a bar each way.
         * [there]: the other device measured, so its "up" is the other device → this one. "out" in the data is always
         * this device → the other, on every card, whoever measured.
         */
        fun from(j: JSONObject, log: List<String>, p: Peer? = null, there: Boolean = false): ResultEvent {
            val w = j.optString("winner")
            val out = mutableListOf<String>()
            val rs = j.optJSONArray("routes")
            val one = (rs?.length() ?: 0) == 1
            val me = Core.myName; val other = p?.name ?: "the other device"
            fun turned(o: JSONObject) { val u = o.optDouble("up", 0.0); val d = o.optDouble("down", 0.0); o.put("out", if (there) d else u); o.put("in", if (there) u else d); o.remove("up"); o.remove("down")
                for ((a, b) in listOf("odd_up" to (if (there) "odd_in" else "odd_out"), "odd_down" to (if (there) "odd_out" else "odd_in"))) if (o.has(a)) { o.put(b, o.optString(a)); o.remove(a) } }
            val routes = JSONArray()
            if (rs != null) for (i in 0 until rs.length()) {
                val o = JSONObject(rs.getJSONObject(i).toString()); turned(o)
                o.optJSONArray("ways")?.let { a -> for (k in 0 until a.length()) turned(a.getJSONObject(k)) }
                routes.put(o)
                if (p != null) continue
                out += if (o.optBoolean("ok")) "${p?.nameOf(o.optString("route")) ?: Proto.routeLabel(o.optString("route"))}: $me → $other ${SpeedState.mb(o.optDouble("out"))} · $other → $me ${SpeedState.mb(o.optDouble("in"))}" else "${Proto.routeLabel(o.optString("route"))}: ${Outcome.words(o)}"
            }
            // Every link by itself, with its host (v0.2.5.3).
            val rows = if (p == null) emptyList() else Rows.of(p, routes); val fast = Rows.fastest(rows)
            for (r in rows) out += r.name + (if (r === fast) " ⭐" else "") + if (r.ok) ": $me → $other ${SpeedState.mb(r.out)} · $other → $me ${SpeedState.mb(r.back)}" + (if (r.cost.isEmpty()) "" else " · ${r.cost}") + (if (r.note.isEmpty()) "" else " · ${r.note}") else ": ${r.why}"
            // Numbers that aren't kept decide nothing: Auto doesn't know them, so nothing says that it does (v0.2.5.5).
            val dirty = j.optString("unclean").isNotEmpty(); val win = if (p != null && !one && !dirty) Auto.verdict(p, routes) else null
            (win?.line?.takeIf { it.isNotEmpty() } ?: j.optString("verdict")).takeIf { it.isNotEmpty() }?.let { out += it }
            if (j.optLong("secs") > 0) out += "Took ${SpeedState.dur(j.optLong("secs") * 1000)}"
            val data = JSONObject().put("routes", routes).put("winner", if (one || dirty) "" else win?.fastest ?: w).put("line", win?.line ?: "").put("take", if (dirty) "" else win?.winner ?: w).put("secs", j.optLong("secs")).put("tap", j.optLong("tap")).put("unclean", j.optString("unclean")).put("wifi", Beacon.wifiSsid()).put("hint", j.optString("hint"))
            // A test of one route alone has nothing to beat: no "fastest", no star.
            return ResultEvent(if (w.isNotEmpty()) (if (one) "Speed test · ${p?.nameOf(w) ?: Proto.routeLabel(w)}" else if (fast == null) "Speed test" else "Speed test · ${fast.said} fastest") else if ((0 until routes.length()).any { routes.optJSONObject(it)?.optBoolean("ok") == true }) "Speed test" else "Speed test · no working route", out, log.takeLast(400), data = data)
        }
    }
}
/** A note in the chat. [remote]: it happened on the other device and was mirrored here. */
class InfoEvent(val text: String, override val time: Long = now(), val remote: Boolean = false) : Event()
class TransferEvent(
    val xfer: String, val mine: Boolean, val title: String, val total: Long, val files: Int,
    override var time: Long = now()
) : Event() {
    val done = AtomicLong(0)
    /** Bytes the receiver has confirmed (sender side only); -1 until the first report. */
    val confirmed = AtomicLong(-1)
    @Volatile var status = "Queued"
    /** Done, one way or the other: from now on it stands where it ended (v0.2.5.8). */
    @Volatile var finished = false
        set(v) { val was = field; field = v; if (v && !was) settled(this) }
    @Volatile var ok = false
    @Volatile var startMs = 0L
    @Volatile var endMs = 0L
    @Volatile var detail = ""
    @Volatile var streams = 0
    @Volatile var route = ""
    @Volatile var paused = false
    @Volatile var cancelled = false
    @Volatile var pausedMs = 0L
    @Volatile var pauseStart = 0L
    /** The first byte ever, what was there before it, and the pauses up to the last break: the end counts the whole way (v0.2.5). */
    @Volatile var firstMs = 0L
    @Volatile private var firstSkipped = 0L
    @Volatile private var pausedBefore = 0L
    @Volatile private var legs = 0
    /** Bytes start to move, for the first time or after a break. */
    fun begin() {
        legs++
        if (firstMs == 0L) { firstMs = now(); firstSkipped = skipped } else pausedBefore += pausedMs
        startMs = now(); pausedMs = 0; pauseStart = 0
    }
    /** It's done: time and speed from the first byte to the last, breaks included. */
    fun whole(ms: Long = 0) {
        // One time per file (v0.2.5.4): what the other device says counts here too, whatever this one saw.
        if (ms > 0 && legs < 2) { startMs = endMs - ms; pausedMs = 0; pauseStart = 0; return }
        if (legs < 2 || firstMs == 0L) return
        skipped = firstSkipped
        if (ms > 0) { startMs = endMs - ms; pausedMs = 0 } else { startMs = firstMs; pausedMs += pausedBefore }
    }
    /** The first byte is here: setting up the link before it wasn't part of the file. */
    fun firstByte(t: Long) { if (legs == 1) firstMs = t; startMs = t; pausedMs = 0; pauseStart = 0 }
    /** Where the files ended up (receiver: saved files; sender: source URIs or paths). */
    @Volatile var paths: List<String> = emptyList()
    /** Top folder of a received folder transfer, if any. */
    @Volatile var folder: String = ""
    /** Set by Retry on a waiting card: try connecting again. */
    @Volatile var wantRetry = false
    /** What the router did for this file once it was at speed, before it moved (Mbit/s). */
    @Volatile var routerDid = 0.0
    /** A short problem shown on the card (e.g. "No app can open this file"). */
    @Volatile var note = ""
    /** Bytes that were already on the other side (skipped): shown in progress, not in speed. */
    @Volatile var skipped = 0L
    /** v0.2.2: being moved to this route right now ("Wi-Fi Direct"): paused by Velox for a few seconds, not by you. */
    @Volatile var moving = ""
    /** Paused by somebody, not by Velox for a change of route: nothing waits for it, and no route is blamed for it (v0.2.5.2). */
    val byHand get() = paused && moving.isEmpty()
    /** When Resume was pressed (0: not waiting to go on after one). */
    @Volatile var resumedAt = 0L
    /** How the link was made, when the route's name alone would mislead ("Wi-Fi Direct · joined as Wi-Fi"). */
    @Volatile var how = ""
    /** The files' names (the first 200), so the card can say what was sent. */
    @Volatile var names: List<String> = emptyList()
    /** The line about moving to another link ("Moved to Wi-Fi Direct · 12 → 58 MB/s") and what its button does. */
    @Volatile var moveNote = ""
    @Volatile var moveAct = ""
    /** "Try now" was tapped: the second round doesn't wait for its two minutes. */
    @Volatile var tryNow = false
    /** A question about this file, on its card (v0.2.4). */
    @Volatile var offer: CardOffer? = null
    /** The link being set up for this transfer (to skip it), and that you skipped it. */
    @Volatile var setupRun: Any? = null
    @Volatile var skipSetup = false
    /** From when on its speed says something about the link it's on (v0.2.5.3: a few seconds after a move). */
    @Volatile var settleAt = 0L
    /** The link that was set up for this file and came up at the first try: only then its start is a link's start. */
    @Volatile var startFor = ""
    /** How often its route changed, or it broke. */
    @Volatile var turns = 0
    /** One sample a second: time, bytes there, route, and 1 when it says nothing about the route (see [Pace]). */
    val pace = ArrayDeque<LongArray>()
    /** How long the streams waited for the network and for the storage (all streams together, in ns). */
    val netNs = AtomicLong(0)
    val diskNs = AtomicLong(0)
    /** The other device's streams waited this much of the time for its storage, in % (it says so every 10 s). */
    @Volatile var otherDisk = 0
    fun diskShare(): Int { val a = netNs.get() + diskNs.get(); return if (a <= 0) 0 else (diskNs.get() * 100 / a).toInt() }
    /** A storage (a memory card, say) held this file back, not the route (v0.2.4). */
    fun diskSlow() = diskShare() >= 25 || otherDisk >= 25
    val via: String get() = how.ifEmpty { Proto.routeLabel(route) }
    /** The route by its true name, for its colour and for what's learned from it. */
    val shownRoute: String get() = if (how.startsWith(JOINED_AS_WIFI)) "hotspot" else route
    /** What its speed is learned for. With a PC the two hotspots stay two routes. */
    val learnRoute: String get() = if (route == "direct" && how == JOINED_AS_WIFI) "hotspot" else route

    private val samples = ArrayDeque<LongArray>()
    /** The speed over the last ~5 s (Mbit/s): what the card and "time left" show while it runs. The average is for the end. */
    @Synchronized fun liveMbps(): Double {
        if (finished || startMs == 0L) return mbps()
        val t = now(); val s = shown()
        if (paused) { samples.clear(); return 0.0 }
        if (samples.isNotEmpty() && s < samples.last()[1]) samples.clear()
        if (samples.isEmpty() || t - samples.last()[0] >= 400) samples.addLast(longArrayOf(t, s))
        while (samples.size > 2 && t - samples.first()[0] > 5_000) samples.removeFirst()
        val a = samples.first(); val dt = t - a[0]
        return if (dt < 1_500) mbps() else (s - a[1]).coerceAtLeast(0) * 8.0 / dt / 1000.0
    }

    fun shown(): Long { val c = confirmed.get(); return if (c >= 0) c else done.get() }
    fun activeMs(): Long {
        if (startMs == 0L) return 0
        val end = if (finished) endMs else now()
        val p = pausedMs + if (paused && pauseStart > 0) now() - pauseStart else 0
        return (end - startMs - p).coerceAtLeast(0)
    }
    fun mbps(): Double {
        val ms = activeMs(); val sent = (shown() - skipped).coerceAtLeast(0)
        return if (ms < 300 || sent <= 0) 0.0 else sent * 8.0 / ms / 1000.0
    }
    fun applyPause(on: Boolean) {
        if (on == paused) return
        if (on) pauseStart = now() else { if (pauseStart > 0) pausedMs += now() - pauseStart; pauseStart = 0; moving = "" }
        paused = on
        if (!finished) status = if (on) "Paused" else if (mine) "Sending" else "Receiving"
    }
}

class Peer(val id: String) {
    @Volatile var name = "Unknown"
    @Volatile var plat = "?"
    /** What the other phone said for the Governor: its switch, what it can do, battery, its own hotspot (v0.2.5.8). */
    @Volatile var gov: JSONObject? = null
    /** Addresses by route, learned from discovery. */
    val addrs = ConcurrentHashMap<String, String>()
    val seen = ConcurrentHashMap<String, Long>()
    @Volatile var lastSeen = 0L
    /** When the two last were connected over a router (v0.2.4): that's home for this pair. */
    @Volatile var sharedAt = 0L
    /** The open link was made because there was no router between the two: it goes when there is one again (v0.2.4). */
    @Volatile var noRouter = false
    @Volatile var control: ControlConn? = null
    @Volatile var offerOutstanding = false
    @Volatile var dialing = false
    /** When the control connection was last lost (or the peer first seen). */
    @Volatile var lostAt = now()
    /** Seen over the Bluetooth beacon. */
    @Volatile var bt: Beacon.Seen? = null
    /** Route forced by an auto-switch (hotspot or direct), with its target address and socket factory. */
    @Volatile var activeRoute: String? = null
        set(v) { field = v; if (v == null) linkMine = false }
    /** This device made the link that's open (its chat holds it), and this device made the pick (v0.2.4, see [Visit]). */
    @Volatile var linkMine = false
    @Volatile var pickMine = false
    @Volatile var routeIp: String? = null
    @Volatile var routeFactory: SocketFactory? = null
    /** Route picked by hand ("router", "hotspot", "direct"); null = Auto. Not saved: Auto after a restart. */
    @Volatile var manualRoute: String? = null
    /** The route the other device says the pair is on (shared state; both devices show the same). */
    @Volatile var peerRoute: String? = null
    /** How the current link was made ("them", "us_group", "external"…): only for labels and closing. */
    @Volatile var linkHow: String = ""
    /** Which link this is (its host's number), so a late "it ended" about an older one is ignored (v0.2.5.4). */
    @Volatile var linkNo = 0L
    /** It said goodbye (it closed Velox, or the link) at this moment: nothing is set up again by itself after that (v0.2.5.5). */
    @Volatile var byeAt = 0L
    /** The change of route both devices are cleaning up for. */
    @Volatile var cleanNo = 0
    /** Who it's busy with right now, "" when it isn't (v0.2.5.5: only noted). */
    @Volatile var busyWith = ""
    /** That number came from the other device. */
    @Volatile var cleanFrom = false
    @Volatile var foundAt = 0L
    /** Frequency (MHz) of the current fast link, when known. */
    @Volatile var linkFreq: Int = 0
    /** Last route state we told the other device, so it's only sent on change. */
    @Volatile var sentState: String = ""
    /** The pick by hand as last agreed with the other device (only a change of it is passed on). */
    @Volatile var sentManual: String? = null
    /** When that pick was made: after being apart, the newer pick counts on both devices (v0.2.2). */
    @Volatile var manualAt = 0L
    /** "Moving to the router…" under the name, from the tap until it's there. */
    @Volatile var switching = ""
    /** Messages and transfers from this device you haven't seen (a batch counts once). */
    @Volatile var unread = 0
    /** The PC said its link closes 5 min after the last transfer (it's offline while the link is open). */
    @Volatile var closesIdle = false
    /** The Velox version the other device runs (from its hello). */
    @Volatile var version = ""
    /** A PC on a network cable: Wi-Fi Direct doesn't cost it its internet. */
    @Volatile var cable = false
    /** Its hosting report card (v0.2.0): what it can host, from its own checks. Null: an older Velox or a PC. */
    @Volatile var card: JSONObject? = null
    /** Its best speeds with anybody (see [Auto.card]). */
    @Volatile var auto: JSONObject? = null
    /** "Stay on the router" was answered: not asked again until the next visit. */
    @Volatile var stayPicked = false
    /** Calls to it that failed in a row, when that was said last, and when the router was found to be stuck. */
    @Volatile var dialFails = 0
    @Volatile var dialSaid = 0L
    @Volatile var stuckAt = 0L
    /** The router passes nothing between the two, and nothing has got through since. */
    val stuck get() = stuckAt > 0 && now() - stuckAt < 300_000
    /** It was on this phone's hotspot or group as ordinary Wi-Fi, and that ended then: it should be back on its router soon (v0.2.5). */
    @Volatile var awayAt = 0L
    /** Not back 10 s after that: said on this phone too. */
    val notHome get() = awayAt > 0 && control == null && now() - awayAt in 10_000..600_000L
    /** The last test lines sent, for after a reconnect: one written into a dying connection counts as sent. */
    val sentLines = java.util.concurrent.ConcurrentLinkedDeque<Pair<Long, String>>()
    /** A transfer with this device stopped and you haven't looked yet (red badge). */
    @Volatile var unreadStopped = false
    /** Notes that happened while the other device was away: sent when it's back. */
    val pendingNotes = java.util.concurrent.ConcurrentLinkedQueue<String>()
    /** Test log lines the other device hasn't got yet (sent in order when it's back). */
    val pendingLines = java.util.concurrent.ConcurrentLinkedQueue<String>()
    val events = MutableStateFlow<List<Event>>(emptyList())
    val queue = java.util.concurrent.LinkedBlockingQueue<OutgoingJob>()
    @Volatile var worker: Thread? = null

    val online get() = control != null || now() - lastSeen < 8000
    val btNearby get() = bt?.let { now() - it.at < 15_000 } == true
    /** For the lists on the screen (v0.2.5.3): one missed signal doesn't make a device blink. */
    val btShown get() = bt?.let { now() - it.at < 30_000 } == true
    /** Heard over Bluetooth in the last minute: good enough to try (v0.2.5; signals get lost while the radio works). */
    val btHeard get() = bt?.let { now() - it.at < 60_000 } == true

    /** The address to use right now: the switched route, the live control connection, then discovery. */
    val ip: String?
        get() = routeIp ?: control?.remoteIp ?: addrs["router"] ?: addrs["hotspot"] ?: addrs["direct"]

    /**
     * Sockets to a switched route go through that network when we joined it as ordinary Wi-Fi (a hotspot, or a
     * group joined that way): otherwise Android sends them out over its main network (often mobile data).
     */
    fun factory(): SocketFactory =
        if (routeFactory != null && routeIp != null) routeFactory!! else SocketFactory.getDefault()

    /**
     * The route the bytes really take: named from the address we send to (an agreed route whose address isn't
     * in use yet shows as what it is, usually Router).
     */
    val route: String get() = routeIp?.let { activeRoute ?: Proto.routeOf(it) } ?: Routes.realRoute(Proto.routeOf(ip), plat)

    /** Joined as ordinary Wi-Fi: a hotspot by name, whatever Android calls the network (v0.2.5.5). [route] is how Velox handles it. */
    val asWifi: Boolean get() = activeRoute == "direct" && linkHow.endsWith("_group")
    val shownRoute: String get() = if (route == Wfd.KEY) "direct" else if (route == "direct" && (asWifi || plat == "windows")) "hotspot" else route
    /** The open link's name. */
    val linkLabel: String get() = if (asWifi) "Hotspot" else nameOf(activeRoute ?: route)
    /** What [r] is called with this device. With a PC, Velox joins networks as ordinary Wi-Fi, so both ways are a hotspot, named by its host. */
    fun nameOf(r: String): String = if (plat == "windows") when (r) { "direct" -> "Hotspot · phone hosts"; "hotspot" -> "Hotspot · PC hosts"; else -> Proto.routeLabel(r) } else Proto.routeLabel(r)
    /** What was picked is what runs (v0.2.5.6: a hotspot link under "Wi-Fi Direct" isn't). */
    fun runs(pick: String?) = pick != null && (if (plat == "windows") pick == route else pick == shownRoute)
    /** Velox was just sent to it, or it was just heard again after a while: calls may fail for a moment. */
    @Volatile var renewedAt = 0L
    /** This PC has real Wi-Fi Direct, switched on (see Wfd). */
    @Volatile var wfd = false
    /** The colour group of [r] with this device. */
    fun shown(r: String) = if (r == Wfd.KEY) "direct" else if (plat == "windows" && r == "direct") "hotspot" else r

    /** Paths seen in the last 8 seconds, plus the one in use. */
    val paths: List<String>
        get() {
            val t = now()
            val s = seen.filter { t - it.value < 8000 }.keys.toMutableSet()
            if (control != null) s += route
            if (btNearby) s += "bluetooth"
            return listOf("router", "direct", "hotspot", "bluetooth").filter { it in s }
        }

    fun add(e: Event) {
        // The same note twice in a row (said here and mirrored from the other device): show it once.
        if (e is InfoEvent) {
            fun n(t: String) = t.removePrefix("$name: ")
            if (events.value.takeLast(6).filterIsInstance<InfoEvent>().any { n(it.text) == n(e.text) && e.time - it.time < 15_000 }) return
        }
        if (e is InfoEvent) {
            Dbg.log(name, e.text)
            // During a speed test, setup steps also show in the test's log.
            if (SpeedState.running.value) SpeedState.lines.value = (SpeedState.lines.value + e.text).takeLast(60)
            // Everything that happens here shows on the other device too (queued while it's away).
            if (!e.remote) Core.mirror(this, Proto.obj("t" to "note", "text" to e.text, "time" to e.time), e.text)
        }
        // What's running stays at the very bottom (v0.2.5.8): everything else comes in above it.
        synchronized(this) { events.value = if (e is TransferEvent && !e.finished) events.value + e else above(events.value, e) }
        History.changed(this)
    }
}

/** [e] above the files that are still running at the end of the chat. */
fun above(l: List<Event>, e: Event): List<Event> { val k = l.size - l.takeLastWhile { it is TransferEvent && !it.finished && it !== e }.size; return l.take(k) + e + l.drop(k) }
/** The place of a file is where it ended, not where it began (the owner's rule, 2 January): who ended first stands first, on both devices. */
private fun settled(e: TransferEvent) {
    if (!Core.ready) return
    for (p in Core.peers.value) { var hit = false
        synchronized(p) { val l = p.events.value; if (l.any { it === e }) { hit = true; e.time = now(); val n = above(l.filter { it !== e }, e); if (n.indices.any { n[it] !== l[it] }) p.events.value = n } }
        if (hit) { History.changed(p); return } }
}

/** Moves a card to the end of its chat (a continued transfer): one card, now the newest thing there. */
fun Peer.toBottom(e: TransferEvent) {
    e.time = now()
    synchronized(this) { val l = events.value; if (l.lastOrNull() !== e && l.any { it === e }) events.value = l.filter { it !== e } + e }
    History.changed(this)
}

class ControlConn(val c: Proto.Conn, val outgoing: Boolean) {
    @Volatile var peer: Peer? = null
    @Volatile var lastRx = now()
    @Volatile var lastTx = now()
    val isClosed get() = closed.get()
    /** The other device's clock against this one: the quickest message counts, the rest was late (v0.2.5.5). */
    @Volatile private var off = Long.MAX_VALUE
    @Synchronized fun clock(j: JSONObject) { val at = j.optLong("at"); if (at > 0) off = minOf(off, now() - at) }
    /** How long [j] was on its way, in ms; 0 when that can't be said. */
    fun late(j: JSONObject): Long { val at = j.optLong("at"); if (at <= 0) return 0; clock(j); return now() - at - off }
    val remoteIp: String? = c.socket.inetAddress?.hostAddress
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    // ---- who's on the other end (v0.2.4) ----
    /** This side of the meeting, and the key the other device proved to have. */
    val me by lazy { Meeting() }
    @Volatile var theirPub: ByteArray? = null
    @Volatile var theirCommit = ByteArray(0)
    @Volatile var met: Crypto.Met? = null
    /** An older Velox without keys: known by its ID only. */
    @Volatile var legacy = false
    @Volatile var once = false
    @Volatile var theyOnce = false
    @Volatile var hi: JSONObject? = null
    /** Accepted here; it isn't who it was; days since it was here last (over 30). */
    @Volatile var trusted = false
    @Volatile var fake = false
    @Volatile var oldDays = 0
    /** What the other side says about this phone: "open", "asked", "no" ("" nothing yet). */
    @Volatile var gate = ""
    @Volatile var knocked = false
    @Volatile var about: JSONObject? = null
    @Volatile var upDone = false
    /** Told that it was forgotten here, and it hasn't answered yet (v0.2.5.1): what it says about this phone is old. */
    @Volatile var owing = false
    val refusedSaid: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** A Wi-Fi password never goes out in the open: it's locked with this connection's key. */
    private fun locked(j: JSONObject): JSONObject {
        val m = met
        if (m == null || !j.has("pass")) return j
        return JSONObject(j.toString()).also { it.remove("pass"); it.put("lock", Crypto.b64(Crypto.seal(m.key, j.optString("pass").toByteArray(), "pass"))) }
    }
    private fun unlocked(j: JSONObject): JSONObject {
        val m = met ?: return j
        if (j.has("lock")) j.put("pass", Crypto.open(m.key, Crypto.un64(j.optString("lock")), "pass")?.let { String(it) } ?: "")
        return j
    }

    fun send(j: JSONObject): Boolean = try {
        synchronized(c.out) { Proto.writeFrame(c.out, locked(j)) }; lastTx = now(); true
    } catch (e: Exception) { close(); false }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        c.close()
        // The other side's route is told again on the next connection; until then don't trust the old one.
        peer?.let { if (it.control === this) { it.control = null; it.peerRoute = null; it.lostAt = now(); Core.publish() } }
    }

    fun loop() {
        try { while (true) { val j = unlocked(Proto.readFrame(c.inp)); lastRx = now(); Core.onControl(this, j) } }
        catch (_: Exception) {} finally { close() }
    }
}

object Core {
    private const val TAG = "Velox"
    lateinit var ctx: Context
    val ready get() = ::ctx.isInitialized
    lateinit var myId: String
    /** This phone's identity for Velox, hashed (Android's ID for this app): the same after a reinstall. */
    @Volatile var myHw = ""

    @android.annotation.SuppressLint("HardwareIds")
    private fun hwId(): String = try {
        val a = android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: ""
        if (a.isEmpty()) "" else java.security.MessageDigest.getInstance("SHA-256").digest(a.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(16)
    } catch (_: Exception) { "" }

    /** Removes a device from this phone: its chat, records and route results. If it comes back, it shows up as new. */
    /** Goes up when a device's entry was replaced: a chat that's open takes the new one (v0.2.5.1). */
    val swaps = MutableStateFlow(0)

    /** [keep]: a device that's still here stays in the list, as one that was never met. */
    fun forget(q: Peer, quiet: Boolean = false, keep: Boolean = false) {
        // The new entry takes the old one's place in one step: nobody can be left holding a device that's gone (seen 26 Dec).
        if (keep && (q.online || q.btNearby)) peerMap[q.id] = Peer(q.id).also { n ->
            n.name = q.name; n.plat = q.plat; n.bt = q.bt; n.lastSeen = q.lastSeen; n.addrs.putAll(q.addrs); n.seen.putAll(q.seen); n.lostAt = 0
        } else peerMap.remove(q.id, q)
        swaps.value++
        try { q.control?.close() } catch (_: Exception) {}
        try { History.clear(q) } catch (_: Exception) {}
        val pr = ctx.prefs()
        val e = pr.edit()
        for (k in pr.all.keys) if (k.endsWith("_" + q.id) || k.contains("_" + q.id + "_")) e.remove(k)
        e.apply()
        if (!quiet) Dbg.log("devices", "removed ${q.name}")
        publish()
    }
    @Volatile var myName: String = Build.MODEL ?: "Android"
    private val peerMap = ConcurrentHashMap<String, Peer>()
    val peers = MutableStateFlow<List<Peer>>(emptyList())
    val tick = MutableStateFlow(0L)
    /** Goes up with every change the home screen should show (the list itself often holds the same devices). */
    val rev = MutableStateFlow(0L)
    /** v0.2.2: Velox was swiped away while something ran: it finishes that, takes nothing new, then quits. */
    @Volatile var closing = false
    val activeBulk = AtomicInteger(0)
    val pending = ConcurrentHashMap<String, CompletableFuture<JSONObject>>()
    private val pings = ConcurrentHashMap<Int, CompletableFuture<Long>>()
    private val pingSeq = AtomicInteger(0)
    @Volatile private var started = false
    @Volatile var portBusy = false
    private var mcLock: WifiManager.MulticastLock? = null

    fun start(context: Context) {
        if (started) return
        started = true
        ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences("velox", Context.MODE_PRIVATE)
        myHw = hwId()
        // Settings restored onto another phone (a backup): that ID belongs to the old phone, so take a new one.
        val idHw = prefs.getString("id_hw", "") ?: ""
        if (idHw.isNotEmpty() && myHw.isNotEmpty() && idHw != myHw) {
            prefs.edit().remove("id").apply()
            android.util.Log.i("Velox", "settings came from another phone: new device ID")
        }
        myId = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
        if (myHw.isNotEmpty() && idHw != myHw) prefs.edit().putString("id_hw", myHw).apply()
        // A name you typed always wins; else the device's own name from Android ("Galaxy Tab S9 Ultra"), else the model.
        myName = prefs.getString("name", null) ?: ownName()
        if (prefs.getBoolean("setup_done", false) && !prefs.contains("had_older")) prefs.edit().putBoolean("had_older", true).apply()
        Proto.autoBuffers = prefs.getBoolean("lab_auto_buf", false)
        try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            mcLock = wm.createMulticastLock("velox").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        Dbg.load(); Wfd.start()
        Bad.wipeOld()
        Auto.clearOld()
        History.load()
        Resume.load()
        try { endOldPicks() } catch (e: Throwable) { Dbg.log("start", e.toString()) }
        try { Trust.atStart() } catch (e: Throwable) { Dbg.log("trust", e.toString()) }
        Prep.onStart()
        publish()
        Platform.watchWifi(); Platform.watchSwitches()
        Quiet.start(); Governor.start()
        // Wi-Fi Direct connects and drops are announced by Android: notice a group that ended.
        try {
            val f = android.content.IntentFilter(android.net.wifi.p2p.WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            androidx.core.content.ContextCompat.registerReceiver(ctx, object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) {
                    @Suppress("DEPRECATION")
                    val info = i.getParcelableExtra<android.net.wifi.p2p.WifiP2pInfo>(android.net.wifi.p2p.WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    if (info != null) thread(isDaemon = true) { if (info.groupFormed) Routes.onP2pUp() else Routes.onP2pDown() }
                }
            }, f, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        } catch (_: Exception) {}
        thread(name = "velox-server", isDaemon = true) { serverLoop() }
        // A clean start (v0.2.4): what an earlier Velox left open is closed before any device is looked for.
        thread(name = "velox-clean-start", isDaemon = true) {
            try { Routes.cleanStart() } catch (e: Throwable) { Dbg.log("start", "cleaning up: $e") }
            thread(name = "velox-disc-rx", isDaemon = true) { discoveryRx() }
            thread(name = "velox-disc-tx", isDaemon = true) { discoveryTx() }
        }
        thread(name = "velox-tick", isDaemon = true) {
            var n = 0
            while (true) {
                Thread.sleep(300); tick.value = now()
                // One bad round never stops the clock the whole screen runs on.
                try {
                    if (++n % 2000 == 0) Resume.sweepDaily()
                    if (n % 2 == 0) Alerts.tick()
                    if (n % 3 == 0) Turn.tellBusy()
                } catch (e: Throwable) { Dbg.log("tick", android.util.Log.getStackTraceString(e).take(1500)) }
            }
        }
        thread(name = "velox-keepalive", isDaemon = true) { keepAlive() }
        // v0.2.2: while the home screen can be seen, every device is checked about every 5 s and the list redrawn.
        thread(name = "velox-home", isDaemon = true) {
            while (true) {
                Thread.sleep(5000)
                try {
                    if (!Alerts.foreground) continue
                    for (p in peerMap.values) if (p.control != null && activeBulk.get() == 0 && !changing()) thread(isDaemon = true) { check(p) }
                    publishOnly()
                } catch (_: Throwable) {}
            }
        }
        Beacon.start(ctx)
    }

    /** A link is being made or changed: an unanswered check means nothing then. */
    private fun changing() = Routes.waitingForUser() || Budget.anyActive() || SpeedState.testingWith() != null
    /** The quick check: asked twice; a link replaced meanwhile doesn't count (v0.2.3). */
    private fun check(p: Peer) {
        val c = p.control ?: return
        repeat(2) { if (ping(p) != null || p.control !== c || changing()) return }
        Dbg.log("net", "${p.name} didn't answer two quick checks")
    }

    fun setName(n: String) {
        myName = n
        ctx.getSharedPreferences("velox", Context.MODE_PRIVATE).edit().putString("name", n).apply()
        // The other devices update at once (not only at the next discovery ping).
        for (p in peerMap.values) if (p.control != null) send(p, Proto.obj("t" to "name", "name" to n))
    }

    /** Pings every live link; a link silent for 15 s is dead and gets dropped (no more "connected" ghosts). */
    private fun keepAlive() {
        while (true) {
            Thread.sleep(2000)
            for (p in peerMap.values) {
                val c = p.control ?: continue
                if (now() - c.lastRx > 15_000) { c.close(); continue }
                if (now() - c.lastTx > 4000) c.send(Proto.obj("t" to "ka", "at" to now()))
            }
        }
    }

    /** Whether this side should dial now. Normally the lower id dials; after 5 s stuck, either side does. */
    fun shouldDial(p: Peer) = p.control == null && (p.dialFails < 6 || now() - p.dialSaid > 60_000 || p.routeIp != null || p.queue.isNotEmpty()) && !Trust.blocked(p) && !p.dialing && (myId < p.id || now() - p.lostAt > 5000) && !Quiet.quiet

    /** Tells each connected device the pair's route state when it changed (both devices always show the same). */
    private fun shareStates() {
        for (p in peerMap.values) {
            notePick(p)
            val cc = p.control?.takeIf { it.trusted } ?: continue
            val st = "${p.activeRoute ?: ""}|${p.manualRoute ?: ""}|${p.linkHow}|${p.linkFreq}"
            if (st == p.sentState) continue
            p.sentState = st
            val mset = p.manualRoute != p.sentManual
            if (mset) p.manualAt = now()
            p.sentManual = p.manualRoute
            cc.send(Proto.obj("t" to "route_state", "route" to (p.activeRoute ?: ""), "manual" to (p.manualRoute ?: ""), "mset" to mset, "how" to p.linkHow, "freq" to p.linkFreq, "mat" to p.manualAt))
        }
    }

    /**
     * A pick lives as long as its visit (v0.2.4). It's written down while it's there, so a Velox that was killed knows at the
     * next start that it ended: Auto from then on, on both devices, and the partner can't hand the old pick back.
     */
    private val picksNoted = java.util.Collections.synchronizedSet(HashSet<String>())
    private fun notePick(p: Peer) {
        val on = p.manualRoute != null && !p.id.startsWith("bt-")
        if (on && picksNoted.add(p.id)) ctx.prefs().edit().putBoolean("pick_${p.id}", true).apply()
        else if (!on && picksNoted.remove(p.id)) ctx.prefs().edit().remove("pick_${p.id}").apply()
    }
    private fun endOldPicks() {
        val pr = ctx.prefs(); val old = pr.all.keys.filter { it.startsWith("pick_") }; if (old.isEmpty()) return
        val e = pr.edit(); for (k in old) { e.remove(k); peerMap[k.removePrefix("pick_")]?.let { it.manualAt = now(); Dbg.log("start", "cleaned up from last time: the route picked for ${it.name}") } }; e.apply()
    }

    /** The other device's route state: show the same; a pick by hand applies to the pair. */
    private fun onRouteState(p: Peer, j: JSONObject) {
        p.peerRoute = j.optString("route").ifEmpty { null }
        // Only a pick the other device just made changes ours (never an old value sent for another reason).
        // After being apart, the pick made last counts (a phone opened again showed Auto while the PC kept the pick).
        if (j.optBoolean("mset") || j.optLong("mat") > p.manualAt + 2_000) {
            p.manualAt = maxOf(j.optLong("mat"), p.manualAt)
            val manual = j.optString("manual").ifEmpty { null }
            if (manual != p.manualRoute) { p.pickMine = false; Dbg.log("route", "${manual ?: "auto"} picked · by ${p.name}"); p.manualRoute = manual; p.add(InfoEvent("Route set on ${p.name}: ${if (manual == null) "Auto" else p.nameOf(manual)}", remote = true)) }
            p.sentManual = manual; notePick(p)
        }
        if (j.optInt("freq") > 0 && p.activeRoute == null) p.linkFreq = j.optInt("freq")
        // Our echo must not bounce back: record it as already known.
        p.sentState = "${p.activeRoute ?: ""}|${p.manualRoute ?: ""}|${p.linkHow}|${p.linkFreq}"
        publishOnly()
    }

    private fun ownName(): String {
        val n = try { android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME)?.trim() } catch (_: Exception) { null }
        return n?.takeIf { it.length in 2..40 } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    }

    fun publish() { publishOnly(); try { shareStates() } catch (_: Exception) {} }

    private fun publishOnly() {
        // Hide Bluetooth placeholders once the real device (same id prefix) is known.
        // A device never lists itself (an old entry of this phone, e.g. from a backup, under another id).
        val pr = ctx.prefs()
        val all = peerMap.values.filter { it.id != myId && (myHw.isEmpty() || pr.getString("hw_${it.id}", "") != myHw) }
        val real = all.filter { !it.id.startsWith("bt-") }
        val list = all.filter { p -> !p.id.startsWith("bt-") || real.none { it.id.startsWith(p.id.removePrefix("bt-")) } }
        peers.value = list.sortedWith(compareBy({ !(it.online || it.btShown) }, { it.name }))
        rev.value = rev.value + 1
    }

    fun peerFor(id: String): Peer = peerMap.getOrPut(id) { Peer(id) }

    fun allPeers(): List<Peer> = peerMap.values.toList()

    /** The first words on every connection. Only what a stranger may know; the rest follows once it's accepted ([about]). */
    fun hello(cc: ControlConn, once: Boolean = false): JSONObject { cc.once = once; return Proto.obj(
        "t" to "hello", "id" to myId, "name" to myName, "plat" to "android", "ver" to Proto.VERSION, "once" to once,
        "pub" to Crypto.b64(Keys.pub), "cm" to Crypto.b64(cc.me.side.commit)
    ) }
    fun about() = Proto.obj("hw" to myHw, "ap" to (Routes.ownApIp() ?: ""), "fm" to FastMetric.mode, "fmAt" to FastMetric.at, "card" to Prep.card(), "auto" to Auto.card(), "wfd" to Wfd.on)
    /** The answer to a hello: this phone's part of the meeting, signed with its key. */
    private fun auth(cc: ControlConn) = Proto.obj("t" to "auth", "e" to Crypto.b64(cc.me.side.eph), "n" to Crypto.b64(cc.me.side.nonce), "s" to Crypto.b64(Keys.sign(Crypto.signed(cc.me.side, cc.theirCommit))))
    /** The other side's part: true when it's its own key, and the numbers it promised. */
    private fun proven(cc: ControlConn, j: JSONObject): Boolean {
        val pub = cc.theirPub ?: return false
        val them = Crypto.Side(pub, Crypto.un64(j.optString("e")), Crypto.un64(j.optString("n")))
        if (!them.commit.contentEquals(cc.theirCommit) || !Crypto.verify(pub, Crypto.signed(them, cc.me.side.commit), Crypto.un64(j.optString("s")))) return false
        cc.met = Crypto.meet(cc.me.side, cc.me.eph, them); return true
    }

    // ---------------- server ----------------
    private fun serverLoop() {
        while (true) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                if (!Proto.autoBuffers) ss.receiveBufferSize = Proto.SOCK_BUF
                ss.bind(InetSocketAddress(Proto.PORT))
                portBusy = false
                while (true) {
                    val s = ss.accept()
                    thread(isDaemon = true) { handleIncoming(s) }
                }
            } catch (e: Exception) {
                portBusy = true
                Log.w(TAG, "server: $e"); Thread.sleep(5000)
            }
        }
    }

    private fun handleIncoming(s: Socket) {
        try {
            Proto.tune(s)
            val c = Proto.Conn(s)
            val magic = ByteArray(4)
            c.inp.readFully(magic)
            // A phone's browser (from the "Share Velox" QR): same port, so nothing else to open.
            if (magic.contentEquals("GET ".toByteArray())) { ApkShare.serve(c); return }
            if (!magic.contentEquals(Proto.MAGIC)) { c.close(); return }
            when (c.inp.readUnsignedByte()) {
                Proto.KIND_CONTROL -> {
                    val cc = ControlConn(c, outgoing = false)
                    cc.send(hello(cc))
                    cc.loop()
                }
                Proto.KIND_DATA -> Receiver.handleData(c, Proto.readFrame(c.inp))
                Proto.KIND_SINK -> Proto.readFrame(c.inp).let { if (Trust.mayTest(it.optString("from"))) (if (it.optBoolean("copy")) Copy.serveSink(c, it) else Speed.serveSink(c, it)) else c.close() }
                Proto.KIND_SOURCE -> Proto.readFrame(c.inp).let { if (Trust.mayTest(it.optString("from"))) (if (it.optBoolean("copy")) Copy.serveSource(c, it) else Speed.serveSource(c, it)) else c.close() }
                else -> c.close()
            }
        } catch (e: Exception) {
            try { s.close() } catch (_: Exception) {}
        }
    }

    // ---------------- discovery ----------------
    private fun discoveryRx() {
        while (true) {
            try {
                DatagramSocket(null).use { ds ->
                    ds.reuseAddress = true
                    ds.broadcast = true
                    ds.bind(InetSocketAddress(Proto.DISCOVERY_PORT))
                    val buf = ByteArray(4096)
                    while (true) {
                        val p = DatagramPacket(buf, buf.size)
                        ds.receive(p)
                        try {
                            val j = JSONObject(String(p.data, 0, p.length, Charsets.UTF_8))
                            if (j.optString("app") != "velox") continue
                            val id = j.getString("id")
                            if (id == myId) continue
                            val from = p.address.hostAddress ?: continue
                            // Someone is looking at their home screen: answer at once, also in quiet mode (v0.2.2).
                            if (j.optInt("q") == 1 && Quiet.quiet) try {
                                val b = pingJson(false).toString().toByteArray()
                                ds.send(DatagramPacket(b, b.size, p.address, Proto.DISCOVERY_PORT))
                            } catch (_: Exception) {}
                            onDiscovered(id, j, from)
                        } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) { Log.w(TAG, "disc rx: $e"); Thread.sleep(2000) }
        }
    }

    /** Which routes this device is on right now, from its own IPv4 addresses. */
    fun myPaths(): JSONArray {
        val s = linkedSetOf<String>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                if (ni.name.startsWith("rmnet") || ni.name.startsWith("ccmni")) continue // mobile data
                for (a in ni.inetAddresses) {
                    if (a !is Inet4Address) continue
                    val ip = a.hostAddress ?: continue
                    s += Proto.routeOf(ip)
                }
            }
        } catch (_: Exception) {}
        if (s.isEmpty()) s += "router"
        return JSONArray(s.toList())
    }

    private fun pingJson(ask: Boolean) = Proto.obj("app" to "velox", "v" to 1, "id" to myId, "name" to myName,
        "plat" to "android", "port" to Proto.PORT, "paths" to myPaths(), "q" to if (ask) 1 else 0)

    @Volatile private var pokeN = 0
    /** This phone's network changed (or Velox came on screen): the other devices hear it at once, not at the next ping. */
    fun announceNow(why: String) { pokeN = 3; Dbg.log("net", "telling the other devices: $why") }

    private fun discoveryTx() {
        while (true) {
            try {
                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    while (true) {
                        val j = pingJson(Alerts.foreground)
                        val b = j.toString().toByteArray()
                        for (addr in broadcastAddrs()) {
                            try { ds.send(DatagramPacket(b, b.size, addr, Proto.DISCOVERY_PORT)) } catch (_: Exception) {}
                        }
                        // Quiet mode: a ping every 25 s instead of every 2 s.
                        // A change here (v0.2.2): three quick pings, a second apart.
                        Battery.checks.incrementAndGet()
                        if (pokeN > 0) { pokeN--; Thread.sleep(1000) }
                        else if (Quiet.quiet) { var w = 0; while (w < 25_000 && Quiet.quiet && pokeN == 0) { Thread.sleep(500); w += 500 } }
                        else { var w = 0; while (w < 2000 && pokeN == 0) { Thread.sleep(250); w += 250 } }
                    }
                }
            } catch (e: Exception) { Thread.sleep(2000) }
        }
    }

    private fun broadcastAddrs(): List<InetAddress> {
        val out = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val b = ia.broadcast
                    if (ia.address is Inet4Address && b != null) out.add(b)
                }
            }
        } catch (_: Exception) {}
        return out.distinct()
    }

    private fun onDiscovered(id: String, j: JSONObject, ip: String) {
        val p = peerFor(id)
        val wasOnline = p.online
        p.name = j.optString("name", p.name)
        p.plat = j.optString("plat", p.plat)
        // A Wi-Fi Direct link that's already open (made in Android's settings, say): its address is on our Wi-Fi
        // Direct adapter's network. Use it right away, and don't close it later (we didn't make it).
        Routes.p2pIp()?.let { mine ->
            if (Proto.net(mine) == Proto.net(ip) && p.activeRoute == null && !SpeedState.running.value && !PhoneSwitch.settingUp() && j.optString("plat") == "android"
                && !Routes.hosting && !Routes.joinedP2p && !Routes.p2pBusy && now() - p.foundAt > 10_000) { p.foundAt = now(); thread(isDaemon = true, name = "velox-found") { found(p, ip, mine) } }
        }
        j.optJSONArray("addrs")?.let { a -> p.cable = (0 until a.length()).any { a.optJSONObject(it)?.optBoolean("wired") == true } }
        val r = Proto.routeOf(ip)
        p.addrs[r] = ip
        p.seen[r] = now()
        p.lastSeen = now()
        if (!wasOnline) { p.renewedAt = maxOf(p.renewedAt, now()); Dbg.log("net", "heard ${p.name} at $ip") }
        if (!wasOnline || peers.value.none { it.id == id }) publish()
        if (shouldDial(p)) p.ip?.let { dial(p, it) }
    }

    /** A link that's open and that Velox didn't make (v0.2.5.4): never one of its own that's just closing, and only when it answers a call. */
    private fun found(p: Peer, ip: String, mine: String) {
        val g = Routes.group()
        if (g?.mine == true || Routes.isMine(ip) || g == null && (Beacon.wifiSsid().startsWith("DIRECT-vx-") || !Routes.onOtherGroup())) return
        val f = Routes.factoryOf(mine)
        if (Speed.probe(ip, f ?: SocketFactory.getDefault()) != null) return
        if (p.activeRoute != null || SpeedState.testingWith() != null || PhoneSwitch.settingUp() || Routes.hosting || Routes.joinedP2p) return
        Proto.learn(ip, "direct")
        // Joined as ordinary Wi-Fi, it needs that network's own sockets: without them Android sends everything out over mobile data.
        p.routeIp = ip; p.routeFactory = f; p.activeRoute = "direct"; p.linkHow = "external"
        p.add(InfoEvent("Found your own Wi-Fi Direct link with ${p.name}; using it"))
        publish()
    }

    fun dial(p: Peer, ip: String, told: ((String) -> Unit)? = null) {
        if (Routes.isMine(ip)) { Dbg.log("net", "$ip is this phone's own address: not calling ${p.name} there"); if (p.routeIp == ip) { p.routeIp = null; p.routeFactory = null; p.activeRoute = null }; return }
        p.dialing = true
        thread(isDaemon = true) {
            try {
                // A router address goes out over the Wi-Fi network that has it, never over mobile data (v0.2.4).
                val f = if (ip == p.routeIp) p.factory() else myIpBeside(ip)?.let { Routes.factoryOf(it) } ?: SocketFactory.getDefault()
                // This phone is between two networks: a private address over mobile data reaches nobody (v0.2.5.4; seen 28 Dec, from 10.177.x.x).
                if (ip != p.routeIp && Proto.routeOf(ip) == "router" && Home.addresses().isEmpty()) { p.dialing = false; told?.invoke("this phone is on no Wi-Fi network right now"); return@thread }
                val c = Proto.connect(ip, Proto.KIND_CONTROL, null, f)
                p.dialFails = 0
                val cc = ControlConn(c, outgoing = true)
                cc.send(hello(cc))
                p.dialing = false; told?.invoke("")
                cc.loop()
            } catch (e: Exception) {
                p.dialing = false; told?.invoke(e.message ?: e.javaClass.simpleName); callFailed(p, ip, e)
            }
        }
    }
    private fun myIpBeside(ip: String): String? = Home.addresses().firstOrNull { Proto.net(it) == Proto.net(ip) }

    /**
     * Heard, but it can't be reached (v0.2.4): the router passes one device's broadcasts to the other and nothing else
     * (seen 24 Dec: only its restart helped). Said once, in plain words, and the other side is asked over Bluetooth to call
     * instead: one direction is enough.
     */
    private val startedAt = now()
    private fun callFailed(p: Peer, ip: String, e: Exception) {
        val t = now()
        // Not on the network yet, or only just (v0.2.5.4): that says nothing about the router (27 Dec, "isn't passing anything" was false).
        if (Proto.routeOf(ip) == "router" && (!Home.onRouter() || t - Platform.wifiUpAt < 10_000 || Home.going)) { if (t - p.dialSaid > 30_000) { p.dialSaid = t; Dbg.log("net", "calling ${p.name} at $ip failed while this phone was still arriving on its network: doesn't count") }; return }
        p.dialFails++; if (p.dialFails == 1 && Proto.routeOf(ip) == "router") Tdls.off(p, ip)
        if (t - p.dialSaid > 30_000) { p.dialSaid = t; Dbg.log("net", "calling ${p.name} at $ip failed (${p.dialFails}×): ${e.message}") }
        if (Proto.routeOf(ip) != "router" || p.dialFails < 3 || p.control != null || t - (p.seen["router"] ?: 0L) > 8_000 || !Home.onRouter()) return
        if (t - p.stuckAt < 300_000 || Home.going || t - Platform.wifiUpAt < 10_000) return
        // Just started, just updated, or just back (v0.2.5.6; 30 Dec: "restart the router", 9 s before they were connected over it).
        if (t - startedAt < 30_000 || t - p.renewedAt < 30_000) return
        p.stuckAt = t
        // This phone's own Android refuses the call: that's no router (v0.2.5; seen 26 Dec on a Huawei, just off the screen).
        if (kept(e.message)) { background(p, myName); return }
        if (p.btNearby && Trust.accepted(p)) thread(isDaemon = true) {
            val mine = Home.addresses().firstOrNull() ?: return@thread
            val word = Beacon.askToCall(p, mine)
            Thread.sleep(6_000)
            if (p.control == null && kept(word)) { background(p, p.name); return@thread }
            if (p.control == null && Home.onRouter() && now() - (p.seen["router"] ?: 0L) < 10_000) stuck(p)
        } else stuck(p)
    }
    private fun kept(m: String?) = m != null && (m.contains("EPERM") || m.contains("not permitted", ignoreCase = true) || m.contains("EACCES"))
    private fun background(p: Peer, who: String) = p.add(InfoEvent("$who keeps Velox off the network while it isn't on screen. Open Velox there; to end it for good, allow Velox to run in the background (battery settings, \"App launch\" on Huawei)."))
    private fun stuck(p: Peer) = p.add(InfoEvent("${Beacon.wifiSsid().ifEmpty { "Your router" }} isn't passing anything between $myName and ${p.name}: they hear each other, but nothing gets through. Restart the router, or look for \"AP isolation\" in it. " + (if (Radios.btOn()) "Files go another way meanwhile." else "Turn on Bluetooth, and files go another way.")))

    /** Delivers one message on a short-lived connection (used during the route race). */
    /**
     * Sends something that must arrive (like "close the link"): over the connection, else straight to the other
     * device's router address, else its address on the link we're leaving.
     */
    /** Mirrored notes and test lines go out in order, never from the screen's thread. */
    private val mirrorOut = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Sends [j] to [p] in the background; if it can't go now and [keep] is set, it's sent when [p] is back. */
    /** A test log line for the other device: in order, kept while it can't be delivered. */
    fun mirrorLine(p: Peer, text: String) {
        val j = Proto.obj("t" to "test_line", "text" to text, "no" to lineNo.incrementAndGet(), "run" to lineRun)
        if (SpeedState.etaAt > 0) j.put("left", ((SpeedState.etaAt - now()) / 1000).coerceAtLeast(1))
        mirrorOut.execute { queued(p, j) }
    }
    private val lineNo = AtomicInteger(0)
    private val lineRun = UUID.randomUUID().toString().take(8)

    /** Something that must come after the lines before it, and must arrive (a test's result, its end): sent twice, counted once. */
    fun mirrorMsg(p: Peer, j: JSONObject) {
        j.put("mid", UUID.randomUUID().toString().take(8))
        mirrorOut.execute { queued(p, j) }
        thread(isDaemon = true) { Thread.sleep(6000); mirrorOut.execute { if (p.pendingLines.isEmpty()) send(p, j) } }
    }
    private fun queued(p: Peer, j: JSONObject) {
        if (p.pendingLines.isEmpty() && send(p, j)) { if (j.has("no")) { p.sentLines.addLast(now() to j.toString()); while (p.sentLines.size > 10) p.sentLines.pollFirst() }; return }
        p.pendingLines.add(j.put("late", true).toString()); while (p.pendingLines.size > 300) p.pendingLines.poll()
    }
    private val gotMids = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private fun firstTime(j: JSONObject): Boolean { val m = j.optString("mid"); if (m.isEmpty()) return true; if (gotMids.size > 300) gotMids.clear(); return gotMids.add(m) }

    fun mirror(p: Peer, j: JSONObject, keep: String? = null) {
        mirrorOut.execute {
            if (!send(p, j) && keep != null) { p.pendingNotes.add(keep); while (p.pendingNotes.size > 50) p.pendingNotes.poll() }
        }
    }

    fun sendAny(p: Peer, j: JSONObject): Boolean {
        if (send(p, j)) return true
        for (ip in listOfNotNull(p.addrs["router"], p.routeIp, p.addrs["hotspot"]).distinct())
            if (oneShot(ip, j, if (ip == p.routeIp) p.factory() else SocketFactory.getDefault())) return true
        Dbg.log("net", "couldn't deliver ${j.optString("t")} to ${p.name}")
        return false
    }

    fun oneShot(ip: String, j: JSONObject, factory: SocketFactory = SocketFactory.getDefault()): Boolean = try {
        val c = Proto.connect(ip, Proto.KIND_CONTROL, null, factory, 4000)
        val cc = ControlConn(c, outgoing = true)
        c.socket.soTimeout = 4000
        cc.send(hello(cc, once = true))
        // Who's there, and is it really that one? Only then the message (v0.2.4).
        val h = Proto.readFrame(c.inp); cc.theirPub = Crypto.un64(h.optString("pub")).takeIf { it.size == 64 }
        if (cc.theirPub != null) {
            cc.theirCommit = Crypto.un64(h.optString("cm")); cc.send(auth(cc))
            var a = JSONObject(); for (i in 0 until 5) { a = Proto.readFrame(c.inp); if (a.optString("t") == "auth") break }
            check(proven(cc, a) && Trust.same(h.optString("id"), cc.theirPub!!)) { "it isn't who it says" }
        }
        val ok = cc.send(j)
        try { Proto.readFrame(c.inp) } catch (_: Exception) {}
        c.close(); ok
    } catch (e: Exception) { false }

    @Volatile var fault = ""
    /** The last answer of each kind, per device: a question that comes twice gets it again. */
    private val answered = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, JSONObject>>()
    private val askedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun p0(cc: ControlConn) = cc.peer?.id ?: ""
    private fun kindOf(t: String) = when (t) { "p2p_create", "p2p_ready", "p2p_failed" -> "p2p"; "lohs_create", "lohs_ready", "lohs_failed" -> "lohs"; "p2p_join", "p2p_joined" -> "p2pjoin"; "lohs_join", "lohs_joined" -> "lohsjoin"; "lohs_next", "lohs_next_a" -> "next"; else -> "-" }
    private val ANSWERS = setOf("p2p_ready", "p2p_failed", "lohs_ready", "lohs_failed", "p2p_joined", "lohs_joined", "lohs_next_a")
    fun send(p: Peer, j: JSONObject): Boolean {
        if (j.optString("t") in ANSWERS) answered[p.id + "|" + kindOf(j.optString("t"))] = now() to JSONObject(j.toString())
        if (fault.isNotEmpty() && j.optString("t") in fault.split(",")) { Dbg.log("hook", "SWALLOWED ${j.optString("t")}"); fault = ""; return true }
        val cc = p.control ?: return false
        // Not accepted here (or not who it was): it's told nothing.
        if (!cc.trusted && j.optString("t") !in Trust.FREE) return false
        return cc.send(j)
    }

    /** Waits up to [ms] for a live control connection. */
    /** No calls to a router address of another network than this phone's, unless the device was heard there just now (v0.2.5.2). */
    private fun near(p: Peer, ip: String) = Proto.routeOf(ip) != "router" || now() - (p.seen["router"] ?: 0L) < 20_000 || Home.addresses().any { Proto.net(it) == Proto.net(ip) }

    fun awaitControl(p: Peer, ms: Long): Boolean {
        val end = now() + ms
        while (now() < end) {
            if (p.control != null) return true
            p.ip?.takeIf { near(p, it) }?.let { if (shouldDial(p) || (p.control == null && !p.dialing && now() - p.lostAt > 2000)) dial(p, it) }
            Thread.sleep(500)
        }
        return p.control != null
    }

    fun ping(p: Peer): Long? {
        val n = pingSeq.incrementAndGet()
        val f = CompletableFuture<Long>()
        pings[n] = f
        if (!send(p, Proto.obj("t" to "ping", "n" to n, "ts" to System.nanoTime()))) { pings.remove(n); return null }
        return try { f.get(3, TimeUnit.SECONDS) } catch (e: Exception) { null } finally { pings.remove(n) }
    }

    // ---------------- who's there ----------------
    /** The other device is who it says: it's judged, and the connection becomes the one with it. */
    private fun greeted(cc: ControlConn, p: Peer) {
        Dbg.with(p)          // everything this connection does is about that device
        Trust.judge(cc, p)
        if (cc.isClosed) return
        Trust.settle(cc, p)
        // Somebody with another key takes nothing over from the device it claims to be: not its connection, not its name.
        if (cc.fake && p.control?.let { it.trusted && !it.isClosed } == true) return
        cc.hi?.let { p.name = it.optString("name", p.name); p.plat = it.optString("plat", p.plat); p.version = it.optString("ver", p.version) }
        // An answer to one message only (sent on a short connection).
        if (!cc.once && !cc.theyOnce) { if (!attach(cc, p)) return }
        if (cc.trusted && !cc.legacy) cc.send(Trust.open(cc))
        opened(cc, p)
    }

    private fun attach(cc: ControlConn, p: Peer): Boolean {
        val old = p.control
        // Both sides may dial at once. Keep the link dialed by the lower id, unless the new one is a
        // switched route (hotspot / Wi-Fi Direct), which always wins.
        val newByLower = if (cc.outgoing) myId < p.id else p.id < myId
        val oldByLower = old != null && (if (old.outgoing) myId < p.id else p.id < myId)
        val newSwitched = Proto.routeOf(cc.remoteIp) != "router"
        if (old != null && old !== cc && !old.isClosed && oldByLower && !newByLower && !newSwitched && (old.trusted || !cc.trusted) &&
            Proto.routeOf(old.remoteIp) == Proto.routeOf(cc.remoteIp)) {
            cc.close(); return false
        }
        p.control = cc
        if (Proto.routeOf(cc.remoteIp) == "router") p.stuckAt = 0
        if (old != null && old !== cc) old.close()
        cc.remoteIp?.let { p.addrs[Proto.routeOf(it)] = it; if (Proto.routeOf(it) == "router") p.sharedAt = now() }
        p.lastSeen = now()
        publish()
        History.changed(p)
        return true
    }

    /** What an accepted device tells about itself. */
    private fun onAbout(p: Peer, j: JSONObject) {
        Prep.onCard(p, j.optJSONObject("card")); p.wfd = j.optBoolean("wfd")
        j.optJSONObject("auto")?.let { p.auto = it }
        // What "fastest" means: the pair agrees on the one set last (the golden rule).
        if (j.optLong("fmAt") > FastMetric.at && j.optString("fm").isNotEmpty()) FastMetric.adopt(j.optString("fm"), j.optLong("fmAt"))
        // The same device under an older ID (Velox reinstalled there): one entry, not two.
        val hw = j.optString("hw")
        if (hw.isNotEmpty()) {
            val pr = ctx.prefs()
            if (pr.getString("hw_${p.id}", "") != hw) pr.edit().putString("hw_${p.id}", hw).apply()
            for (q in peerMap.values.toList()) if (q.id != p.id && q.control == null && pr.getString("hw_${q.id}", "") == hw) {
                Dbg.log("devices", "${q.name} came back with a new ID (reinstalled): the old entry goes")
                val old = pr.getString("rs_${q.id}", null)
                if (old != null && !pr.contains("rs_${p.id}")) pr.edit().putString("rs_${p.id}", old).apply()
                forget(q, quiet = true)
            }
        }
    }

    /** Accepted on both sides: what waited goes out now. Called whenever one side says so; does its work once. */
    fun opened(cc: ControlConn, p: Peer) {
        if (!cc.trusted) return
        cc.about?.let { cc.about = null; onAbout(p, it) }
        if (cc.gate != "open" || cc.once || cc.theyOnce || p.control !== cc || synchronized(cc) { cc.upDone.also { cc.upDone = true } }) return
        p.awayAt = 0L
        // Now connected: send waiting messages and offer to continue interrupted transfers.
        thread(isDaemon = true) {
            Thread.sleep(500)
            // A chat cleared here while the other device was away: it clears its copy now.
            ctx.prefs().getString("clr_${p.id}", null)?.let { k ->
                if (send(p, Proto.obj("t" to "clear_chat", "speeds" to (k == "speeds")))) ctx.prefs().edit().remove("clr_${p.id}").apply()
            }
            flushTexts(p); flushDeletes(p)
            // First agree on transfers changed while apart (a cancel there wins), then offer to continue.
            try { XferSync.run(p) } catch (e: Exception) { Dbg.log("sync", e.message ?: "") }
            Sender.onReconnect(p); Receiver.onReconnect(p)
            thread(isDaemon = true) { Resume.offerAll(p) }
            // The last lines may have gone into a connection that was just dying: once more, the numbers sort out doubles.
            for ((at, l) in p.sentLines.toList()) if (now() - at < 60_000) cc.send(JSONObject(l).put("late", true))
            // Catch up: the test log first (in order), then notes, then the current route state.
            while (true) { val l = p.pendingLines.peek() ?: break; if (!send(p, try { JSONObject(l) } catch (_: Exception) { Proto.obj("t" to "test_line", "text" to l) })) break; p.pendingLines.poll() }
            while (true) { val n = p.pendingNotes.poll() ?: break; send(p, Proto.obj("t" to "note", "text" to n, "late" to true)) }
            p.sentState = ""; publish()
        }
    }

    // ---------------- control dispatch ----------------
    fun onControl(cc: ControlConn, j: JSONObject) {
        val t = j.optString("t")
        if (t == "hello") {
            // This phone, talking to itself over an address that's its own (v0.2.4).
            if (j.optString("id") == myId) { Dbg.log("net", "that was this phone itself (${cc.remoteIp}): closed"); cc.close(); return }
            val p = peerFor(j.getString("id"))
            cc.peer = p; cc.hi = j
            val pub = Crypto.un64(j.optString("pub"))
            if (pub.size == 64) {
                // It says who it is; next it has to prove it (v0.2.4). Nothing else counts before that.
                cc.theirPub = pub; cc.theirCommit = Crypto.un64(j.optString("cm")); cc.theyOnce = j.optBoolean("once")
                cc.send(auth(cc)); return
            }
            cc.legacy = true; cc.theyOnce = j.optBoolean("once"); cc.gate = "open"; cc.about = j
            greeted(cc, p)
            return
        }
        if (t == "auth") {
            val p = cc.peer ?: return
            if (!proven(cc, j)) { Dbg.log("trust", "somebody at ${cc.remoteIp} says it's ${p.name} and can't prove it: closed"); cc.close(); return }
            greeted(cc, p)
            return
        }
        if (cc.met == null && !cc.legacy) return        // not proven yet: nothing counts
        val p = cc.peer ?: return
        p.lastSeen = now()
        if (!cc.trusted && t !in Trust.FREE) { Trust.refused(cc, p, t); return }
        if (t != "ka" && t != "copy_live" && t != "ping" && t != "pong" && t != "route_state") Quiet.touch()
        val xfer = j.optString("xfer")
        // "This PC" in a reason means the device that says it.
        j.optString("rid").takeIf { it.isNotEmpty() }?.let { r -> cc.send(Proto.obj("t" to "got", "rid" to r)); if (gotMids.size > 300) gotMids.clear()
            // Asked again: the answer that was given may be what got lost (v0.2.5.6).
            if (!gotMids.add(r)) { answered[p0(cc) + "|" + kindOf(j.optString("t"))]?.let { (at, a) -> if (at > (askedAt[r] ?: Long.MAX_VALUE)) { Dbg.log("net", "the answer ${a.optString("t")} goes out again"); cc.send(a) } }; return }
            if (askedAt.size > 300) askedAt.clear(); askedAt[r] = now() }
        j.optString("reason").takeIf { it.contains("this PC") || it.contains("this phone") }?.let { j.put("reason", it.replace("this PC", p.name).replace("this phone", p.name)) }
        when (t) {
            "ka" -> cc.clock(j)
            // The speed test copies like a file (v0.2.5.5): how it goes, and what arrived.
            "copy_live" -> Copy.onLive(p, j)
            "copy_end" -> Copy.onEnd(j)
            "copy_q" -> Copy.onAsk(p, j)
            // Not shown before 0.2.6: who [p] is busy with.
            "busy" -> { val w = if (j.optBoolean("on")) j.optString("with").ifEmpty { "?" } else ""; if (w != p.busyWith) { p.busyWith = w; Dbg.log("busy", if (w.isEmpty()) "${p.name} is free again" else "${p.name} is busy${if (w == "?") "" else " with $w"}") } }
            "tdls_a" -> pending["tdls:" + p.id]?.complete(j)
            "got" -> pending["got:" + j.optString("rid")]?.complete(j)
            // One thing at a time, and a clean start on both devices (v0.2.5.4).
            "turn_ask" -> Turn.onAsk(p, cc, j)
            "turn_a" -> pending["turn:" + j.optString("id")]?.complete(j)
            "test_wait" -> SpeedState.onWait(p, j.optString("why"))
            "turn_end" -> Turn.onEnd(p, j.optString("id"))
            "turn_end_a" -> pending["turnend:" + j.optString("id")]?.complete(j)
            "clean_ack" -> pending["cleana:" + p.id]?.complete(j)
            "lohs_next" -> PhoneSwitch.onNext(p, j)
            "lohs_next_a" -> pending["next:" + p.id]?.complete(j)
            "gate" -> Trust.onGate(cc, p, j)
            "knock" -> Trust.onKnock(cc, p, j)
            "qr" -> Trust.onQr(cc, p, j)
            "forgot" -> Trust.onForgot(cc, p)
            "forgot_a" -> Trust.onForgotAnswer(cc, p)
            // v0.2.0
            "wfd_on", "wfd_want", "wfd_q", "wfd_join", "wfd_host", "wfd_use", "wfd_end" -> Wfd.onMessage(p, j)
            "gov" -> Governor.onMessage(p, j)
            "card" -> Prep.onCard(p, j.optJSONObject("card"))
            "name" -> { val n = j.optString("name"); if (n.isNotBlank() && n != p.name) { p.name = n; publish(); History.changed(p) } }
            "ask_show" -> SharedAsk.onShow(p, j)
            "ask_answer" -> SharedAsk.onAnswer(p, j)
            "ask_done" -> SharedAsk.onDone(p, j)
            "tdls" -> thread(isDaemon = true) { Tdls.onAsk(p, j) }
            // v0.2.1 join pop-up: the other device waits for you to join its network (or Skip from either side).
            "join_wait" -> Routes.onRemoteJoin(p, j.optString("ssid"), j.optBoolean("on"), j.optBoolean("hb"), j.optString("wid"), j.optLong("ms"))
            // It's looking for this phone's hotspot (v0.2.5.5): nothing runs out of time here meanwhile.
            "join_look" -> { Routes.lookedAt = now(); Budget.hold() }
            "lohs_up" -> Routes.hostSaid(j.optString("ssid"), j.optBoolean("ok", true))
            "hs_q" -> thread(isDaemon = true) { send(p, Proto.obj("t" to "hs_a", "up" to PhoneHotspot.isOpen(j.optString("ssid")))) }
            "hs_a" -> pending["hsq:" + p.id]?.complete(j)
            "test_end" -> if (firstTime(j)) SpeedState.remoteEnded(p)
            "join_skip" -> { Dbg.log("join", "${p.name} skipped the join"); Routes.remoteSkip(p.name) }
            "xfer_alive" -> cc.send(Proto.obj("t" to "xfer_alive_a", "xfer" to xfer, "alive" to Sender.isBusy(xfer), "state" to Sender.state(xfer)))
            "xfer_alive_a" -> pending["alive:$xfer"]?.complete(j)
            "xfer_have" -> Receiver.onHave(p, xfer)
            "xfer_have_a" -> pending["have:$xfer"]?.complete(j)
            "xfer_lane" -> Sender.onLane(xfer, j.optInt("lane"))
            "xfer_lost" -> Sender.onLost(p, j)
            "xfer_there" -> cc.send(Proto.obj("t" to "xfer_there_a", "xfer" to xfer, "state" to Receiver.state(xfer)))
            "xfer_there_a" -> pending["alive:$xfer:s"]?.complete(j)
            "xfer_stop" -> Receiver.stopped(xfer, j.optString("reason"), p.name, j.optBoolean("again"))
            "xfer_note" -> (p.events.value.firstOrNull { it is TransferEvent && it.xfer == xfer } as? TransferEvent)?.let { it.moveNote = j.optString("text"); it.moveAct = ""; tick.value = now() }
            "xfer_disk" -> (p.events.value.firstOrNull { it is TransferEvent && it.xfer == xfer } as? TransferEvent)?.let { it.otherDisk = j.optInt("share") }
            "keep_route" -> { Visit.keep(p, j.optString("route").ifEmpty { null }, tell = false); if (p.activeRoute == null) { p.manualRoute = Visit.kept(p); publish() } }
            "offer_show" -> MidSwitch.onShow(p, j)
            "offer_ans" -> MidSwitch.onAnswer(p, j)
            "always" -> Auto.setAlways(p, j.optBoolean("on"), tell = false)
            "picking" -> KeepAlive.pick(p, j.optBoolean("on"), tell = false)
            "offer_done" -> MidSwitch.onDone(p, j)
            "ping" -> cc.send(Proto.obj("t" to "pong", "n" to j.optInt("n"), "ts" to j.optLong("ts")))
            "pong" -> pings[j.optInt("n")]?.complete((System.nanoTime() - j.optLong("ts")) / 1000)
            "pref_sync" -> if (j.optString("key") == "fast_metric") FastMetric.set(j.optString("value"), from = p)
            "inet_q" -> cc.send(Proto.obj("t" to "inet_a", "ok" to KeepAlive.online()))
            "msg" -> {
                KeepAlive.touch(p); Dbg.log("chat", "a message from ${p.name} arrived")      // never what's in it
                // A message sent again after a reconnect isn't shown twice.
                val mid = j.optString("id")
                if (mid.isEmpty() || p.events.value.none { it is TextEvent && it.id == mid })
                    p.add(TextEvent(false, j.optString("text"), id = mid.ifEmpty { UUID.randomUUID().toString() }))
            }
            "msg_delete" -> p.events.value.firstOrNull { it is TextEvent && it.id == j.optString("id") }?.let { remove(p, it) }
            "offer" -> Receiver.onOffer(p, cc, j)
            "accept", "wait", "reject", "already" -> pending[xfer]?.complete(j)
            "done" -> pending["done:$xfer"]?.complete(j)
            "progress" -> Sender.onProgress(j)
            "pause" -> {
                val on = j.optBoolean("on")
                val te = p.events.value.firstOrNull { it is TransferEvent && it.xfer == xfer } as? TransferEvent
                if (on) te?.moving = j.optString("moving")
                Sender.setPaused(p, xfer, on); Receiver.setPaused(xfer, on, p.name)
                if (!on) te?.moving = ""
            }
            "cancel" -> {
                Receiver.cancel(xfer, notify = false)
                Sender.cancelRemote(xfer, p.name)
            }
            "linkinfo_req" -> cc.send(Proto.obj("t" to "linkinfo", "wifi" to Platform.full(), "ap" to (Routes.ownApIp() ?: "")))
            "linkinfo" -> pending["linkinfo:" + p.id]?.complete(j)
            "p2p_create" -> thread(isDaemon = true) {
                if (PhoneSwitch.refuse(p)) send(p, Proto.obj("t" to "p2p_failed", "reason" to "busy with another setup"))
                // A PC always joins as ordinary Wi-Fi: plain WPA2 for it (v0.2.4).
                else Routes.hostP2p(p, wpa2 = j.optBoolean("wpa2") || p.plat == "windows")
            }
            "race_share" -> if (firstTime(j)) PhoneSwitch.onRaceShare(p, j)
            "p2p_ready", "p2p_failed" -> { if (j.optString("t") == "p2p_ready") Proto.learn(j.optString("ip"), "direct"); pending["p2p:" + p.id]?.complete(j) }
            // The other phone joined our group: send to it over Wi-Fi Direct too (both ways).
            "p2p_joined" -> if (j.optBoolean("swap")) pending["p2pjoin:" + p.id]?.complete(j)
                else if (j.optString("ip").isNotEmpty()) { Proto.learn(j.optString("ip"), "direct"); p.routeIp = j.optString("ip"); p.activeRoute = "direct"; p.linkHow = if (j.optBoolean("wifi")) "us_group" else "us"; p.linkNo = Routes.groupNo(); KeepAlive.ready(p); p.add(InfoEvent("Now on ${if (p.asWifi) "this phone's hotspot" else "Wi-Fi Direct"} (both ways)")); publish() }
            "p2p_join" -> thread(isDaemon = true) { PhoneSwitch.onJoinRequest(p, j) }
            "resume_offer" -> Resume.onOffer(p, j)
            "resume_info" -> Resume.onInfo(p, j)
            "resume_answer" -> Resume.onAnswer(p, j)
            "p2p_end" -> thread(isDaemon = true) {
                p.byeAt = now()
                PhoneSwitch.onGroupEnd(p, j.optLong("no"))
            }
            // Phone hotspot between two phones
            "lohs_create" -> thread(isDaemon = true) {
                if (PhoneSwitch.refuse(p)) send(p, Proto.obj("t" to "lohs_failed", "reason" to "busy with another setup"))
                else PhoneHotspot.host(j.optString("kind", "lohs")) { PhoneHotspot.answer(p, it) }
            }
            "lohs_ready", "lohs_failed" -> pending["lohs:" + p.id]?.complete(j)
            "lohs_join" -> thread(isDaemon = true) { PhoneHotspot.onJoinRequest(p, j) }
            "lohs_joined" -> PhoneHotspot.onJoined(p, j)
            "lohs_end" -> { p.byeAt = now(); Routes.hostClosed(p, j.optLong("no")); thread(isDaemon = true) { PhoneHotspot.onEnd(p, j); publish() } }
            "hotspot_join" -> thread(isDaemon = true) { Routes.joinHotspotAndTest(p, j) }
            "race_progress" -> if (SpeedState.fresh(p, j.optString("run"), j.optInt("no"))) SpeedState.remoteLine(p, j.optString("text"), prefix = false, late = j.optBoolean("late"), left = j.optInt("left"))
            // Stops any measuring on this side at once (also the hotspot leg a PC asked for).
            "test_stop" -> { Budget.stop(); SpeedState.stop(p) }
            "test_line" -> if (SpeedState.fresh(p, j.optString("run"), j.optInt("no"))) SpeedState.remoteLine(p, j.optString("text"), late = j.optBoolean("late"), left = j.optInt("left"))
            "note" -> {
                if (j.optString("text").contains("It closes 5 min after")) p.closesIdle = true
                p.add(InfoEvent("${p.name}: ${j.optString("text")}", remote = true))
            }
            "route_state" -> onRouteState(p, j)
            "xfer_streams" -> Receiver.setStreams(j.optString("xfer"), j.optInt("n"))
            "race_result" -> SpeedState.onRaceResult(p, j)
            "results_table" -> SpeedState.onTable(p, j)
            "log_req" -> thread(isDaemon = true) { Logs.answer(cc, p, j) }
            "log_resp" -> pending["log:" + p.id]?.complete(j)
            "clean_done" -> pending["clean:" + p.id]?.complete(j)
            "clean_slate" -> thread(isDaemon = true) { Dbg.with(p); Clean.onAsk(p, cc, j) }
            "route_close" -> thread(isDaemon = true) { if (!SpeedState.running.value) PhoneSwitch.deactivate(p) }
            "clear_prefs" -> thread(isDaemon = true) { Visit.clearPrefs(p, fromPeer = true) }
            "clear_chat" -> thread(isDaemon = true) { clearChat(p, j.optBoolean("speeds"), fromPeer = true) }
            "apk_req" -> thread(isDaemon = true) { askToUpdate(p) }
            "update_please" -> {
                val v = j.optString("ver")
                if (Trust.accepted(p) && Logs.newerThan(v, Proto.VERSION)) {
                    p.add(InfoEvent("${p.name} runs Velox $v and asks this phone to update", remote = true))
                    Alerts.updatePlease(p, v)
                }
            }
            "race_start" -> cc.send(Proto.obj("t" to "race_progress", "text" to "The route race runs from the Windows app."))
            // Auto-switch (the Windows app decides and sets the route up)
            "route_join" -> thread(isDaemon = true) { RouteSwitch.join(p, j) }
            "route_cancel" -> RouteSwitch.cancel(p, j)
            "route_active" -> RouteSwitch.onActive(p, j)
            "route_none", "route_ask", "route_abort" -> pending["route:" + p.id]?.complete(j)
            "route_setup" -> RouteAsk.onPcSetup(p, j)
            "route_step" -> RouteAsk.onPcStep(j)
            "route_setup_end" -> RouteAsk.endPcSetup()
            "xfer_sync" -> thread(isDaemon = true) { XferSync.onAsk(p, j) }
            "xfer_state" -> pending["xfersync:" + p.id]?.complete(j)
            "route_down" -> RouteSwitch.down(p)
            "test_progress" -> SpeedState.line(j.optString("text"), mirror = false)
        }
    }

    /** Sends a message, or keeps it (with a clock) until the device is connected. Never lost. */
    fun sendText(p: Peer, text: String) {
        val e = TextEvent(true, text)
        KeepAlive.touch(p)
        Trust.start(p)
        val open = p.control?.let { it.trusted && it.gate == "open" } ?: false
        val sent = open && send(p, Proto.obj("t" to "msg", "id" to e.id, "text" to text))
        e.pending = !sent; Dbg.log("chat", if (sent) "a message to ${p.name} sent over the open connection" else "a message to ${p.name} waits: no open connection")
        p.add(e)          // in the chat first: what waits below looks for it there
        if (!sent) {
            // It hasn't accepted this phone yet: it's asked, and the message goes when it has.
            if (p.control != null) kotlin.concurrent.thread(isDaemon = true) {
                var said = ""
                if (!Trust.awaitOpen(p, "a message", { e.pending && p.events.value.contains(e) }) { s -> if (s != said) { said = s; p.add(InfoEvent(s, remote = true)) } } && e.pending && p.events.value.contains(e)) p.add(InfoEvent("${p.name} said not now. The message waits here"))
                else if (e.pending) flushTexts(p)
            }
            // A message is no reason to change routes (v0.2.4): it waits up to 10 s for both to be home, then it goes over
            // Bluetooth, which needs no link at all. A link of its own is only the last resort.
            if (p.control == null && p.btNearby) kotlin.concurrent.thread(isDaemon = true) {
                // (v0.2.5: 3 s, and none without Wi-Fi: with it off, a message took 25 s for nothing.)
                if (Radios.wifiOn()) { Home.await(3_000); Home.both(p, "a message is waiting", 3_000) }
                if (p.control == null && !awaitControl(p, 1_500) && !Beacon.sendMessages(p) && Radios.needWifi()) Sender.autoConnect(p)
            }
        }
    }

    /** Deletes a message on this device only (v0.2.0: only "Clear chat" affects both devices). */
    fun deleteText(p: Peer, e: TextEvent) {
        remove(p, e)
    }

    private fun flushDeletes(p: Peer) {
        val q = ctx.prefs().getString("mdel_${p.id}", "") ?: ""
        if (q.isEmpty()) return
        val left = q.split(",").filter { it.isNotEmpty() && !send(p, Proto.obj("t" to "msg_delete", "id" to it)) }
        ctx.prefs().edit().putString("mdel_${p.id}", left.joinToString(",")).apply()
    }

    fun flushTexts(p: Peer) {
        for (e in p.events.value) if (e is TextEvent && e.mine && e.pending) {
            if (send(p, Proto.obj("t" to "msg", "id" to e.id, "text" to e.text))) e.pending = false else break
        }
        History.changed(p); tick.value = now()
    }

    /** Takes an item out of the chat (the files it points at are not touched). */
    /**
     * Clear chat: this device's chat with [p] on both devices (received files stay). [speeds]: also forget the
     * speed results with it. If the other device is away, it clears its copy when it's back.
     */
    fun clearChat(p: Peer, speeds: Boolean, fromPeer: Boolean = false) {
        History.clear(p)
        p.unread = 0; p.unreadStopped = false
        if (speeds) {
            PhoneSwitch.forget(p)
            SpeedState.tables.value = SpeedState.tables.value - p.id
        }
        if (!fromPeer && !send(p, Proto.obj("t" to "clear_chat", "speeds" to speeds)))
            ctx.prefs().edit().putString("clr_${p.id}", if (speeds) "speeds" else "chat").apply()
        p.add(InfoEvent(if (fromPeer) "${p.name} cleared this chat on both devices" else "Chat cleared on both devices", remote = true))
        publish()
    }

    /** This phone runs the older Velox: ask [p] (newer) to send its app now; with no answer, GitHub's file. */
    @Volatile var apkAskedAt = 0L
    /** Which device was asked (v0.2.5.5): only its file opens the installer by itself. */
    @Volatile var apkAskedOf = ""
    fun requestApk(p: Peer, c: Context) {
        if (!Trust.accepted(p)) { p.add(InfoEvent("Accept ${p.name} first: updates only come from accepted devices")); return }
        apkAskedAt = now(); apkAskedOf = p.id
        if (send(p, Proto.obj("t" to "apk_req"))) p.add(InfoEvent("Asked ${p.name} for Velox ${p.version}: its installer opens when it's here"))
        else { apkAskedOf = ""; Logs.updateNow(c) }
    }

    /** This device runs the newer Velox: tell [p] to update (another phone also gets this phone's installer). */
    fun askToUpdate(p: Peer) {
        val sent = send(p, Proto.obj("t" to "update_please", "ver" to Proto.VERSION))
        if (!sent) { p.add(InfoEvent("${p.name} isn't connected; update it from Releases")); return }
        if (p.plat == "android") {
            try {
                val f = java.io.File(ctx.applicationInfo.sourceDir)
                // Never queue the same installer twice.
                if (p.events.value.any { it is TransferEvent && it.mine && !it.finished && it.title == "Velox ${Proto.VERSION}.apk" }) {
                    p.add(InfoEvent("Velox ${Proto.VERSION} is already on its way to ${p.name}")); return
                }
                Sender.enqueue(p, "Velox ${Proto.VERSION}.apk", listOf(Src("Velox-${Proto.VERSION}.apk", f.length(), f.lastModified(), false, null, f)))
                p.renewedAt = now() + 90_000       // it installs, and starts again
                p.add(InfoEvent("Sending ${p.name} Velox ${Proto.VERSION}: open the file there to update"))
            } catch (e: Exception) { p.add(InfoEvent("Couldn't send the installer (${e.message}); asked ${p.name} to update from Releases")) }
        } else p.add(InfoEvent("Asked ${p.name} to update to Velox ${Proto.VERSION}"))
    }

    fun remove(p: Peer, e: Event) {
        synchronized(p) { p.events.value = p.events.value.filter { it !== e } }
        History.changed(p)
    }

    /** A 2 s check that the other side answers on its current address. */
    /** True if Velox on the other device answers on the address we'd send to; knocks for up to [withinMs]. */
    fun reachable(p: Peer, withinMs: Long = 2000): Boolean {
        val until = now() + withinMs
        while (true) {
            val ip = p.ip ?: return false
            val ok = try { p.factory().createSocket().use { it.connect(InetSocketAddress(ip, Proto.PORT), 2000); true } } catch (_: Exception) { false }
            if (ok) return true
            if (now() >= until) { Dbg.log("net", "no answer from ${p.name} at $ip"); return false }
            Thread.sleep(700)
        }
    }
}
