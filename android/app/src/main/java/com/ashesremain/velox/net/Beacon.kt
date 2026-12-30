package com.ashesremain.velox.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Bluetooth beacon. Every Velox device advertises a small packet (name, routes, Wi-Fi name) and scans for
 * others, so devices show up even on different Wi-Fi networks or none. A small GATT service lets one device
 * ask the other to set up a direct Wi-Fi link (PC hotspot or Wi-Fi Direct) and read its name/password.
 *
 * Packet (manufacturer data, company 0xFFFF): 'V' 'X' ver plat routes id[4] name(UTF-8, ≤14 bytes)
 * Scan response (company 0xFFFE): 'V' 'W' ssid(UTF-8, ≤22 bytes)
 * routes bits: 1 on a router Wi-Fi · 2 can host Wi-Fi Direct · 4 can host a hotspot · 8 hotspot on
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
object Beacon {
    private const val TAG = "VeloxBeacon"
    const val COMPANY = 0xFFFF
    const val COMPANY_WIFI = 0xFFFE
    val SERVICE: UUID = UUID.fromString("7e1a0001-5643-4f58-9a1e-56454c4f5801")
    val CTRL: UUID = UUID.fromString("7e1a0002-5643-4f58-9a1e-56454c4f5801")
    /**
     * v0.2.4: every talk is locked. A write is [PART][more][piece]; the pieces together are one of:
     *   KEY1 + promise(32)                          the caller promises its keys without showing them
     *   KEY2 + device key(64) throwaway(64) number(16) signature     …and shows them, after it has seen the other side's
     *   BOX  + locked JSON                          a request ("n" counts up, so nothing can be played back)
     * Reading gives the answer: ME + the same four things, BOX + locked JSON, or plain JSON for "who are you".
     */
    const val PART: Byte = 0x10
    private const val KEY1: Byte = 1
    private const val KEY2: Byte = 2
    private const val BOX: Byte = 3
    private const val ME = 0x91.toByte()
    private const val BOXED = 0x92.toByte()

    class Seen(val at: Long, val address: String, val plat: String, val routes: Int, val prefix: String, val name: String, val ssid: String, val ver: Int = 2)

    /** Placeholder peer id -> real peer id, after a Bluetooth connect, so the open chat can follow. */
    val redirect = MutableStateFlow<Pair<String, String>?>(null)
    val status = MutableStateFlow("Bluetooth: starting…")

    // ---------------- looking and being seen: two things, one line (v0.2.5.3) ----------------
    private enum class St { OFF, STARTING, AGAIN, ON, DENIED, CANT }
    private class Half(val what: String) {
        @Volatile var st = St.OFF; @Volatile var at = 0L; @Volatile var fails = 0; @Volatile var next = 0L
        /** After a failure: again in 1, 3 and then every 10 s. */
        fun failed(code: Int) { fails++; next = now() + pause(fails); st = St.AGAIN; Dbg.log("bt", "$what: failed (code $code), again in ${pause(fails) / 1000} s"); say(); poke() }
        fun set(s: St) { if (st != s) { st = s; at = now(); if (s == St.ON) { if (fails > 0) Dbg.log("bt", "$what: works again"); fails = 0 }; say() } }
    }
    fun pause(fails: Int) = when { fails <= 1 -> 1_000L; fails == 2 -> 3_000L; else -> 10_000L }
    private val scan = Half("looking for devices")
    private val adv = Half("being visible")
    /** When the search was started, the last 30 s: from the fifth on Android silently blocks an app. */
    private val starts = ArrayDeque<Long>()
    private fun mayStart(): Boolean { while (starts.isNotEmpty() && now() - starts.first() > 31_000) starts.removeFirst(); return starts.size < 4 }

    private fun say() {
        status.value = when {
            scan.st == St.DENIED || adv.st == St.DENIED -> "Bluetooth: Velox needs the \"Nearby devices\" permission"
            scan.st == St.OFF -> "Bluetooth is off"
            scan.st == St.AGAIN || adv.st == St.AGAIN -> "Bluetooth: trying again…"
            scan.st == St.STARTING || adv.st == St.STARTING || adv.st == St.OFF -> "Bluetooth: starting…"
            adv.st == St.CANT -> "Bluetooth: on (this device finds others, but they can't find it)"
            else -> "Bluetooth: on"
        }
    }

    private val bell = Object()
    /** The keeper looks now, not at its next round. */
    fun poke() = synchronized(bell) { bell.notifyAll() }
    /** Android says Bluetooth was switched: known at once, not at the next look (v0.2.5.3). */
    fun switched(on: Boolean) { if (!::ctx.isInitialized) return; if (on) { scan.fails = 0; scan.next = 0; adv.fails = 0; adv.next = 0; if (scan.st == St.OFF) scan.set(St.STARTING) }; poke() }

