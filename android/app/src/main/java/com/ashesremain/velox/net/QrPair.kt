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
    /** The code this phone is showing right now, or null. */
    val myCode = MutableStateFlow<String?>(null)
    val myStatus = MutableStateFlow("")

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
                    val gip = try { Routes.joinP2p(ds, dp) } catch (e: Exception) {
                        // Feem's way: join the group as ordinary Wi-Fi instead.
                        p.add(InfoEvent("Wi-Fi Direct connect failed (${e.message}); joining $ds as Wi-Fi…"))
                        null
                    }
                    if (gip != null) {
                        PhoneSwitch.adopt(p, gip)
                        p.lostAt = 0
                        if (p.control == null) Core.dial(p, gip)
                        else Routes.ipNear(gip)?.let { Core.send(p, Proto.obj("t" to "p2p_joined", "ip" to it)) }
                    } else {
                        val jn = Routes.joinWifi(ds, dp, pc = false)
                        val host = jn.gateway ?: throw IllegalStateException("joined, but found no host address")
                        PhoneHotspot.adopt(p, jn, host)
                        p.lostAt = 0
                        if (p.control == null) Core.dial(p, host)
                        else Core.send(p, Proto.obj("t" to "lohs_joined", "ip" to (jn.myIp ?: "")))
                    }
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
    fun showMine() {
        myCode.value = null
        myStatus.value = "Creating a Wi-Fi Direct group…"
        val base = "velox://pair?v=1&id=" + Uri.encode(Core.myId) + "&n=" + Uri.encode(Core.myName) + "&pl=android&ips=" + Uri.encode(routerIps())
        if (android.os.Build.VERSION.SDK_INT < 29) { myCode.value = base; myStatus.value = "Works on the same Wi-Fi (Wi-Fi Direct pairing needs Android 10+)"; return }
        kotlin.concurrent.thread(isDaemon = true) { Routes.hostP2p { j: JSONObject ->
            if (j.optString("t") == "p2p_ready") {
                myCode.value = base + "&ds=" + Uri.encode(j.optString("ssid")) + "&dp=" + Uri.encode(j.optString("pass")) + "&gw=" + j.optString("ip", "192.168.49.1")
                myStatus.value = "Scan with Velox on the other phone (Home ▸ Scan)"
            } else {
                myCode.value = base
                myStatus.value = "Wi-Fi Direct unavailable (${j.optString("reason")}); the code works on the same Wi-Fi"
            }
        } }
    }

    /** Closing the code: drop the group if nobody joined it. */
    fun closeMine() {
        myCode.value = null
        if (Core.peers.value.none { it.activeRoute != null || (it.control != null && Proto.routeOf(it.control?.remoteIp) == "direct") })
            kotlin.concurrent.thread(isDaemon = true) { Routes.removeP2p() }
    }
}
