package com.ashesremain.velox.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlin.concurrent.thread

/**
 * Coming home (v0.2.4): whatever link ends, both devices are back on the router before anything else is tried, and that
 * is checked, not assumed. While this phone is on its way, nothing pulls it onto another link.
 */
object Home {
    /** The longest anything waits for it. After that: Bluetooth, so a file is never held up. */
    const val LIMIT = 10_000L

    /** Velox took this phone off its router (it joined a network as ordinary Wi-Fi): the router's name, "" if Android hides it. */
    @Volatile private var from: String? = null
    /** On the way back right now. */
    @Volatile var going = false; private set
    /** Not back after 10 s: the network to go to, for the line with the button to the Wi-Fi list. */
    val stuck = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** This phone's own addresses on a real Wi-Fi network (never a group, a hotspot of Velox's, or mobile data). */
    fun addresses(): List<String> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("ccmni") && !it.name.startsWith("p2p") && !it.name.startsWith("epdg") && !it.name.startsWith("tun") }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>()
            .mapNotNull { it.hostAddress }.filter { Proto.routeOf(it) == "router" && !it.startsWith("169.254.") }
    } catch (_: Exception) { emptyList() }

    fun onRouter() = addresses().isNotEmpty()

    /** Velox is about to join a network as ordinary Wi-Fi: remember whether there's a router to come back to. */
    fun leaving() { if (onRouter()) from = Beacon.wifiSsid() }

    /** Velox let go of a network it had joined: this phone should be back on its router in a moment. It's helped and watched. */
    fun comeBack() {
        val name = from ?: return
        synchronized(this) { if (going) return; going = true }
        thread(isDaemon = true, name = "velox-home-again") {
            val t0 = now()
            try {
                Thread.sleep(500)
                if (onRouter()) { from = null; Dbg.log("home", "still on the router"); return@thread }
                // Android joins a known network when it sees it in its list: so it's asked to look again (v0.2.4).
                val scans = ArrayDeque(listOf(0L, 5_000L, 10_000L, 30_000L)); var spent = 0L
                while (!onRouter() && spent < 60_000 && now() - t0 < 10 * 60_000L) {
                    // A file is running over another link: it gets the radio, home comes after it.
                    if (Core.activeBulk.get() > 0) { going = false; Thread.sleep(1000); continue }
                    WifiLocks.letGo("coming home") {
                        while (!onRouter() && spent < 60_000 && Core.activeBulk.get() == 0) {
                            if (scans.isNotEmpty() && spent >= scans.first()) {
                                scans.removeFirst()
                                val ok = try { @Suppress("DEPRECATION") (Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).startScan() } catch (_: Exception) { false }
                                if (!ok) Dbg.log("home", "Android refused a scan at ${spent / 1000} s")
                            }
                            if (going && now() - t0 >= LIMIT) {
                                going = false; stuck.value = name
                                Dbg.log("home", "not back on ${name.ifEmpty { "the router" }} after 10 s: going on over Bluetooth meanwhile")
                            }
                            Thread.sleep(250); spent += 250
                        }
                    }
                }
                if (onRouter()) { Dbg.log("home", "back on ${name.ifEmpty { "the router" }} after ${SpeedState.fmt((now() - t0) / 1000.0)} s"); from = null; stuck.value = null }
                else Dbg.log("home", "still not on the router after ${(now() - t0) / 1000} s")
            } catch (e: Throwable) { Dbg.log("home", e.toString()) } finally { going = false; if (onRouter()) stuck.value = null }
        }
    }

    /** Waits until this phone is home, 10 s at most. */
    fun await() { val until = now() + LIMIT; while (going && now() < until && !Budget.stopped) Thread.sleep(200) }

    fun via(p: Peer) = p.control != null && Proto.routeOf(p.control?.remoteIp) == "router"

    /** The two met over a router lately, and this phone still is (or is on its way back) there. */
    fun expected(p: Peer): Boolean {
        val theirs = p.addrs["router"] ?: return false
        if (now() - maxOf(p.sharedAt, p.seen["router"] ?: 0L) > 15 * 60_000L) return false
        val mine = addresses()
        return if (mine.isEmpty()) going || from != null else mine.any { Proto.net(it) == Proto.net(theirs) }
    }

    /**
     * Both home: this phone reaches [p] over the router again. True at once when they already are; false after 10 s, or at
     * once when they never shared one.
     */
    fun both(p: Peer, why: String): Boolean {
        if (via(p)) return true
        if (!expected(p)) return false
        val t0 = now()
        while (now() - t0 < LIMIT && !Budget.stopped) {
            if (via(p)) { Dbg.log("home", "both on the router again after ${SpeedState.fmt((now() - t0) / 1000.0)} s ($why)"); return true }
            val rip = p.addrs["router"]
            if (rip != null && !p.dialing && addresses().any { Proto.net(it) == Proto.net(rip) }) Core.dial(p, rip)
            Budget.hold()
            Thread.sleep(400)
        }
        Dbg.log("home", "${p.name} isn't reachable over the router after ${(now() - t0) / 1000} s ($why)")
        return false
    }
}
