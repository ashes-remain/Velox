package com.ashesremain.velox.net

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Pairing by QR code: the fallback when Bluetooth can't do it.
 * A code carries the device's id, name, its router addresses and a way in without a router:
 *   PC:    velox://pair?v=1&id=…&n=…&pl=windows&ips=…&s=<hotspot>&p=<password>&gw=192.168.137.1
 *   phone: velox://pair?v=1&id=…&n=…&pl=android&ips=…&ds=<Wi-Fi Direct group>&dp=<password>&gw=192.168.49.1
 * Scanning tries the shared Wi-Fi first, then the hotspot (PC) or the Wi-Fi Direct group (phone).
 */
object QrPair {
    /** A peer id to open the chat with after a successful scan. */
    val open = MutableStateFlow<String?>(null)
    /** The open chat's device was forgotten: back to the home screen. */
    val goHome = MutableStateFlow(0L)
    /** The code this phone is showing right now, or null. */
    val myCode = MutableStateFlow<String?>(null)
    val myStatus = MutableStateFlow("")
    /** Who scans the code this phone shows is accepted: it brings this number back (v0.2.4). */
    @Volatile var token = ""
    private fun mine() = "&k=$token&f=" + Keys.short(Keys.pub)

    private fun reachable(ip: String): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, Proto.PORT), 1500); true }
    } catch (_: Exception) { false }

    fun handle(text: String) {
        val u = try { Uri.parse(text) } catch (_: Exception) { null }
        if (u == null || u.scheme != "velox" || u.host != "pair") {
            myStatus.value = "That isn't a Velox code"; return
        }
        val id = u.getQueryParameter("id") ?: return
        if (id == Core.myId) { myStatus.value = "That's this phone's own code"; return }
        val p = Core.peerFor(id)
        u.getQueryParameter("n")?.let { p.name = it }
        u.getQueryParameter("pl")?.let { p.plat = it }
        // The code carries the other device's key (in short) and a number that proves this phone really saw it.
        Trust.expect(id, u.getQueryParameter("f") ?: ""); Trust.start(p)
        val seen = u.getQueryParameter("k") ?: ""
        if (seen.isNotEmpty()) thread(isDaemon = true) { val end = now() + 90_000; while (now() < end) { val c = p.control; if (c != null && c.send(Proto.obj("t" to "qr", "k" to seen))) break; Thread.sleep(300) } }
        Core.publish()
        open.value = p.id
        thread(isDaemon = true) {
            p.add(InfoEvent("Paired by QR code; connecting…"))
            // A scan starts clean: forget any leftover route that may no longer exist.
            if (p.activeRoute == "direct" && !Core.reachable(p)) { p.routeIp = null; p.activeRoute = null }
            val wantDirect = p.manualRoute == "direct" && !u.getQueryParameter("ds").isNullOrEmpty()
            // 1. Same Wi-Fi? (unless Wi-Fi Direct was picked by hand: then join the code's group)
            val ips = (u.getQueryParameter("ips") ?: "").split(',').filter { it.isNotBlank() && Proto.routeOf(it) == "router" }
            if (!wantDirect) for (ip in ips) if (reachable(ip)) {
                p.addrs["router"] = ip; p.seen["router"] = now(); p.lastSeen = now(); p.lostAt = 0
                if (Core.awaitControl(p, 10_000)) { p.add(InfoEvent("Connected over the shared Wi-Fi")); Core.publish(); return@thread }
            }
            // 2. PC hotspot.
            val s = u.getQueryParameter("s"); val pw = u.getQueryParameter("p")
            if (!s.isNullOrEmpty() && !pw.isNullOrEmpty()) {
                Beacon.joinPcHotspot(p, s, pw, u.getQueryParameter("gw") ?: "192.168.137.1", id, p.name); return@thread
            }
            // 3. Another phone's Wi-Fi Direct group.
            val ds = u.getQueryParameter("ds"); val dp = u.getQueryParameter("dp")
            if (!ds.isNullOrEmpty() && !dp.isNullOrEmpty()) {
                try {
                    p.add(InfoEvent("Joining $ds (both phones keep their Wi-Fi)…"))
                    PhoneSwitch.joinFromQr(p, ds, dp, u.getQueryParameter("df")?.toIntOrNull() ?: 0)
                    p.add(InfoEvent(if (Core.awaitControl(p, 10_000)) "Connected directly" else "Joined, but the phone didn't answer"))
                } catch (e: Exception) { p.add(InfoEvent("Could not connect directly: ${e.message}")) }
                Core.publish(); return@thread
            }
            p.add(InfoEvent("Not on the same Wi-Fi, and the code has no hotspot or Wi-Fi Direct details"))
        }
    }

    private fun routerIps(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }.filter { Proto.routeOf(it) == "router" }
            .joinToString(",")
    } catch (_: Exception) { "" }

    /** Builds this phone's code: hosts a Wi-Fi Direct group so a phone without a shared Wi-Fi can join. */
    @Volatile private var showing = false
    fun showMine() {
        showing = true
        myCode.value = null
        myStatus.value = "Creating a Wi-Fi Direct group…"
        token = Crypto.random(9).joinToString("") { "%02x".format(it) }
        val base = "velox://pair?v=1&id=" + Uri.encode(Core.myId) + "&n=" + Uri.encode(Core.myName) + "&pl=android&ips=" + Uri.encode(routerIps()) + mine()
        if (android.os.Build.VERSION.SDK_INT < 29) { myCode.value = base; myStatus.value = "Works on the same Wi-Fi (Wi-Fi Direct pairing needs Android 10+)"; return }
        kotlin.concurrent.thread(isDaemon = true) { Routes.hostP2p { j: JSONObject ->
            if (!showing) { if (j.optString("t") == "p2p_ready" && Core.peers.value.none { it.activeRoute != null }) Routes.removeP2p(); return@hostP2p }
            if (j.optString("t") == "p2p_ready") {
                myCode.value = base + "&ds=" + Uri.encode(j.optString("ssid")) + "&dp=" + Uri.encode(j.optString("pass")) + "&gw=" + j.optString("ip", "192.168.49.1") + "&df=" + j.optInt("freq")
                myStatus.value = "Scan with Velox on the other phone (Home ▸ Scan)"
            } else {
                myCode.value = base
                myStatus.value = "Wi-Fi Direct unavailable (${j.optString("reason")}); the code works on the same Wi-Fi"
            }
        } }
    }

    /** Closing the code: drop the group if nobody joined it. */
    fun closeMine() {
        showing = false; myStatus.value = ""        // the line about it goes with it (v0.2.5)
        myCode.value = null; thread(isDaemon = true) { val t = token; Thread.sleep(30_000); if (token == t) token = "" }
        if (Core.peers.value.none { it.activeRoute != null || (it.control != null && Proto.routeOf(it.control?.remoteIp) == "direct") })
            kotlin.concurrent.thread(isDaemon = true) { Routes.removeP2p() }
    }
}