    /** The home screen is what's looked at right now, since when (0: it isn't). */
    @Volatile private var homeAt = 0L
    @Volatile private var heardAt = 0L
    @Volatile private var freshAt = 0L
    @Volatile private var mode = -1
    private const val STRONG_MS = 120_000L
    /** How hard to look. The strongest only on the home screen, for two minutes, and never beside a file or a test: they share the antenna. */
    fun modeFor(low: Boolean, homeMs: Long, busy: Boolean) = if (low) ScanSettings.SCAN_MODE_LOW_POWER else if (homeMs in 0 until STRONG_MS && !busy) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_BALANCED

    /** A talk over Bluetooth that worked is a sign of life like a signal: while it's open a phone sends none (v0.2.5.3). */
    private fun alive(p: Peer) { heardAt = now(); p.bt?.let { b -> p.bt = Seen(now(), b.address, b.plat, b.routes, b.prefix, b.name, b.ssid, b.ver) } }

    private lateinit var ctx: Context
    private var adapter: BluetoothAdapter? = null
    private var gattServer: BluetoothGattServer? = null
    private var lastPayload: String = ""
    private val ssidByAddr = ConcurrentHashMap<String, String>()
    private val prepared = ConcurrentHashMap<String, java.io.ByteArrayOutputStream>()
    /** Addresses advertising the Velox GATT service (a PC's connectable advert), with the id prefix if it carries one. */
    private val svcAddrs = ConcurrentHashMap<String, Pair<Long, String>>()
    /** Quiet mode (v0.2.0): scans and adverts in low power. */
    @Volatile private var low = false

    /** Quiet mode on or off: the scan and the advert restart in the new mode on the next tick. */
    @android.annotation.SuppressLint("MissingPermission")
    fun running() = scan.st == St.ON || scan.st == St.STARTING

    @android.annotation.SuppressLint("MissingPermission")
    fun lowPower(on: Boolean) {
        if (low == on) return
        low = on; lastPayload = ""
        poke()
    }

    fun start(c: Context) {
        ctx = c.applicationContext
        thread(name = "velox-beacon", isDaemon = true) {
            while (true) {
                try { tick() } catch (e: Exception) { Dbg.log("bt", "beacon: $e") }
                val t = now(); val soon = listOf(scan, adv).filter { it.st == St.AGAIN || it.st == St.STARTING }.minOfOrNull { if (it.st == St.AGAIN) it.next - t else 1_000L } ?: 10_000L
                synchronized(bell) { bell.wait(minOf(if (homeAt > 0) 3_000L else 10_000L, soon).coerceAtLeast(200)) }
            }
        }
    }

    private fun tick() {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val a = bm?.adapter
        if (a == null) { status.value = "This device has no Bluetooth"; return }
        if (!a.isEnabled) {
            if (scan.st != St.OFF || adv.st != St.OFF) shut()
            say(); return
        }
        adapter = a
        val home = Alerts.foreground && Alerts.openChat == null
        homeAt = if (!home) 0L else if (homeAt == 0L) now() else homeAt
        startGatt(bm)
        look(a)
        advertise(a)
        // No failure came back for a second: it runs.
        if (scan.st == St.STARTING && scan.at > 0 && now() - scan.at > 900 && mode >= 0) scan.set(St.ON)
    }

