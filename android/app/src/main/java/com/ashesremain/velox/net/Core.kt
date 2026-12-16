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
class TextEvent(val mine: Boolean, val text: String, override val time: Long = now()) : Event()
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
    fun shown(): Long { val c = confirmed.get(); return if (c >= 0) c else done.get() }
    fun mbps(): Double {
        val end = if (finished) endMs else now()
        val ms = end - startMs
        return if (startMs == 0L || ms <= 0) 0.0 else shown() * 8.0 / ms / 1000.0
    }
}

class Peer(val id: String) {
    @Volatile var name = "Unknown"
    @Volatile var plat = "?"
    @Volatile var ip: String? = null
    @Volatile var lastSeen = 0L
    @Volatile var paths: List<String> = emptyList()
    @Volatile var control: ControlConn? = null
    @Volatile var offerOutstanding = false
    @Volatile var dialing = false
    val events = MutableStateFlow<List<Event>>(emptyList())
    val queue = java.util.concurrent.LinkedBlockingQueue<OutgoingJob>()
    @Volatile var worker: Thread? = null
    val online get() = control != null || now() - lastSeen < 8000
    fun add(e: Event) { synchronized(this) { events.value = events.value + e } }
}

class ControlConn(val c: Proto.Conn) {
    @Volatile var peer: Peer? = null
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    fun send(j: JSONObject): Boolean = try {
        synchronized(c.out) { Proto.writeFrame(c.out, j) }; true
    } catch (e: Exception) { close(); false }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        c.close()
        peer?.let { if (it.control === this) { it.control = null; Core.publish() } }
    }

    fun loop() {
        try { while (true) Core.onControl(this, Proto.readFrame(c.inp)) }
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
    private var mcLock: WifiManager.MulticastLock? = null

    fun start(context: Context) {
        if (started) return
        started = true
        ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences("velox", Context.MODE_PRIVATE)
        myId = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
        myName = prefs.getString("name", null) ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            mcLock = wm.createMulticastLock("velox").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        thread(name = "velox-server", isDaemon = true) { serverLoop() }
        thread(name = "velox-disc-rx", isDaemon = true) { discoveryRx() }
        thread(name = "velox-disc-tx", isDaemon = true) { discoveryTx() }
        thread(name = "velox-tick", isDaemon = true) {
            while (true) { Thread.sleep(300); tick.value = now() }
        }
    }

    fun setName(n: String) {
        myName = n
        ctx.getSharedPreferences("velox", Context.MODE_PRIVATE).edit().putString("name", n).apply()
    }

    fun publish() { peers.value = peerMap.values.sortedWith(compareBy({ !it.online }, { it.name })) }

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
                ss.receiveBufferSize = Proto.SOCK_BUF
                ss.bind(InetSocketAddress(Proto.PORT))
                while (true) {
                    val s = ss.accept()
                    thread(isDaemon = true) { handleIncoming(s) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "server: $e"); Thread.sleep(2000)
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
                    val cc = ControlConn(c)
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

    private fun discoveryTx() {
        while (true) {
            try {
                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    while (true) {
                        val paths = JSONArray().put("router")
                        val j = Proto.obj("app" to "velox", "v" to 1, "id" to myId, "name" to myName,
                            "plat" to "android", "port" to Proto.PORT, "paths" to paths)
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
        p.ip = ip
        p.lastSeen = now()
        val arr = j.optJSONArray("paths")
        p.paths = if (arr != null) List(arr.length()) { arr.getString(it) } else listOf("router")
        if (!wasOnline || peers.value.none { it.id == id }) publish()
        if (p.control == null && !p.dialing && myId < id) dial(p, ip)
    }

    fun dial(p: Peer, ip: String) {
        p.dialing = true
        thread(isDaemon = true) {
            try {
                val c = Proto.connect(ip, Proto.KIND_CONTROL)
                val cc = ControlConn(c)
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
            p.ip?.let { if (!p.dialing && myId < p.id) dial(p, it) }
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
                p.control = cc
                if (old != null && old !== cc) old.close()
                if (p.ip == null) p.ip = cc.c.socket.inetAddress.hostAddress
                p.lastSeen = now()
                publish()
            }
            return
        }
        val p = cc.peer ?: return
        p.lastSeen = now()
        when (t) {
            "ping" -> cc.send(Proto.obj("t" to "pong", "n" to j.optInt("n"), "ts" to j.optLong("ts")))
            "pong" -> pings[j.optInt("n")]?.complete((System.nanoTime() - j.optLong("ts")) / 1000)
            "msg" -> p.add(TextEvent(false, j.optString("text")))
            "offer" -> Receiver.onOffer(p, cc, j)
            "accept", "wait", "reject" -> pending[j.optString("xfer")]?.complete(j)
            "done" -> pending["done:" + j.optString("xfer")]?.complete(j)
            "progress" -> Sender.onProgress(j)
            "cancel" -> { Receiver.cancel(j.optString("xfer")); pending["done:" + j.optString("xfer")]?.complete(Proto.obj("ok" to false, "error" to "Cancelled by ${p.name}")) }
            "linkinfo_req" -> cc.send(Proto.obj("t" to "linkinfo", "wifi" to Platform.linkInfo()))
            "linkinfo" -> pending["linkinfo:" + p.id]?.complete(j)
            "p2p_create" -> Routes.hostP2p(p)
            "p2p_end" -> Routes.removeP2p()
            "hotspot_join" -> thread(isDaemon = true) { Routes.joinHotspotAndTest(p, j) }
            "race_progress" -> SpeedState.line(j.optString("text"))
            "race_result" -> SpeedState.onRaceResult(p, j)
            "race_start" -> cc.send(Proto.obj("t" to "race_progress", "text" to "The route race runs from the Windows app in v0.1."))
        }
    }

    fun sendText(p: Peer, text: String) {
        val ok = send(p, Proto.obj("t" to "msg", "id" to UUID.randomUUID().toString(), "text" to text))
        p.add(if (ok) TextEvent(true, text) else InfoEvent("Not delivered: ${p.name} is not connected"))
    }
}
