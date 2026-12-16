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
class TextEvent(val mine: Boolean, val text: String, override val time: Long = now()) : Event() {
    /** Not sent yet: waits for the device to connect. */
    @Volatile var pending = false
}
class ResumeEvent(val xfer: String, val title: String, override val time: Long = now()) : Event() {
    @Volatile var text = ""
    @Volatile var answered = false
}
class InfoEvent(val text: String, override val time: Long = now()) : Event()
class TransferEvent(
    val xfer: String, val mine: Boolean, val title: String, val total: Long, val files: Int,
    override val time: Long = now()
) : Event() {
    val done = AtomicLong(0)
    /** Bytes the receiver has confirmed (sender side only); -1 until the first report. */
    val confirmed = AtomicLong(-1)
    @Volatile var status = "Queued"
    @Volatile var finished = false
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
    /** Where the files ended up (receiver: saved files; sender: source URIs or paths). */
    @Volatile var paths: List<String> = emptyList()
    /** Top folder of a received folder transfer, if any. */
    @Volatile var folder: String = ""
    /** Set by Retry on a waiting card: try connecting again. */
    @Volatile var wantRetry = false
    /** A short problem shown on the card (e.g. "No app can open this file"). */
    @Volatile var note = ""
    /** Bytes that were already on the other side (skipped): shown in progress, not in speed. */
    @Volatile var skipped = 0L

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
        if (on) pauseStart = now() else { if (pauseStart > 0) pausedMs += now() - pauseStart; pauseStart = 0 }
        paused = on
        if (!finished) status = if (on) "Paused" else if (mine) "Sending" else "Receiving"
    }
}

class Peer(val id: String) {
    @Volatile var name = "Unknown"
    @Volatile var plat = "?"
    /** Addresses by route, learned from discovery. */
    val addrs = ConcurrentHashMap<String, String>()
    val seen = ConcurrentHashMap<String, Long>()
    @Volatile var lastSeen = 0L
    @Volatile var control: ControlConn? = null
    @Volatile var offerOutstanding = false
    @Volatile var dialing = false
    /** When the control connection was last lost (or the peer first seen). */
    @Volatile var lostAt = now()
    /** Seen over the Bluetooth beacon. */
    @Volatile var bt: Beacon.Seen? = null
    /** Route forced by an auto-switch (hotspot or direct), with its target address and socket factory. */
    @Volatile var activeRoute: String? = null
    @Volatile var routeIp: String? = null
    @Volatile var routeFactory: SocketFactory? = null
    /** Route picked by hand ("router", "hotspot", "direct"); null = Auto. Not saved: Auto after a restart. */
    @Volatile var manualRoute: String? = null
    val events = MutableStateFlow<List<Event>>(emptyList())
    val queue = java.util.concurrent.LinkedBlockingQueue<OutgoingJob>()
    @Volatile var worker: Thread? = null

    val online get() = control != null || now() - lastSeen < 8000
    val btNearby get() = bt?.let { now() - it.at < 15_000 } == true

    /** The address to use right now: the switched route, the live control connection, then discovery. */
    val ip: String?
        get() = routeIp ?: control?.remoteIp ?: addrs["router"] ?: addrs["hotspot"] ?: addrs["direct"]

    /**
     * Sockets to a switched route go through that network when we joined it as ordinary Wi-Fi (a hotspot, or a
     * group joined that way): otherwise Android sends them out over its main network (often mobile data).
     */
    fun factory(): SocketFactory =
        if (routeFactory != null && routeIp != null) routeFactory!! else SocketFactory.getDefault()

    val route: String get() = Proto.routeOf(ip)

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
        if (e is InfoEvent) {
            Dbg.log(name, e.text)
            // During a speed test, setup steps also show in the test's log.
            if (SpeedState.running.value) SpeedState.lines.value = (SpeedState.lines.value + e.text).takeLast(60)
        }
        synchronized(this) { events.value = events.value + e }
        History.changed(this)
    }
}

class ControlConn(val c: Proto.Conn, val outgoing: Boolean) {
    @Volatile var peer: Peer? = null
    @Volatile var lastRx = now()
    @Volatile var lastTx = now()
    val isClosed get() = closed.get()
    val remoteIp: String? = c.socket.inetAddress?.hostAddress
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    fun send(j: JSONObject): Boolean = try {
        synchronized(c.out) { Proto.writeFrame(c.out, j) }; lastTx = now(); true
    } catch (e: Exception) { close(); false }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        c.close()
        peer?.let { if (it.control === this) { it.control = null; it.lostAt = now(); Core.publish() } }
    }

    fun loop() {
        try { while (true) { val j = Proto.readFrame(c.inp); lastRx = now(); Core.onControl(this, j) } }
        catch (_: Exception) {} finally { close() }
    }
}

