package com.ashesremain.velox.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.random.Random

/** Route race helpers: hosting a Wi-Fi Direct group and joining the PC's hotspot. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
object Routes {
    private var mgr: WifiP2pManager? = null
    private var ch: WifiP2pManager.Channel? = null

    private fun rand(n: Int, chars: String) = (1..n).map { chars[Random.nextInt(chars.length)] }.joinToString("")

    @Volatile var hosting = false

    fun hostP2p(p: Peer) = hostP2p { Core.send(p, it) }

    /** Creates a Wi-Fi Direct group and reports p2p_ready / p2p_failed through [out]. */
    fun hostP2p(out: (JSONObject) -> Unit) {
        if (joinedP2p) leaveP2p()
        p2pBusy = true
        Thread { Thread.sleep(20_000); p2pBusy = false }.start()
        val ctx = Core.ctx
        try {
            val m = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
            val c = m.initialize(ctx, Looper.getMainLooper(), null)
            mgr = m; ch = c
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            SpeedState.line("Creating Wi-Fi Direct group…")
            m.removeGroup(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = create(out, m, c, wm, 0)
                override fun onFailure(reason: Int) = create(out, m, c, wm, 0)
            })
        } catch (e: Exception) {
            out(Proto.obj("t" to "p2p_failed", "reason" to (e.message ?: "Wi-Fi Direct unavailable")))
        }
    }

    private fun create(out: (JSONObject) -> Unit, m: WifiP2pManager, c: WifiP2pManager.Channel, wm: WifiManager, attempt: Int) {
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() { hosting = true; Thread { report(out, m, c) }.start() }
            override fun onFailure(reason: Int) {
                // Often "busy" right after the phone switched networks: wait and try once more.
                if (attempt == 0) { Thread { Thread.sleep(3000); create(out, m, c, wm, 1) }.start(); return }
                val why = when (reason) { 0 -> "internal error"; 1 -> "Wi-Fi Direct not supported"; 2 -> "Wi-Fi is busy"; else -> "code $reason" }
                out(Proto.obj("t" to "p2p_failed", "reason" to "Group creation failed ($why). Is Wi-Fi on and Location allowed?"))
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val b = WifiP2pConfig.Builder()
                    .setNetworkName("DIRECT-vx-" + rand(4, "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"))
                    .setPassphrase(rand(12, "abcdefghijkmnpqrstuvwxyz23456789"))
                if (wm.is5GHzBandSupported) b.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                m.createGroup(c, b.build(), listener)
            } else {
                m.createGroup(c, listener)
            }
        } catch (e: Exception) {
            out(Proto.obj("t" to "p2p_failed", "reason" to (e.message ?: "Wi-Fi Direct error")))
        }
    }

    private fun report(out: (JSONObject) -> Unit, m: WifiP2pManager, c: WifiP2pManager.Channel) {
        repeat(20) {
            val f = CompletableFuture<WifiP2pGroup?>()
            m.requestGroupInfo(c) { g -> f.complete(g) }
            val g = try { f.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
            if (g != null && !g.passphrase.isNullOrEmpty()) {
                val freq = if (Build.VERSION.SDK_INT >= 29) g.frequency else 0
                // Our real address as group owner (not always 192.168.49.1).
                val inf = CompletableFuture<android.net.wifi.p2p.WifiP2pInfo?>()
                m.requestConnectionInfo(c) { inf.complete(it) }
                val gi = try { inf.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
                val ip = gi?.groupOwnerAddress?.hostAddress?.takeIf { gi.isGroupOwner } ?: waitP2pIp(5000) ?: "192.168.49.1"
                Proto.learn(ip, "direct")
                SpeedState.line("Group ${g.networkName} ready${if (freq > 0) " on ${freq} MHz" else ""} at $ip")
                out(Proto.obj("t" to "p2p_ready", "ssid" to g.networkName, "pass" to g.passphrase,
                    "ip" to ip, "freq" to freq))
                return
            }
            Thread.sleep(500)
        }
        out(Proto.obj("t" to "p2p_failed", "reason" to "Group did not come up"))
    }

    private fun ensure(): Pair<WifiP2pManager, WifiP2pManager.Channel> {
        val m = mgr ?: (Core.ctx.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager).also { mgr = it }
        val c = ch ?: m.initialize(Core.ctx, Looper.getMainLooper(), null).also { ch = it }
        return m to c
    }

    @Volatile var joinedP2p = false
    /** True while a group is being made, joined or removed: connection-change broadcasts are expected then. */
    @Volatile var p2pBusy = false

    /** Removes the current group and waits until Android confirms (so the next step doesn't collide). */
    private fun removeGroupAndWait(m: WifiP2pManager, c: WifiP2pManager.Channel) {
        val f = CompletableFuture<Boolean>()
        try {
            m.removeGroup(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { f.complete(true) }
                override fun onFailure(reason: Int) { f.complete(false) }
            })
            f.get(5, TimeUnit.SECONDS)
        } catch (_: Exception) {}
        Thread.sleep(1500)
    }

    /**
     * This phone's own Wi-Fi Direct address, if it has one: whatever IPv4 address the Wi-Fi Direct adapter ("p2p…")
     * has. (Not always 192.168.49.x: newer Android picks a free 192.168.x.x network.) Registers that network.
     */
    fun p2pIp(): String? = try {
        val ifs = java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        fun v4(n: java.net.NetworkInterface) = n.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().mapNotNull { it.hostAddress }
        (ifs.filter { it.name.startsWith("p2p") }.flatMap { v4(it) }.firstOrNull()
            ?: ifs.flatMap { v4(it) }.firstOrNull { it.startsWith("192.168.49.") })
            ?.also { Proto.learn(it, "direct") }
    } catch (_: Exception) { null }

    /** Waits up to [ms] for this phone's Wi-Fi Direct address. */
    fun waitP2pIp(ms: Long): String? {
        val end = now() + ms
        while (now() < end) { p2pIp()?.let { return it }; Thread.sleep(250) }
        return null
    }

    /** A Wi-Fi Direct group this phone was in (as host or client) is gone: forget routes that used it. */
    fun onP2pDown() {
        if (p2pBusy) return
        joinedP2p = false; hosting = false
        for (p in Core.peers.value) if (p.activeRoute == "direct" || Proto.routeOf(p.routeIp) == "direct") {
            val manual = p.manualRoute == "direct"
            p.routeIp = null; p.activeRoute = null
            p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
            p.add(InfoEvent(if (manual) "Wi-Fi Direct ended; setting it up again…" else "Wi-Fi Direct ended"))
            if (manual && p.plat == "android") kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(3000); PhoneSwitch.activate(p) }
        }
        Core.publish()
    }

    /**
     * Joins another phone's Wi-Fi Direct group as a client (Android 10+: no prompt). This phone stays on its
     * normal Wi-Fi. Returns the group owner's address.
     */
    fun joinP2p(ssid: String, pass: String): String {
        if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("joining Wi-Fi Direct needs Android 10 or newer on this phone")
        val (m, c) = ensure()
        p2pBusy = true
        try {
            // A phone can't host one group and join another: close ours first and let Android settle.
            if (hosting || joinedP2p) { hosting = false; joinedP2p = false; removeGroupAndWait(m, c) }
            val cfg = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(pass).enablePersistentMode(false).build()
            var last: Exception? = null
            for (attempt in 0..1) {
                try {
                    val f = CompletableFuture<Boolean>()
                    m.connect(c, cfg, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { f.complete(true) }
                        override fun onFailure(reason: Int) {
                            val why = when (reason) { 0 -> "internal error"; 1 -> "not supported"; 2 -> "Wi-Fi Direct is busy"; else -> "code $reason" }
                            f.completeExceptionally(IllegalStateException("Wi-Fi Direct connect failed ($why)"))
                        }
                    })
                    f.get(15, TimeUnit.SECONDS)
                    joinedP2p = true
                    val end = now() + 20_000
                    while (now() < end) {
                        val inf = CompletableFuture<android.net.wifi.p2p.WifiP2pInfo?>()
                        m.requestConnectionInfo(c) { inf.complete(it) }
                        val i = try { inf.get(3, TimeUnit.SECONDS) } catch (_: Exception) { null }
                        // Any address on the Wi-Fi Direct adapter counts (newer phones don't use 192.168.49.x).
                        val gip = i?.groupOwnerAddress?.hostAddress
                        if (i != null && i.groupFormed && !i.isGroupOwner && gip != null && p2pIp() != null) {
                            Proto.learn(gip, "direct")
                            return gip
                        }
                        Thread.sleep(300)
                    }
                    throw IllegalStateException("joined the group but got no address in 20 s")
                } catch (e: Exception) {
                    last = (e.cause as? Exception) ?: e
                    joinedP2p = false
                    try { m.cancelConnect(c, null) } catch (_: Exception) {}
                    removeGroupAndWait(m, c)
                }
            }
            throw last ?: IllegalStateException("could not join")
        } finally { p2pBusy = false }
    }

    private fun hasIp(prefix: String): Boolean = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList().any { ni ->
            ni.isUp && ni.inetAddresses.toList().any { it is java.net.Inet4Address && it.hostAddress?.startsWith(prefix) == true && !ni.name.startsWith("lo") }
        }
    } catch (_: Exception) { false }

    fun leaveP2p() {
        if (!joinedP2p) return
        joinedP2p = false
        val (m, c) = ensure()
        p2pBusy = true
        try { try { m.cancelConnect(c, null) } catch (_: Exception) {}; removeGroupAndWait(m, c) } finally { p2pBusy = false }
    }

    /** Closes the group this phone hosts, and forgets the routes that used it. */
    fun removeP2p() {
        hosting = false
        val m = mgr; val c = ch
        if (m != null && c != null) { p2pBusy = true; try { removeGroupAndWait(m, c) } finally { p2pBusy = false } }
        for (p in Core.peers.value) if (Proto.routeOf(p.routeIp) == "direct" && !joinedP2p) { p.routeIp = null; if (p.activeRoute == "direct") p.activeRoute = null }
        if (!joinedP2p) Proto.forget("direct")
        SpeedState.line("Wi-Fi Direct group removed")
    }

    class Joined(val factory: SocketFactory, val leave: () -> Unit)

    /** Joins a Wi-Fi network (the PC's hotspot) without touching saved networks where possible. */
    /** Set while the phone needs the user to join a network by hand (Android's join screen failed). */
    val manualJoin = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)

    private fun onHotspot(ssid: String) = hasIp("192.168.137.") || Beacon.wifiSsid() == ssid

    /** Waits (up to 2 minutes) for the user to join [ssid] in Wi-Fi settings. */
    private fun waitManualJoin(ssid: String, pass: String): Joined {
        manualJoin.value = ssid to pass
        try {
            val end = now() + 120_000
            while (now() < end) {
                if (onHotspot(ssid)) { Thread.sleep(1500); return Joined(SocketFactory.getDefault()) {} }
                if (manualJoin.value == null) break // dismissed
                Thread.sleep(1000)
            }
            throw IllegalStateException("$ssid wasn't joined")
        } finally { manualJoin.value = null }
    }

    fun joinWifi(ssid: String, pass: String): Joined {
        val ctx = Core.ctx
        // Already on it (joined by hand, or earlier)? Use the connection as it is.
        if (onHotspot(ssid)) return Joined(SocketFactory.getDefault()) {}
        val prefs = ctx.prefs()
        if (prefs.getBoolean("join_screen_broken", false)) return waitManualJoin(ssid, pass)
        try { return joinWifiSpecifier(ssid, pass) }
        catch (e: Exception) {
            // Some phones (Huawei on Android 10, for one) can't find the network on Android's join screen.
            if (Build.VERSION.SDK_INT >= 29) {
                prefs.edit().putBoolean("join_screen_broken", true).apply()
                return waitManualJoin(ssid, pass)
            }
            throw e
        }
    }

    private fun joinWifiSpecifier(ssid: String, pass: String): Joined {
        val ctx = Core.ctx
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (Build.VERSION.SDK_INT >= 29) {
            val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(pass).build()
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec).build()
            val f = CompletableFuture<Network>()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { f.complete(network) }
                override fun onUnavailable() { f.completeExceptionally(IllegalStateException("Could not join $ssid")) }
                override fun onLost(network: Network) { RouteSwitch.lost() }
            }
            cm.requestNetwork(req, cb, 60_000)
            val leave: () -> Unit = { try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {} }
            val net = try { f.get(65, TimeUnit.SECONDS) } catch (e: Exception) { leave(); throw IllegalStateException(e.cause?.message ?: "Could not join $ssid") }
            Thread.sleep(1500)
            return Joined(net.socketFactory, leave)
        } else {
            val prev = wm.connectionInfo?.networkId ?: -1
            val conf = WifiConfiguration().apply { SSID = "\"$ssid\""; preSharedKey = "\"$pass\"" }
            val id = wm.addNetwork(conf)
            wm.disconnect(); wm.enableNetwork(id, true); wm.reconnect()
            val leave: () -> Unit = {
                try { wm.removeNetwork(id); if (prev != -1) wm.enableNetwork(prev, true); wm.reconnect() } catch (_: Exception) {}
            }
            val end = now() + 25_000
            while (now() < end) {
                val info = wm.connectionInfo
                if (info != null && info.ssid == "\"$ssid\"" && wm.dhcpInfo?.ipAddress != 0) break
                Thread.sleep(500)
            }
            Thread.sleep(1500)
            return Joined(SocketFactory.getDefault(), leave)
        }
    }

    /** Joins the PC's hotspot, measures, reports back, and leaves. */
    fun joinHotspotAndTest(p: Peer, j: JSONObject) {
        val ssid = j.getString("ssid"); val pass = j.getString("pass"); val ip = j.optString("ip", "192.168.137.1")
        var joined: Joined? = null
        var result = Proto.obj("t" to "hotspot_result", "ok" to false)
        try {
            SpeedState.line("Joining the PC hotspot $ssid… (approve the prompt if Android asks)")
            RouteSwitch.leaveLeftovers()
            joined = try { joinWifi(ssid, pass) } catch (e: Exception) {
                SpeedState.line("First try failed (${e.message}); trying once more…")
                Thread.sleep(2000); joinWifi(ssid, pass)
            }
            val factory = joined.factory
            SpeedState.line("Joined. Measuring the hotspot route…")
            val rtt = Speed.tcpRttMs(ip, factory)
            val deep = j.optBoolean("deep")
            var up = 0.0; var down = 0.0; var best = -1.0; var bestN = 4
            val secs = if (deep) 3 else 1
            for (n in if (deep) listOf(1, 2, 4, 8) else listOf(2, 4, 8)) {
                val u = Speed.upload(ip, secs, n, factory); val d = Speed.download(ip, secs, n, factory)
                SpeedState.line("Hotspot · $n stream${if (n > 1) "s" else ""}: up ${SpeedState.fmt(u)} / down ${SpeedState.fmt(d)} Mbps")
                if (minOf(u, d) > best) { best = minOf(u, d); up = u; down = d; bestN = n }
            }
            if (!deep && best > 0) {
                // Slightly longer check with the best count: 1 s tests read low on fast links.
                val u = Speed.upload(ip, 2, bestN, factory); val d = Speed.download(ip, 2, bestN, factory)
                if (minOf(u, d) > 0) { up = maxOf(up, u); down = maxOf(down, d) }
            }
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val kept = Build.VERSION.SDK_INT >= 31 && try { wm.isStaConcurrencyForLocalOnlyConnectionsSupported } catch (_: Exception) { false }
            result = Proto.obj("t" to "hotspot_result", "ok" to (up > 0 || down > 0), "up" to up, "down" to down, "rtt" to rtt,
                "streams" to bestN, "keptWifi" to kept, "freq" to Platform.linkInfo().optInt("freq"))
            SpeedState.line("Hotspot: up ${SpeedState.fmt(up)} / down ${SpeedState.fmt(down)} Mbps (best with $bestN streams)")
            if (Core.oneShot(ip, result, factory)) { joined.leave(); return }
        } catch (e: Exception) {
            result = Proto.obj("t" to "hotspot_result", "ok" to false, "reason" to (e.message ?: e.toString()))
            SpeedState.line("Hotspot route failed: ${result.optString("reason")}")
        }
        joined?.leave()
        // Fall back to the router connection to report.
        if (Core.awaitControl(p, 25_000)) Core.send(p, result)
    }
}

