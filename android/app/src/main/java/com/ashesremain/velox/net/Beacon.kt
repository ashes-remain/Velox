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
    const val OP_HOTSPOT: Byte = 1   // "PC, start your hotspot for me"
    const val OP_DIRECT: Byte = 2    // "Phone, create a Wi-Fi Direct group for me"
    const val OP_JOIN_ME: Byte = 3   // PC → phone: "join my hotspot" (+ PC id[4]); the phone then does OP_HOTSPOT
    const val OP_JOIN_CREDS: Byte = 4 // PC → phone: "join this hotspot" + PC id[4] + ssid \0 password
    const val OP_SMART: Byte = 5     // phone → PC: "connect us" + phone id[4] + pref (0 best, 1 hotspot, 2 Wi-Fi Direct)
    const val OP_END: Byte = 7       // "close the Wi-Fi Direct group you made for me"

    class Seen(val at: Long, val address: String, val plat: String, val routes: Int, val prefix: String, val name: String, val ssid: String)

    /** Placeholder peer id -> real peer id, after a Bluetooth connect, so the open chat can follow. */
    val redirect = MutableStateFlow<Pair<String, String>?>(null)
    val status = MutableStateFlow("Bluetooth beacon: starting…")

    private lateinit var ctx: Context
    private var adapter: BluetoothAdapter? = null
    private var gattServer: BluetoothGattServer? = null
    private var lastPayload: String = ""
    private val ssidByAddr = ConcurrentHashMap<String, String>()
    private val responses = ConcurrentHashMap<String, ByteArray>()
    private val prepared = ConcurrentHashMap<String, java.io.ByteArrayOutputStream>()
    /** Addresses advertising the Velox GATT service (a PC's connectable advert), with the id prefix if it carries one. */
    private val svcAddrs = ConcurrentHashMap<String, Pair<Long, String>>()
    @Volatile private var running = false
    /** Quiet mode (v0.2.0): scans and adverts in low power. */
    @Volatile private var low = false

    /** Quiet mode on or off: the scan and the advert restart in the new mode on the next tick. */
    @android.annotation.SuppressLint("MissingPermission")
    fun running() = running

    @android.annotation.SuppressLint("MissingPermission")
    fun lowPower(on: Boolean) {
        if (low == on) return
        low = on
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
        running = false; lastPayload = ""
        thread(isDaemon = true) { try { tick() } catch (_: Exception) {} }
    }

    fun start(c: Context) {
        ctx = c.applicationContext
        thread(name = "velox-beacon", isDaemon = true) {
            while (true) {
                try { tick() } catch (e: Exception) { Log.w(TAG, "beacon: $e") }
                Thread.sleep(10_000)
            }
        }
    }

    private fun tick() {
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val a = bm?.adapter
        if (a == null) { status.value = "Bluetooth beacon: this device has no Bluetooth"; return }
        if (!a.isEnabled) { status.value = "Bluetooth beacon: Bluetooth is off"; running = false; gattServer = null; lastPayload = ""; return }
        adapter = a
        if (!running) {
            startGatt(bm)
            running = startScan(a)
        }
        advertise(a)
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
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) { status.value = "Bluetooth beacon: on" }
        override fun onStartFailure(errorCode: Int) {
            lastPayload = ""
            status.value = "Bluetooth beacon: could not advertise (code $errorCode)"
        }
    }

    private fun advertise(a: BluetoothAdapter) {
        val adv = a.bluetoothLeAdvertiser ?: run { status.value = "Bluetooth beacon: this phone can't advertise"; return }
        val name = utf8(Core.myName, 14)
        val routes = myRoutes()
        val ssid = utf8(wifiSsid(), 22)
        val key = "${Core.myName}|$routes|${wifiSsid()}|$low"
        if (key == lastPayload) return
        try { adv.stopAdvertising(advCallback) } catch (_: Exception) {}
        val main = byteArrayOf(0x56, 0x58, 1, 1, routes.toByte()) + idBytes() + name
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).addManufacturerData(COMPANY, main).build()
        val resp = AdvertiseData.Builder().setIncludeDeviceName(false)
            .addManufacturerData(COMPANY_WIFI, byteArrayOf(0x56, 0x57) + ssid).build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(if (low) AdvertiseSettings.ADVERTISE_MODE_LOW_POWER else AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(if (low) AdvertiseSettings.ADVERTISE_TX_POWER_LOW else AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true).build()
        try {
            adv.startAdvertising(settings, data, resp, advCallback)
            lastPayload = key
        } catch (e: SecurityException) { status.value = "Bluetooth beacon: needs the Nearby devices permission" }
    }

    // ---------------- scanning ----------------
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { handle(it) } }
        override fun onScanFailed(errorCode: Int) { running = false; status.value = "Bluetooth beacon: scan failed (code $errorCode)" }
    }

    /** True if scanning started (false: retry on the next tick, e.g. after the permission is granted). */
    private fun startScan(a: BluetoothAdapter): Boolean {
        val sc = a.bluetoothLeScanner ?: return false
        val f = ScanFilter.Builder().setManufacturerData(COMPANY, byteArrayOf(0x56, 0x58), byteArrayOf(-1, -1)).build()
        val f2 = ScanFilter.Builder().setServiceUuid(android.os.ParcelUuid(SERVICE)).build()
        val st = ScanSettings.Builder().setScanMode(if (low) ScanSettings.SCAN_MODE_LOW_POWER else ScanSettings.SCAN_MODE_BALANCED).build()
        return try { sc.startScan(listOf(f, f2), st, scanCb); true }
        catch (e: SecurityException) { status.value = "Bluetooth beacon: needs the Nearby devices permission"; false }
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
        val seen = Seen(now(), addr, plat, routes, prefix, name, ssidByAddr[addr] ?: "")
        val p = Core.peers.value.firstOrNull { it.id.replace("-", "").startsWith(prefix) && !it.id.startsWith("bt-") }
            ?: Core.peerFor("bt-$prefix").also { if (it.name == "Unknown") { it.name = name; it.plat = plat } }
        val was = p.btNearby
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

    private fun onRequest(device: BluetoothDevice, value: ByteArray) {
        if (value.isEmpty()) return
        val key = device.address
        when (value[0]) {
            OP_JOIN_ME -> if (value.size >= 5) {
                val pc = peerByPrefix(hex(value.copyOfRange(1, 5)))
                thread(isDaemon = true) { connectToPc(pc, 1) }
            }
            OP_JOIN_CREDS -> if (value.size >= 6) {
                // The PC started its hotspot and sent its name and password: just join it.
                val pc = peerByPrefix(hex(value.copyOfRange(1, 5)))
                val rest = String(value, 5, value.size - 5, Charsets.UTF_8)
                val ssid = rest.substringBefore('\u0000'); val pass = rest.substringAfter('\u0000', "")
                thread(isDaemon = true) { joinPcHotspot(pc, ssid, pass, "192.168.137.1", "", "") }
            }
            OP_DIRECT -> {
                responses[key] = """{"wait":true}""".toByteArray()
                thread(isDaemon = true) {
                    Routes.hostP2p(wpa2 = value.size > 1 && value[1] == 1.toByte()) { j ->
                        if (j.optString("t") == "p2p_ready") { j.put("id", Core.myId); j.put("name", Core.myName) }
                        responses[key] = j.toString().toByteArray()
                    }
                }
            }
            OP_END -> thread(isDaemon = true) { Routes.removeP2p() }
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

            override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
                try { gattServer?.sendResponse(device, requestId, 0, 0, null) } catch (_: Exception) {}
                val buf = prepared.remove(device.address) ?: return
                if (execute) onRequest(device, buf.toByteArray())
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic
            ) {
                val all = responses[device.address]
                    ?: JSONObject().put("id", Core.myId).put("name", Core.myName).put("ssid", wifiSsid()).toString().toByteArray()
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
        } catch (e: SecurityException) { status.value = "Bluetooth beacon: needs the Nearby devices permission" }
    }

    // ---------------- GATT client ----------------
    private class Client(val dev: BluetoothDevice) : BluetoothGattCallback() {
        var gatt: BluetoothGatt? = null
        var ready = CompletableFuture<Boolean>()
        var op = CompletableFuture<ByteArray?>()

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) { if (!g.requestMtu(247)) g.discoverServices() }
            else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                ready.completeExceptionally(IllegalStateException("Bluetooth link closed (status $status)"))
                op.completeExceptionally(IllegalStateException("Bluetooth link closed"))
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { g.discoverServices() }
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
        fun read(): String {
            op = CompletableFuture()
            gatt!!.readCharacteristic(ch())
            return String(op.get(10, TimeUnit.SECONDS) ?: ByteArray(0), Charsets.UTF_8)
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
                val who = try { JSONObject(cl.read()).optString("id").replace("-", "") } catch (_: Exception) { "" }
                if (who.isNotEmpty() && !who.startsWith(b.prefix)) { cl.close(); continue }
                return cl
            } catch (e: Exception) { last = e; cl.close() }
        }
        throw IllegalStateException(if (last is java.util.concurrent.TimeoutException) "no answer over Bluetooth (is Velox open on ${p.name}?)" else last?.message ?: "could not connect over Bluetooth")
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
            cc.send(Core.hello())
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
        var cl: Client? = null
        try {
            cl = open(p)
            cl.write(byteArrayOf(OP_SMART) + idBytes() + byteArrayOf(pref.toByte()))
            var j = JSONObject()
            val end = now() + 45_000
            while (now() < end) {
                j = try { JSONObject(cl.read()) } catch (_: Exception) { JSONObject().put("wait", true) }
                if (!j.optBoolean("wait") && (j.has("ssid") || j.has("do") || j.has("error"))) break
                Thread.sleep(1000)
            }
            cl.close()
            if (j.optString("do") == "direct") { p.add(InfoEvent("${p.name} is setting up Wi-Fi Direct now…")); return }
            if (j.has("error")) throw IllegalStateException(j.optString("error"))
            if (!j.has("ssid")) throw IllegalStateException("the PC did not start its hotspot in time")
            joinPcHotspot(p, j.getString("ssid"), j.getString("pass"), j.optString("ip", "192.168.137.1"), j.optString("id"), j.optString("name"))
        } catch (e: Exception) {
            cl?.close()
            p.add(InfoEvent("Bluetooth connect failed: ${e.message ?: e.toString()}"))
        }
    }

    /** Phone ↔ phone with no shared router: ask the other phone (over Bluetooth) to host a Wi-Fi Direct group. */
    fun askPhoneGroup(p: Peer): JSONObject {
        val cl = open(p)
        try {
            cl.write(byteArrayOf(OP_DIRECT))
            val end = now() + 45_000
            while (now() < end) {
                val j = try { JSONObject(cl.read()) } catch (_: Exception) { JSONObject().put("wait", true) }
                if (!j.optBoolean("wait") && j.has("t")) return j
                Thread.sleep(1000)
            }
            throw IllegalStateException("${p.name} did not create a group in time")
        } finally { cl.close() }
    }

    /** Waiting messages over Bluetooth, locked (v0.2.4). False: it didn't work. */
    fun sendMessages(p: Peer): Boolean = false

    /** Tells the other phone (over Bluetooth) to close the group it made for us. */
    fun endPhoneGroup(p: Peer) {
        try { val cl = open(p); try { cl.write(byteArrayOf(OP_END)) } finally { cl.close() } } catch (_: Exception) {}
    }
}