object Core {
    private const val TAG = "Velox"
    lateinit var ctx: Context
    lateinit var myId: String
    @Volatile var myName: String = Build.MODEL ?: "Android"
    private val peerMap = ConcurrentHashMap<String, Peer>()
    val peers = MutableStateFlow<List<Peer>>(emptyList())
    val tick = MutableStateFlow(0L)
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
        myId = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
        myName = prefs.getString("name", null) ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        Proto.autoBuffers = prefs.getBoolean("lab_auto_buf", false)
        try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            mcLock = wm.createMulticastLock("velox").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        History.load()
        Resume.load()
        publish()
        // Wi-Fi Direct connects and drops are announced by Android: notice a group that ended.
        try {
            val f = android.content.IntentFilter(android.net.wifi.p2p.WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            androidx.core.content.ContextCompat.registerReceiver(ctx, object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) {
                    @Suppress("DEPRECATION")
                    val info = i.getParcelableExtra<android.net.wifi.p2p.WifiP2pInfo>(android.net.wifi.p2p.WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    if (info != null && !info.groupFormed) thread(isDaemon = true) { Routes.onP2pDown() }
                }
            }, f, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        } catch (_: Exception) {}
        thread(name = "velox-server", isDaemon = true) { serverLoop() }
        thread(name = "velox-disc-rx", isDaemon = true) { discoveryRx() }
        thread(name = "velox-disc-tx", isDaemon = true) { discoveryTx() }
        thread(name = "velox-tick", isDaemon = true) {
            while (true) { Thread.sleep(300); tick.value = now() }
        }
        thread(name = "velox-keepalive", isDaemon = true) { keepAlive() }
        Beacon.start(ctx)
    }

    fun setName(n: String) {
        myName = n
        ctx.getSharedPreferences("velox", Context.MODE_PRIVATE).edit().putString("name", n).apply()
    }

    /** Pings every live link; a link silent for 15 s is dead and gets dropped (no more "connected" ghosts). */
    private fun keepAlive() {
        while (true) {
            Thread.sleep(2000)
            for (p in peerMap.values) {
                val c = p.control ?: continue
                if (now() - c.lastRx > 15_000) { c.close(); continue }
                if (now() - c.lastTx > 4000) c.send(Proto.obj("t" to "ka"))
            }
        }
    }

    /** Whether this side should dial now. Normally the lower id dials; after 5 s stuck, either side does. */
    fun shouldDial(p: Peer) = p.control == null && !p.dialing && (myId < p.id || now() - p.lostAt > 5000)

    fun publish() {
        // Hide Bluetooth placeholders once the real device (same id prefix) is known.
        val real = peerMap.values.filter { !it.id.startsWith("bt-") }
        val list = peerMap.values.filter { p -> !p.id.startsWith("bt-") || real.none { it.id.startsWith(p.id.removePrefix("bt-")) } }
        peers.value = list.sortedWith(compareBy({ !(it.online || it.btNearby) }, { it.name }))
    }

    fun peerFor(id: String): Peer = peerMap.getOrPut(id) { Peer(id) }