/**
 * Automatic route switching. The Windows app decides (it ran the race) and sets the route up;
 * this side joins when asked and moves its connection over. Only for big transfers.
 */
object RouteSwitch {
    /** Smallest job worth asking about; the PC decides whether switching actually saves time. */
    const val ASK = 64L shl 20
    @Volatile private var joined: Routes.Joined? = null
    @Volatile private var peer: Peer? = null

    /** Before a send to a PC: ask whether to switch. Waits for the switch (or a no). True if switched. */
    fun prepare(p: Peer, bytes: Long): Boolean {
        if (bytes < ASK || p.plat != "windows") return false
        if (p.activeRoute != null) return false
        if (!Core.ctx.prefs().getBoolean("auto_route", true)) return false
        val f = CompletableFuture<JSONObject>()
        Core.pending["route:" + p.id] = f
        if (!Core.send(p, Proto.obj("t" to "route_want", "bytes" to bytes))) { Core.pending.remove("route:" + p.id); return false }
        val r = try { f.get(90, TimeUnit.SECONDS) } catch (_: Exception) { null }
        Core.pending.remove("route:" + p.id)
        if (r?.optString("t") != "route_active") return false
        // Give the new control connection a moment.
        Core.awaitControl(p, 10_000)
        return true
    }

    /** The PC asks this phone to join a route it set up. */
    fun join(p: Peer, j: JSONObject) {
        val route = j.optString("route")
        val ip = j.optString("ip")
        try {
            if (route == "hotspot") {
                p.add(InfoEvent("Switching to the PC hotspot for a faster transfer…"))
                // Drop anything left over from an earlier switch, then join (one retry).
                joined?.leave(); joined = null
                val jn = try { Routes.joinWifi(j.getString("ssid"), j.getString("pass")) }
                    catch (e: Exception) { Thread.sleep(2000); Routes.joinWifi(j.getString("ssid"), j.getString("pass")) }
                joined = jn; peer = p
                p.routeFactory = jn.factory
                p.routeIp = ip.ifEmpty { "192.168.137.1" }
                p.activeRoute = "hotspot"
                // Move the control connection onto the hotspot.
                val c = Proto.connect(p.routeIp!!, Proto.KIND_CONTROL, null, jn.factory)
                val cc = ControlConn(c, outgoing = true)
                cc.send(Core.hello())
                kotlin.concurrent.thread(isDaemon = true) { cc.loop() }
            } else if (route == "direct") {
                // The group is already up (p2p_create); the PC dials us on 192.168.49.1.
                p.activeRoute = "direct"; peer = p
            }
        } catch (e: Exception) {
            p.add(InfoEvent("Route switch failed (${e.message}); staying on the router"))
            clear(p)
            Core.send(p, Proto.obj("t" to "route_failed", "reason" to (e.message ?: "join failed")))
        }
    }

