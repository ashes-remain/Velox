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
    const val OP_SMART: Byte = 5     // phone → PC: "connect us the best way" (+ phone id[4]); reply says how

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
    @Volatile private var running = false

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
        val key = "${Core.myName}|$routes|${wifiSsid()}"
        if (key == lastPayload) return
        try { adv.stopAdvertising(advCallback) } catch (_: Exception) {}
        val main = byteArrayOf(0x56, 0x58, 1, 1, routes.toByte()) + idBytes() + name
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).addManufacturerData(COMPANY, main).build()
        val resp = AdvertiseData.Builder().setIncludeDeviceName(false)
            .addManufacturerData(COMPANY_WIFI, byteArrayOf(0x56, 0x57) + ssid).build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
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
        val st = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        return try { sc.startScan(listOf(f), st, scanCb); true }
        catch (e: SecurityException) { status.value = "Bluetooth beacon: needs the Nearby devices permission"; false }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun handle(r: ScanResult) {
        val rec = r.scanRecord ?: return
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

    // ---------------- GATT server (the PC asks this phone for Wi-Fi Direct) ----------------
    private fun startGatt(bm: BluetoothManager) {
        if (gattServer != null) return
        val cb = object : BluetoothGattServerCallback() {
            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?
            ) {
                if (responseNeeded) try { gattServer?.sendResponse(device, requestId, 0, offset, value) } catch (_: Exception) {}
                if (value == null || value.isEmpty()) return
                val key = device.address
                if (value[0] == OP_JOIN_ME && value.size >= 5) {
                    val prefix = hex(value.copyOfRange(1, 5))
                    val pc = Core.peers.value.firstOrNull { it.id.replace("-", "").startsWith(prefix) && !it.id.startsWith("bt-") }
                        ?: Core.peerFor("bt-$prefix")
                    if (pc != null) thread(isDaemon = true) { connectToPc(pc, smart = false) }
                    return
                }
                if (value[0] == OP_DIRECT) {
                    responses[key] = """{"wait":true}""".toByteArray()
                    Routes.hostP2p { j ->
                        if (j.optString("t") == "p2p_ready") {
                            j.put("id", Core.myId); j.put("name", Core.myName)
                        }
                        responses[key] = j.toString().toByteArray()
                    }
                }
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

    // ---------------- GATT client (this phone asks a PC to start its hotspot) ----------------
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
     * Phone → PC with no shared router. [smart]: let the PC pick the best link (it may start its hotspot,
     * or set up Wi-Fi Direct itself); otherwise ask straight for the hotspot.
     */
    fun connectToPc(p: Peer, smart: Boolean = true) {
        val b = p.bt ?: run { p.add(InfoEvent("${p.name} isn't seen over Bluetooth right now")); return }
        val a = adapter ?: run { p.add(InfoEvent("Bluetooth is off")); return }
        p.add(InfoEvent(if (smart) "Asking ${p.name} over Bluetooth to connect…" else "Joining ${p.name}'s hotspot (set up over Bluetooth)…"))
        val cl = Client(a.getRemoteDevice(b.address))
        try {
            cl.gatt = cl.dev.connectGatt(ctx, false, cl, BluetoothDevice.TRANSPORT_LE)
            cl.ready.get(20, TimeUnit.SECONDS)
            cl.write(if (smart) byteArrayOf(OP_SMART) + idBytes() else byteArrayOf(OP_HOTSPOT))
            var j = JSONObject()
            val end = now() + 45_000
            while (now() < end) {
                j = try { JSONObject(cl.read()) } catch (_: Exception) { JSONObject().put("wait", true) }
                if (!j.optBoolean("wait")) break
                Thread.sleep(1000)
            }
            cl.close()
            if (j.optString("do") == "direct") {
                p.add(InfoEvent("${p.name} chose Wi-Fi Direct: it's setting it up now…"))
                return
            }
            if (j.optBoolean("wait")) throw IllegalStateException("the PC did not start its hotspot in time")
            if (j.has("error")) throw IllegalStateException(j.optString("error"))
            val real = if (j.optString("id").isNotEmpty()) Core.peerFor(j.optString("id")) else p
            real.name = j.optString("name", p.name); real.plat = "windows"; real.bt = p.bt
            if (real !== p) redirect.value = p.id to real.id
            real.add(InfoEvent("Joining the PC hotspot ${j.optString("ssid")}… (approve the prompt if Android asks)"))
            val ip = j.optString("ip", "192.168.137.1")
            val jn = try { Routes.joinWifi(j.getString("ssid"), j.getString("pass")) }
                catch (e: Exception) { Thread.sleep(2000); Routes.joinWifi(j.getString("ssid"), j.getString("pass")) }
            RouteSwitch.adopt(real, jn, ip)
            val c = Proto.connect(ip, Proto.KIND_CONTROL, null, jn.factory)
            val cc = ControlConn(c, outgoing = true)
            cc.send(Core.hello())
            thread(isDaemon = true) { cc.loop() }
            if (Core.awaitControl(real, 10_000)) real.add(InfoEvent("Connected over the PC hotspot (set up over Bluetooth)"))
            Core.publish()
        } catch (e: Exception) {
            cl.close()
            p.add(InfoEvent("Bluetooth connect failed: ${e.message ?: e.toString()}"))
        }
    }
}