    fun hello(once: Boolean = false) = Proto.obj(
        "t" to "hello", "id" to myId, "name" to myName, "plat" to "android", "ver" to Proto.VERSION, "once" to once
    )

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
            if (!magic.contentEquals(Proto.MAGIC)) { c.close(); return }
            when (c.inp.readUnsignedByte()) {
                Proto.KIND_CONTROL -> {
                    val cc = ControlConn(c, outgoing = false)
                    cc.send(hello())
                    cc.loop()
                }
                Proto.KIND_DATA -> Receiver.handleData(c, Proto.readFrame(c.inp))
                Proto.KIND_SINK -> Speed.serveSink(c, Proto.readFrame(c.inp))
                Proto.KIND_SOURCE -> Speed.serveSource(c, Proto.readFrame(c.inp))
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
                            onDiscovered(id, j, p.address.hostAddress ?: continue)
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

    private fun discoveryTx() {
        while (true) {
            try {
                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    while (true) {
                        val j = Proto.obj("app" to "velox", "v" to 1, "id" to myId, "name" to myName,
                            "plat" to "android", "port" to Proto.PORT, "paths" to myPaths())
                        val b = j.toString().toByteArray()
                        for (addr in broadcastAddrs()) {
                            try { ds.send(DatagramPacket(b, b.size, addr, Proto.DISCOVERY_PORT)) } catch (_: Exception) {}
                        }
                        Thread.sleep(2000)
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
        val r = Proto.routeOf(ip)
        p.addrs[r] = ip
        p.seen[r] = now()
        p.lastSeen = now()
        if (!wasOnline || peers.value.none { it.id == id }) publish()
        if (shouldDial(p)) p.ip?.let { dial(p, it) }
    }

    fun dial(p: Peer, ip: String) {
        p.dialing = true
        thread(isDaemon = true) {
            try {
                val f = if (ip == p.routeIp) p.factory() else SocketFactory.getDefault()
                val c = Proto.connect(ip, Proto.KIND_CONTROL, null, f)
                val cc = ControlConn(c, outgoing = true)
                cc.send(hello())
                p.dialing = false
                cc.loop()
            } catch (e: Exception) {
                p.dialing = false
            }
        }
    }

    /** Delivers one message on a short-lived connection (used during the route race). */
    fun oneShot(ip: String, j: JSONObject, factory: SocketFactory = SocketFactory.getDefault()): Boolean = try {
        val c = Proto.connect(ip, Proto.KIND_CONTROL, null, factory, 4000)
        Proto.writeFrame(c.out, hello(true))
        Proto.writeFrame(c.out, j)
        c.socket.soTimeout = 3000
        try { Proto.readFrame(c.inp) } catch (_: Exception) {}
        c.close(); true
    } catch (e: Exception) { false }

    fun send(p: Peer, j: JSONObject): Boolean = p.control?.send(j) ?: false

    /** Waits up to [ms] for a live control connection. */
    fun awaitControl(p: Peer, ms: Long): Boolean {
        val end = now() + ms
        while (now() < end) {
            if (p.control != null) return true
            p.ip?.let { if (shouldDial(p) || (p.control == null && !p.dialing && now() - p.lostAt > 2000)) dial(p, it) }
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

    // ---------------- control dispatch ----------------
    fun onControl(cc: ControlConn, j: JSONObject) {
        val t = j.optString("t")
        if (t == "hello") {
            val p = peerFor(j.getString("id"))
            p.name = j.optString("name", p.name)
            p.plat = j.optString("plat", p.plat)
            cc.peer = p
            if (!j.optBoolean("once")) {
                val old = p.control
                // Both sides may dial at once. Keep the link dialed by the lower id, unless the new one is a
                // switched route (hotspot / Wi-Fi Direct), which always wins.
                val newByLower = if (cc.outgoing) myId < p.id else p.id < myId
                val oldByLower = old != null && (if (old.outgoing) myId < p.id else p.id < myId)
                val newSwitched = Proto.routeOf(cc.remoteIp) != "router"
                if (old != null && old !== cc && !old.isClosed && oldByLower && !newByLower && !newSwitched &&
                    Proto.routeOf(old.remoteIp) == Proto.routeOf(cc.remoteIp)) {
                    cc.close(); return
                }
                p.control = cc
                if (old != null && old !== cc) old.close()
                cc.remoteIp?.let { p.addrs[Proto.routeOf(it)] = it }
                p.lastSeen = now()
                publish()
                History.changed(p)
                // Now connected: send waiting messages and offer to continue interrupted transfers.
                thread(isDaemon = true) { Thread.sleep(500); flushTexts(p); Resume.offerAll(p); Sender.onReconnect(p); Receiver.onReconnect(p) }
            }
            return
        }
        val p = cc.peer ?: return
        p.lastSeen = now()
        val xfer = j.optString("xfer")
        when (t) {
            "ka" -> {}
            "ping" -> cc.send(Proto.obj("t" to "pong", "n" to j.optInt("n"), "ts" to j.optLong("ts")))
            "pong" -> pings[j.optInt("n")]?.complete((System.nanoTime() - j.optLong("ts")) / 1000)
            "msg" -> p.add(TextEvent(false, j.optString("text")))
            "offer" -> Receiver.onOffer(p, cc, j)
            "accept", "wait", "reject", "already" -> pending[xfer]?.complete(j)
            "done" -> pending["done:$xfer"]?.complete(j)
            "progress" -> Sender.onProgress(j)
            "pause" -> { val on = j.optBoolean("on"); Sender.setPaused(p, xfer, on); Receiver.setPaused(xfer, on) }
            "cancel" -> {
                Receiver.cancel(xfer, notify = false)
                Sender.cancelRemote(xfer, p.name)
            }
            "linkinfo_req" -> cc.send(Proto.obj("t" to "linkinfo", "wifi" to Platform.linkInfo()))
            "linkinfo" -> pending["linkinfo:" + p.id]?.complete(j)
            "p2p_create" -> thread(isDaemon = true) {
                if (PhoneSwitch.refuse(p)) send(p, Proto.obj("t" to "p2p_failed", "reason" to "busy with another setup"))
                else Routes.hostP2p(p)
            }
            "race_share" -> PhoneSwitch.onRaceShare(p, j)
            "p2p_ready", "p2p_failed" -> { if (j.optString("t") == "p2p_ready") Proto.learn(j.optString("ip"), "direct"); pending["p2p:" + p.id]?.complete(j) }
            // The other phone joined our group: send to it over Wi-Fi Direct too (both ways).
            "p2p_joined" -> if (j.optBoolean("swap")) pending["p2pjoin:" + p.id]?.complete(j)
                else if (j.optString("ip").isNotEmpty()) { Proto.learn(j.optString("ip"), "direct"); p.routeIp = j.optString("ip"); p.activeRoute = "direct"; p.add(InfoEvent("Now on Wi-Fi Direct (both ways)")); publish() }
            "p2p_join" -> thread(isDaemon = true) { PhoneSwitch.onJoinRequest(p, j) }
            "resume_offer" -> Resume.onOffer(p, j)
            "resume_info" -> Resume.onInfo(p, j)
            "resume_answer" -> Resume.onAnswer(p, j)
            "p2p_end" -> thread(isDaemon = true) {
                if (Routes.joinedP2p) PhoneSwitch.deactivate(p, say = false) else Routes.removeP2p()
                if (Proto.routeOf(p.routeIp) == "direct") p.routeIp = null
                if (p.activeRoute == "direct") p.activeRoute = null
            }
            // Phone hotspot between two phones
            "lohs_create" -> thread(isDaemon = true) {
                if (PhoneSwitch.refuse(p)) send(p, Proto.obj("t" to "lohs_failed", "reason" to "busy with another setup"))
                else PhoneHotspot.host(j.optString("kind", "lohs")) { Core.send(p, it) }
            }
            "lohs_ready", "lohs_failed" -> pending["lohs:" + p.id]?.complete(j)
            "lohs_join" -> thread(isDaemon = true) { PhoneHotspot.onJoinRequest(p, j) }
            "lohs_joined" -> PhoneHotspot.onJoined(p, j)
            "lohs_end" -> thread(isDaemon = true) { PhoneHotspot.onEnd(p); publish() }
            "hotspot_join" -> thread(isDaemon = true) { Routes.joinHotspotAndTest(p, j) }
            "race_progress" -> SpeedState.line(j.optString("text"))
            "race_result" -> SpeedState.onRaceResult(p, j)
            "race_start" -> cc.send(Proto.obj("t" to "race_progress", "text" to "The route race runs from the Windows app."))
            // Auto-switch (the Windows app decides and sets the route up)
            "route_join" -> thread(isDaemon = true) { RouteSwitch.join(p, j) }
            "route_active" -> RouteSwitch.onActive(p, j)
            "route_none" -> pending["route:" + p.id]?.complete(j)
            "route_down" -> RouteSwitch.down(p)
            "test_progress" -> SpeedState.line(j.optString("text"))
        }
    }

    /** Sends a message, or keeps it (with a clock) until the device is connected. Never lost. */
    fun sendText(p: Peer, text: String) {
        val e = TextEvent(true, text)
        if (!send(p, Proto.obj("t" to "msg", "id" to UUID.randomUUID().toString(), "text" to text))) {
            e.pending = true
            if (p.control == null && p.btNearby) kotlin.concurrent.thread(isDaemon = true) { Sender.autoConnect(p) }
        }
        p.add(e)
    }

    fun flushTexts(p: Peer) {
        for (e in p.events.value) if (e is TextEvent && e.mine && e.pending) {
            if (send(p, Proto.obj("t" to "msg", "id" to UUID.randomUUID().toString(), "text" to e.text))) e.pending = false else break
        }
        History.changed(p); tick.value = now()
    }

    /** Takes an item out of the chat (the files it points at are not touched). */
    fun remove(p: Peer, e: Event) {
        synchronized(p) { p.events.value = p.events.value.filter { it !== e } }
        History.changed(p)
    }

    /** A 2 s check that the other side answers on its current address. */
    fun reachable(p: Peer): Boolean {
        val ip = p.ip ?: return false
        return try { p.factory().createSocket().use { it.connect(InetSocketAddress(ip, Proto.PORT), 2000); true } } catch (_: Exception) { false }
    }
}