    fun onActive(p: Peer, j: JSONObject) {
        val r = j.optString("route")
        p.activeRoute = r
        p.add(InfoEvent("Now on ${Proto.routeLabel(r)}"))
        Core.pending["route:" + p.id]?.complete(j)
        Core.publish()
    }

    /** The PC says the switched route is no longer needed. */
    fun down(p: Peer) {
        val r = p.activeRoute
        if (r == null && !Routes.hosting && joined == null) return
        clear(p)
        if (r == "direct" || Routes.hosting) Routes.removeP2p()
        p.add(InfoEvent("Back on the router"))
        Core.publish()
        // Reconnect over the router right away, whichever side normally dials.
        p.lostAt = 0
        kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(2500); Core.awaitControl(p, 20_000) }
    }

    /** Leftovers from the race or an earlier switch, before a new hotspot test. */
    fun leaveLeftovers() { joined?.leave(); joined = null; peer?.let { if (it.activeRoute == "hotspot") clear(it) } }

    /** Called when a transfer ends. The PC decides when to go back; nothing to do here yet. */
    fun idle(@Suppress("UNUSED_PARAMETER") p: Peer) {}

    /** A route set up over Bluetooth (no router): hold it until the PC says it's done. */
    fun adopt(p: Peer, jn: Routes.Joined, ip: String) {
        joined?.leave()
        joined = jn; peer = p
        p.routeFactory = jn.factory; p.routeIp = ip; p.activeRoute = "hotspot"
    }

    fun lost() { peer?.let { if (it.activeRoute == "hotspot") clear(it) } }

    private fun clear(p: Peer) {
        joined?.leave(); joined = null
        p.routeIp = null; p.routeFactory = null; p.activeRoute = null
        p.control?.let { if (Proto.routeOf(it.remoteIp) != "router") it.close() }
    }
}