    /** Bluetooth went off: everything is closed properly, or Android goes on with an old search Velox knows nothing about (seen 27 Dec: "code 1" every 10 s, for good). */
    private fun shut() {
        stopLooking(); try { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advCallback) } catch (_: Exception) {}
        try { gattServer?.close() } catch (_: Exception) {}
        gattServer = null; lastPayload = ""; mode = -1; scan.set(St.OFF); adv.set(St.OFF)
    }
    private fun stopLooking() { try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {} }

    private fun look(a: BluetoothAdapter) {
        val t = now(); val busy = Core.activeBulk.get() > 0 || SpeedState.testingWith() != null || Budget.anyActive()
        val want = modeFor(low, if (homeAt == 0L) -1 else t - homeAt, busy)
        val due = scan.st == St.OFF || mode < 0 || (scan.st == St.AGAIN || scan.st == St.DENIED) && t >= scan.next
        // The watchman: nothing at all for 20 s, though somebody was there a moment ago.
        val deaf = scan.st == St.ON && homeAt > 0 && t - homeAt > 20_000 && !busy && heardAt > 0 && t - heardAt in 20_000..300_000 && t - freshAt > 30_000
        // Another mode only when that leaves room for a repair.
        val change = scan.st == St.ON && want != mode && starts.size < 3
        if (!due && !deaf && !change || !mayStart()) return
        if (deaf) { freshAt = t; Dbg.log("bt", "Bluetooth heard nothing for ${(t - heardAt) / 1000} s: search started afresh") }
        stopLooking()
        if (scan.st != St.ON) scan.set(St.STARTING)
        scan.at = now()
        if (startScan(a, want)) { mode = want; starts.addLast(now()) }
    }

    // ---------------- advertising ----------------
    private fun idBytes(): ByteArray {
        val hex = Core.myId.replace("-", "").take(8)
        return ByteArray(4) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun myRoutes(): Int {
        var r = 2 // phones can host Wi-Fi Direct
        if (Core.myPaths().toString().contains("router") && wifiSsid().isNotEmpty()) r = r or 1
        return r
    }

    fun wifiSsid(): String = try {
        val wm = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val s = wm.connectionInfo?.ssid ?: ""
        if (s == "<unknown ssid>" || s.isBlank()) "" else s.trim('"')
    } catch (_: Exception) { "" }

    private fun utf8(s: String, max: Int): ByteArray {
        var b = s.toByteArray(Charsets.UTF_8)
        var t = s
        while (b.size > max && t.isNotEmpty()) { t = t.dropLast(1); b = t.toByteArray(Charsets.UTF_8) }
        return b
    }

    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) { adv.set(St.ON) }
        override fun onStartFailure(errorCode: Int) {
            if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) { adv.set(St.ON); return }
            lastPayload = ""; adv.failed(errorCode)
        }
    }

    private fun advertise(a: BluetoothAdapter) {
        val out = a.bluetoothLeAdvertiser ?: run { adv.set(St.CANT); return }
        if (adv.st == St.AGAIN && now() < adv.next) return
        val name = utf8(Core.myName, 14)
        val routes = myRoutes()
        val ssid = utf8(wifiSsid(), 22)
        val key = "${Core.myName}|$routes|${wifiSsid()}|$low"
        if (key == lastPayload) return
        try { out.stopAdvertising(advCallback) } catch (_: Exception) {}
        val main = byteArrayOf(0x56, 0x58, 2, 1, routes.toByte()) + idBytes() + name
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).addManufacturerData(COMPANY, main).build()
        val resp = AdvertiseData.Builder().setIncludeDeviceName(false)
            .addManufacturerData(COMPANY_WIFI, byteArrayOf(0x56, 0x57) + ssid).build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(if (low) AdvertiseSettings.ADVERTISE_MODE_LOW_POWER else AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(if (low) AdvertiseSettings.ADVERTISE_TX_POWER_LOW else AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true).build()
        try {
            if (adv.st == St.OFF) adv.set(St.STARTING)
            out.startAdvertising(settings, data, resp, advCallback)
            lastPayload = key
        } catch (e: SecurityException) { adv.set(St.DENIED) }
    }

    // ---------------- scanning ----------------
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { handle(it) } }
        // Code 1, "already started": an old search still runs. It's stopped, and a clean one started.
        override fun onScanFailed(errorCode: Int) { stopLooking(); scan.failed(errorCode) }
    }

    /** True if scanning started (false: retry on the next tick, e.g. after the permission is granted). */
    private fun startScan(a: BluetoothAdapter, how: Int): Boolean {
        val sc = a.bluetoothLeScanner ?: return false
        val f = ScanFilter.Builder().setManufacturerData(COMPANY, byteArrayOf(0x56, 0x58), byteArrayOf(-1, -1)).build()
        val f2 = ScanFilter.Builder().setServiceUuid(android.os.ParcelUuid(SERVICE)).build()
        val st = ScanSettings.Builder().setScanMode(how).build()
        return try { sc.startScan(listOf(f, f2), st, scanCb); true }
        catch (e: SecurityException) { scan.next = now() + 3_000; scan.set(St.DENIED); false }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun handle(r: ScanResult) {
        val rec = r.scanRecord ?: return
        r.device?.address?.let { a ->
            if (rec.serviceUuids?.any { it.uuid == SERVICE } == true || rec.getServiceData(android.os.ParcelUuid(SERVICE)) != null) {
                val sd = rec.getServiceData(android.os.ParcelUuid(SERVICE))
                val pre = if (sd != null && sd.size >= 6 && sd[0] == 0x56.toByte() && sd[1] == 0x58.toByte()) hex(sd.copyOfRange(2, 6)) else ""
                svcAddrs[a] = now() to pre
            }
        }
        val m = rec.getManufacturerSpecificData(COMPANY) ?: return
        if (m.size < 9 || m[0] != 0x56.toByte() || m[1] != 0x58.toByte()) return
        val addr = r.device?.address ?: return
        val plat = if (m[3].toInt() == 2) "windows" else "android"
        val routes = m[4].toInt() and 0xFF
        val prefix = hex(m.copyOfRange(5, 9))
        if (Core.myId.replace("-", "").startsWith(prefix)) return
        val name = String(m, 9, m.size - 9, Charsets.UTF_8)
        rec.getManufacturerSpecificData(COMPANY_WIFI)?.let { w ->
            if (w.size >= 2 && w[0] == 0x56.toByte() && w[1] == 0x57.toByte()) ssidByAddr[addr] = String(w, 2, w.size - 2, Charsets.UTF_8)
        }
        val seen = Seen(now(), addr, plat, routes, prefix, name, ssidByAddr[addr] ?: "", m[2].toInt())
        val p = Core.peers.value.firstOrNull { it.id.replace("-", "").startsWith(prefix) && !it.id.startsWith("bt-") }
            ?: Core.peerFor("bt-$prefix").also { if (it.name == "Unknown") { it.name = name; it.plat = plat } }
        val was = p.btShown; val t = now()
        if (freshAt > heardAt) Dbg.log("bt", "heard $name ${SpeedState.fmt((t - freshAt) / 1000.0)} s after the fresh start")
        heardAt = t
        p.bt = seen
        if (p.id.startsWith("bt-")) { p.name = name; p.plat = plat }
        if (!was) Core.publish()
    }

    fun describe(p: Peer): String {
        val b = p.bt ?: return ""
        val parts = mutableListOf<String>()
        parts += if (b.ssid.isNotEmpty()) "on Wi-Fi ${b.ssid}" else if (b.routes and 1 != 0) "on a Wi-Fi network" else "no Wi-Fi network"
        if (b.routes and 8 != 0) parts += "hotspot on"
        return parts.joinToString(" · ")
    }

    // ---------------- GATT server (another device asks this phone) ----------------
    private fun peerByPrefix(prefix: String): Peer =
        Core.peers.value.firstOrNull { it.id.replace("-", "").startsWith(prefix) && !it.id.startsWith("bt-") } ?: Core.peerFor("bt-$prefix")

    /** One caller, from its promise to its last request. */
    private class Session {
        val m = Meeting()
        var promise = ByteArray(0)
        val buf = java.io.ByteArrayOutputStream()
        var met: Crypto.Met? = null; var pub = ByteArray(0)
        var id = ""; var open = false; var n = 0
        /** What a read gives; made once, so a long read in pieces stays one answer. */
        @Volatile var out: ByteArray? = null
        val texts = HashMap<String, Array<String?>>()
        fun answer(j: JSONObject) { val k = met?.key ?: return; out = byteArrayOf(BOXED) + Crypto.seal(k, j.toString().toByteArray(), "answer") }
    }
    private val sessions = ConcurrentHashMap<String, Session>()
    /** One after the other, in the order they came. */
    private val work = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "velox-bt").apply { isDaemon = true } }

    private fun onRequest(device: BluetoothDevice, value: ByteArray) {
        if (value.isEmpty()) return
        val key = device.address
        if (value[0] != PART) {
            // An older Velox: its talk isn't locked, so it gets no password any more.
            val old = Session(); old.out = Proto.obj("t" to "p2p_failed", "error" to "update Velox on this device to 0.2.4 or newer: older ones can't lock what goes over Bluetooth",
                "reason" to "update Velox on this device to 0.2.4 or newer").toString().toByteArray()
            sessions[key] = old; Dbg.log("bt", "an older Velox asked over Bluetooth: told to update"); return
        }
        if (value.size < 2) return
        val fresh = value.size == 35 && value[2] == KEY1 && (sessions[key]?.buf?.size() ?: 0) == 0
        val s = if (fresh) Session().also { sessions[key] = it } else sessions[key] ?: return
        s.buf.write(value, 2, value.size - 2)
        if (value[1] != 0.toByte()) { if (s.buf.size() > 16_000) sessions.remove(key); return }
        val d = s.buf.toByteArray(); s.buf.reset()
        work.execute { try { onPiece(key, s, d) } catch (e: Throwable) { Dbg.log("bt", e.toString()) } }
    }

    private fun onPiece(key: String, s: Session, d: ByteArray) {
        when (d[0]) {
            KEY1 -> {
                s.promise = d.copyOfRange(1, 33)
                val me = s.m.side
                s.out = byteArrayOf(ME) + me.pub + me.eph + me.nonce + Keys.sign(Crypto.signed(me, s.promise))
            }
            KEY2 -> {
                if (d.size < 146 || s.promise.size != 32) { sessions.remove(key); return }
                val them = Crypto.Side(d.copyOfRange(1, 65), d.copyOfRange(65, 129), d.copyOfRange(129, 145))
                if (!them.commit.contentEquals(s.promise) || !Crypto.verify(them.pub, Crypto.signed(them, s.m.side.commit), d.copyOfRange(145, d.size))) {
                    Dbg.log("bt", "somebody couldn't prove who it is: ignored"); sessions.remove(key); return
                }
                s.pub = them.pub; s.met = Crypto.meet(s.m.side, s.m.eph, them)
                s.answer(JSONObject().put("s", "ready"))
            }
            BOX -> {
                val met = s.met ?: return
                val j = JSONObject(String(Crypto.open(met.key, d.copyOfRange(1, d.size), "ask") ?: return))
                if (j.optInt("n") <= s.n) return
                s.n = j.optInt("n"); onAsk(s, j)
            }
        }
    }

    /** A locked request from a device that proved its key. */
    private fun onAsk(s: Session, j: JSONObject) {
        val op = j.optString("op")
        if (op == "hi") {
            s.id = j.optString("id"); if (s.id.isEmpty() || s.id == Core.myId) return
            if (j.optBoolean("forgot")) Trust.dropped(s.id)
            val a = Trust.overBluetooth(s.id, j.optString("name"), j.optString("plat"), s.pub, s.met!!.code) { x -> s.open = x == "open"; s.answer(JSONObject().put("s", x)) }
            s.open = a == "open"; s.answer(JSONObject().put("s", a)); Core.publish()
            return
        }
        if (!s.open) { s.answer(JSONObject().put("s", "no")); return }
        val p = Core.peerFor(s.id); Dbg.with(p); alive(p)
        when (op) {
            // The PC started its hotspot and sent its name and password: just join it.
            "join" -> { s.answer(JSONObject().put("s", "ok")); thread(isDaemon = true) { joinPcHotspot(p, j.optString("ssid"), j.optString("pass"), "192.168.137.1", "", "") } }
            "direct" -> {
                s.answer(JSONObject().put("wait", true))
                thread(isDaemon = true) { Routes.hostP2p(wpa2 = j.optBoolean("wpa2")) { a -> if (a.optString("t") == "p2p_ready") { a.put("id", Core.myId); a.put("name", Core.myName) }; s.answer(a) } }
            }
            "end" -> thread(isDaemon = true) { Routes.removeP2p() }
            // The answer to a question asked over Wi-Fi, from a phone that lost its Wi-Fi with its hotspot on (v0.2.5.4).
            "tell" -> { val a = j.optJSONObject("j"); if (a != null) { Dbg.log("bt", "${p.name} says over Bluetooth: ${a.optString("t")}"); when (a.optString("t")) {
                "lohs_ready", "lohs_failed" -> Core.pending["lohs:" + p.id]?.complete(a)
                "lohs_up" -> Routes.hostSaid(a.optString("ssid"), a.optBoolean("ok", true))
                "lohs_joined" -> PhoneHotspot.onJoined(p, a)
                "join_look" -> { Routes.lookedAt = now(); Budget.hold() }
                "join_wait" -> Routes.onRemoteJoin(p, a.optString("ssid"), a.optBoolean("on"), a.optBoolean("hb"), a.optString("wid"), a.optLong("ms"))
            } }; s.answer(JSONObject().put("told", true)) }
            // It hears this phone but can't reach it: this phone calls instead.
            "call" -> { val ip = j.optString("ip"); if (ip.isNotEmpty() && p.control == null) { Dbg.log("bt", "${p.name} can't reach this phone over the router: calling it at $ip"); p.dialFails = 0; Core.dial(p, ip) { w -> s.answer(JSONObject().put("called", w.ifEmpty { "ok" })) } } }
            // A message, in pieces.
            "msg" -> {
                val id = j.optString("id"); val of = j.optInt("of"); if (of !in 1..2000) return
                val a = s.texts.getOrPut(id) { arrayOfNulls(of) }; val i = j.optInt("i"); if (i in a.indices) a[i] = j.optString("text")
                if (a.all { it != null }) {
                    s.texts.remove(id)
                    if (p.events.value.none { it is TextEvent && it.id == id }) { p.add(TextEvent(false, a.joinToString(""), id = id)); Dbg.log("bt", "a message from ${p.name} came over Bluetooth") }
                    s.answer(JSONObject().put("got", id))
                }
            }
        }
    }

    private fun startGatt(bm: BluetoothManager) {
        if (gattServer != null) return
        val cb = object : BluetoothGattServerCallback() {
            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
            ) {
                if (responseNeeded) try { gattServer?.sendResponse(device, requestId, 0, offset, value) } catch (_: Exception) {}
                if (value == null) return
                if (preparedWrite) {
                    // A long write arrives in pieces; it's applied in onExecuteWrite.
                    prepared.getOrPut(device.address) { java.io.ByteArrayOutputStream() }.write(value)
                    return
                }
                onRequest(device, value)
            }

            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) { prepared.remove(device.address); sessions.remove(device.address) }
            }

            override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
                try { gattServer?.sendResponse(device, requestId, 0, 0, null) } catch (_: Exception) {}
                val buf = prepared.remove(device.address) ?: return
                if (execute) onRequest(device, buf.toByteArray())
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
            ) {
                val all = sessions[device.address]?.out
                    ?: JSONObject().put("id", Core.myId).put("name", Core.myName).put("v", 2).toString().toByteArray()
                val part = if (offset < all.size) all.copyOfRange(offset, all.size) else ByteArray(0)
                try { gattServer?.sendResponse(device, requestId, 0, offset, part) } catch (_: Exception) {}
            }
        }
        try {
            val srv = bm.openGattServer(ctx, cb) ?: return
            val svc = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            svc.addCharacteristic(BluetoothGattCharacteristic(CTRL,
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE))
            srv.addService(svc)
            gattServer = srv
        } catch (e: SecurityException) { scan.next = now() + 3_000; scan.set(St.DENIED) }
    }

    // ---------------- GATT client ----------------
    private class Client(val dev: BluetoothDevice) : BluetoothGattCallback() {
        var gatt: BluetoothGatt? = null
        var ready = CompletableFuture<Boolean>()
        var op = CompletableFuture<ByteArray?>()
        @Volatile var mtu = 23
        /** 2: it locks its talk (v0.2.4). */
        @Volatile var v = 2
        @Volatile var who = ""

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) { if (!g.requestMtu(247)) g.discoverServices() }
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready.completeExceptionally(IllegalStateException("Bluetooth link closed (status $status)"))
                op.completeExceptionally(IllegalStateException("Bluetooth link closed"))
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { if (status == BluetoothGatt.GATT_SUCCESS) this.mtu = mtu; g.discoverServices() }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g.getService(SERVICE)?.getCharacteristic(CTRL) != null) ready.complete(true)
            else ready.completeExceptionally(IllegalStateException("Velox service not found on that device"))
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { op.complete(null) }
        @Deprecated("old API")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { op.complete(c.value) }
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) { op.complete(value) }

        fun ch() = gatt!!.getService(SERVICE).getCharacteristic(CTRL)
        fun write(b: ByteArray) {
            op = CompletableFuture()
            val c = ch()
            if (Build.VERSION.SDK_INT >= 33) gatt!!.writeCharacteristic(c, b, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            else { c.value = b; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; gatt!!.writeCharacteristic(c) }
            op.get(10, TimeUnit.SECONDS)
        }
        fun read(): ByteArray {
            op = CompletableFuture()
            gatt!!.readCharacteristic(ch())
            return op.get(10, TimeUnit.SECONDS) ?: ByteArray(0)
        }
        /** Any length, in pieces that fit one packet each. */
        fun writeAll(b: ByteArray) {
            val size = (mtu - 5).coerceIn(18, 240); var i = 0
            while (i < b.size) { val n = minOf(size, b.size - i); write(byteArrayOf(PART, if (i + n < b.size) 1 else 0) + b.copyOfRange(i, i + n)); i += n }
        }
        fun close() { try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {} }
    }

    /**
     * Opens a GATT link to a device. A PC's beacon is not connectable, so for a PC the addresses advertising the
     * Velox service come first (the one carrying its id, then any seen in the last 30 s); each is checked by its id.
     */
    private fun open(p: Peer): Client {
        val b = p.bt ?: throw IllegalStateException("${p.name} isn't seen over Bluetooth right now")
        val a = adapter ?: throw IllegalStateException("Bluetooth is off")
        val cands = mutableListOf<String>()
        svcAddrs.filter { it.value.second == b.prefix }.keys.forEach { cands += it }
        if (b.plat == "android") cands += b.address
        svcAddrs.filter { now() - it.value.first < 30_000 && it.value.second.isEmpty() }.keys.forEach { cands += it }
        cands += b.address
        var last: Exception? = null
        for (addr in cands.distinct()) {
            val cl = Client(a.getRemoteDevice(addr))
            try {
                cl.gatt = cl.dev.connectGatt(ctx, false, cl, BluetoothDevice.TRANSPORT_LE)
                cl.ready.get(12, TimeUnit.SECONDS)
                // Check it's the right device: an idle read returns its id.
                val who = try { JSONObject(String(cl.read())).also { if (it.has("id")) cl.v = it.optInt("v", 1) ; cl.who = it.optString("id") }.optString("id").replace("-", "") } catch (_: Exception) { "" }
                if (who.isNotEmpty() && !who.startsWith(b.prefix)) { cl.close(); continue }
                return cl
            } catch (e: Exception) { last = e; cl.close() }
        }
        throw IllegalStateException(if (last is java.util.concurrent.TimeoutException) "no answer over Bluetooth (is Velox open on ${p.name}?)" else last?.message ?: "could not connect over Bluetooth")
    }

    /** A locked talk with another device over Bluetooth, once both know who the other is and it has accepted this phone. */
    class Talk internal constructor(private val cl: AutoCloseable, private val w: (ByteArray) -> Unit, private val r: () -> ByteArray, private val met: Crypto.Met, val p: Peer) : AutoCloseable {
        private var n = 0
        fun ask(j: JSONObject) { j.put("n", ++n); w(byteArrayOf(BOX) + Crypto.seal(met.key, j.toString().toByteArray(), "ask")) }
        fun answer(): JSONObject? { val b = r(); if (b.isNotEmpty()) alive(p); return if (b.isEmpty() || b[0] != BOXED) null else Crypto.open(met.key, b.copyOfRange(1, b.size), "answer")?.let { JSONObject(String(it)) } }
        override fun close() { try { cl.close() } catch (_: Exception) {} }
    }

    /**
     * One talk at a time (v0.2.5.3). Two at once run over the same Bluetooth connection, and the other side takes the second for
     * the first: both ended in "couldn't prove who it is", and the caller waited three minutes (seen on two virtual phones).
     */
    private val line = java.util.concurrent.Semaphore(1)
    private fun talk(p: Peer, what: String): Talk {
        if (!line.tryAcquire(if (what == "calling back") 1L else 45L, TimeUnit.SECONDS)) throw IllegalStateException("Bluetooth is busy with another talk")
        try { return talkNow(p, what) } catch (e: Throwable) { line.release(); throw e }
    }

    /** Calls [p] over Bluetooth, proves who this phone is, checks who it is there, and waits until it's accepted. */
    private fun talkNow(p: Peer, what: String): Talk {
        if (p.bt?.ver == 1) throw IllegalStateException("update Velox on ${p.name} to 0.2.4 or newer first: what goes over Bluetooth is locked now")
        val cl = open(p)
        try {
            if (cl.v < 2) throw IllegalStateException("update Velox on ${p.name} to 0.2.4 or newer first: what goes over Bluetooth is locked now")
            val m = Meeting(); val me = m.side
            cl.writeAll(byteArrayOf(KEY1) + me.commit)
            var b = ByteArray(0); val t0 = now()
            while (now() - t0 < 8_000) { b = cl.read(); if (b.size > 145 && b[0] == ME) break; Thread.sleep(80) }
            if (b.size <= 145 || b[0] != ME) throw IllegalStateException("${p.name} didn't answer over Bluetooth")
            val them = Crypto.Side(b.copyOfRange(1, 65), b.copyOfRange(65, 129), b.copyOfRange(129, 145))
            if (!Crypto.verify(them.pub, Crypto.signed(them, me.commit), b.copyOfRange(145, b.size))) throw IllegalStateException("${p.name} couldn't prove who it is")
            cl.writeAll(byteArrayOf(KEY2) + me.pub + me.eph + me.nonce + Keys.sign(Crypto.signed(me, them.commit)))
            val met = Crypto.meet(me, m.eph, them)
            val id = cl.who.ifEmpty { throw IllegalStateException("${p.name} didn't say who it is") }
            val owes = Trust.owes(id)
            Trust.calling(id, p.name, them.pub)?.let { throw IllegalStateException(it) }
            val real = Core.peerFor(id); real.name = p.name; real.plat = p.bt?.plat ?: p.plat; if (real !== p) real.bt = p.bt
            val free = java.util.concurrent.atomic.AtomicBoolean(false)
            val t = Talk({ cl.close(); if (free.compareAndSet(false, true)) line.release() }, { cl.writeAll(it) }, { cl.read() }, met, real)
            t.ask(JSONObject().put("op", "hi").put("id", Core.myId).put("name", Core.myName).put("plat", "android").put("what", what).also { if (owes) it.put("forgot", true) })
            val end = now() + 180_000; var said = false; var heard = now()
            while (now() < end && !Budget.stopped) {
                val a = t.answer(); if (a != null) heard = now()
                // It doesn't know this talk any more: a new one, not three minutes of asking.
                else if (now() - heard > 10_000) throw IllegalStateException("${p.name} lost the thread over Bluetooth")
                when (a?.optString("s")) {
                    "open" -> { Trust.paid(id); return t }
                    "no" -> throw IllegalStateException("${p.name} said not now")
                    "asked" -> { Budget.hold(); if (!said) { said = true; p.add(InfoEvent("Waiting for ${p.name} to accept · code ${met.code}", remote = true)) } }
                }
                Thread.sleep(if (said) 700 else 120)
            }
            throw IllegalStateException("${p.name} didn't accept in time")
        } catch (e: Throwable) { cl.close(); throw e }
    }

    /** Joins a PC hotspot (details from Bluetooth or a QR code) and connects to the PC over it. */
    fun joinPcHotspot(p: Peer, ssid: String, pass: String, ip: String, id: String, name: String): Boolean {
        try {
            val real = if (id.isNotEmpty()) Core.peerFor(id) else p
            if (name.isNotEmpty()) real.name = name
            real.plat = "windows"; if (real !== p && p.bt != null) real.bt = p.bt
            if (real !== p) redirect.value = p.id to real.id
            real.add(InfoEvent("Joining the PC hotspot $ssid… (approve the prompt if Android asks)"))
            val jn = Routes.joinWifi(ssid, pass)
            val ip = jn.gateway?.takeIf { it.startsWith("192.168.137.") } ?: ip
            RouteSwitch.adopt(real, jn, ip)
            val c = Proto.connect(ip, Proto.KIND_CONTROL, null, jn.factory)
            val cc = ControlConn(c, outgoing = true)
            cc.send(Core.hello(cc))
            thread(isDaemon = true) { cc.loop() }
            val ok = Core.awaitControl(real, 10_000)
            // The hello tells us the PC's real id: follow it if we only had a Bluetooth placeholder.
            val connected = Core.peers.value.firstOrNull { it.control === cc } ?: real
            if (connected !== p) redirect.value = p.id to connected.id
            connected.add(InfoEvent(if (ok) "Connected over the PC hotspot" else "Joined the hotspot, but the PC didn't answer"))
            Core.publish()
            return ok
        } catch (e: Exception) {
            p.add(InfoEvent("Could not join the PC hotspot: ${e.message ?: e}"))
            return false
        }
    }

    /**
     * Phone → PC with no shared router. [pref]: 0 = let the PC pick the best link, 1 = hotspot, 2 = Wi-Fi Direct.
     */
    fun connectToPc(p: Peer, pref: Int = 0) {
        p.add(InfoEvent(when (pref) { 1 -> "Asking ${p.name} over Bluetooth for its hotspot…"; 2 -> "Asking ${p.name} over Bluetooth for Wi-Fi Direct…"; else -> "Asking ${p.name} over Bluetooth to connect…" }))
        try {
            val j = talk(p, "a connection").use { t ->
                t.ask(JSONObject().put("op", "smart").put("pref", pref))
                var a = JSONObject(); val end = now() + 45_000
                while (now() < end) { a = t.answer() ?: JSONObject(); if (a.has("ssid") || a.has("do") || a.has("error")) break; Thread.sleep(500) }
                a
            }
            if (j.optString("do") == "direct") { p.add(InfoEvent("${p.name} is setting up Wi-Fi Direct now…")); return }
            if (j.has("error")) throw IllegalStateException(j.optString("error"))
            if (!j.has("ssid")) throw IllegalStateException("the PC did not start its hotspot in time")
            joinPcHotspot(p, j.getString("ssid"), j.getString("pass"), j.optString("ip", "192.168.137.1"), j.optString("id"), j.optString("name"))
        } catch (e: Exception) {
            p.add(InfoEvent("Bluetooth connect failed: ${e.message ?: e.toString()}"))
        }
    }

    /** Phone ↔ phone with no shared router: ask the other phone (over Bluetooth) to host a Wi-Fi Direct group. */
    fun askPhoneGroup(p: Peer): JSONObject = talk(p, "a connection").use { t ->
        t.ask(JSONObject().put("op", "direct"))
        val end = now() + 45_000
        while (now() < end) { t.answer()?.takeIf { it.has("t") }?.let { return it }; Thread.sleep(500) }
        throw IllegalStateException("${p.name} did not create a group in time")
    }

    /** About 1200 characters each, and never through the middle of an emoji. */
    private fun pieces(s: String): List<String> {
        val l = ArrayList<String>(); var i = 0
        while (i < s.length) { var n = minOf(1200, s.length - i); if (i + n < s.length && s[i + n - 1].isHighSurrogate()) n--; l += s.substring(i, i + n); i += n }
        return l.ifEmpty { listOf("") }
    }

    /** Waiting messages over Bluetooth, locked (v0.2.4): no link is made for a message. False: it didn't work. */
    fun sendMessages(p: Peer): Boolean {
        val all = p.events.value.filterIsInstance<TextEvent>().filter { it.mine && it.pending }; if (all.isEmpty()) return true
        return try {
            val t0 = now()
            talk(p, "a message").use { t ->
                for (e in all) {
                    val parts = pieces(e.text)
                    parts.forEachIndexed { i, s -> t.ask(JSONObject().put("op", "msg").put("id", e.id).put("i", i).put("of", parts.size).put("text", s)) }
                    val end = now() + 10_000; var got = false
                    while (now() < end && !got) { got = t.answer()?.optString("got") == e.id; if (!got) Thread.sleep(150) }
                    check(got) { "no word that it arrived" }
                    e.pending = false; Core.tick.value = now()
                }
            }
            History.changed(p); Dbg.log("bt", "${all.size} message${if (all.size == 1) "" else "s"} to ${p.name} over Bluetooth in ${SpeedState.fmt((now() - t0) / 1000.0)} s")
            true
        } catch (e: Exception) { Dbg.log("bt", "messages to ${p.name} over Bluetooth: ${e.message}"); false }
    }

    /** Says [a] over Bluetooth, locked, when Wi-Fi can't carry it. True: it arrived. */
    fun tell(p: Peer, a: JSONObject): Boolean = try {
        if (!p.btHeard) false else talk(p, "an answer").use { t ->
            t.ask(JSONObject().put("op", "tell").put("j", a))
            val end = now() + 8_000; var ok = false
            while (now() < end && !ok) { ok = t.answer()?.optBoolean("told") == true; if (!ok) Thread.sleep(150) }
            ok
        }
    } catch (e: Exception) { Dbg.log("bt", "telling ${p.name}: ${e.message}"); false }

    /** "I hear you, but I can't reach you: call me at [ip]." */
    fun askToCall(p: Peer, ip: String): String = try {
        talk(p, "calling back").use { t ->
            t.ask(JSONObject().put("op", "call").put("ip", ip))
            // It says what came of it (v0.2.5): its own Android may have refused.
            val end = now() + 6_000; var w = ""
            while (now() < end && w.isEmpty() && p.control == null) { w = t.answer()?.optString("called") ?: ""; if (w.isEmpty()) Thread.sleep(300) }
            if (w.isNotEmpty()) Dbg.log("bt", "${p.name} called: $w"); w
        }
    } catch (e: Exception) { Dbg.log("bt", "asking ${p.name} to call: ${e.message}"); "" }

    /** Tells the other phone (over Bluetooth) to close the group it made for us. */
    fun endPhoneGroup(p: Peer) { try { talk(p, "closing the link").use { it.ask(JSONObject().put("op", "end")) } } catch (_: Exception) {} }
}
