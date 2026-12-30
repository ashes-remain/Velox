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
    /** Looked for the router for a minute and it isn't there: nobody waits for it any more until it's back (v0.2.5). */
    @Volatile private var gaveUp = false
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

    /** The address ranges of the router this phone came from. */
    @Volatile private var fromNets: Set<String> = emptySet()
    /** When the way back began (0: not yet). After 10 minutes this phone may simply be somewhere else. */
    @Volatile private var backAt = 0L
    /** On a Wi-Fi network, but not the one it came from: that one's name ("" when Android hides it). Null: not so (v0.2.5.2). */
    val elsewhere = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /**
     * On the router it came from (v0.2.5.2), not just on any Wi-Fi: Android sometimes picks another saved network (seen
     * 27 Dec: "goold2" counted as home, and a test then waited 140 s for a device on the other one).
     */
    fun isHome(): Boolean {
        val mine = addresses(); if (mine.isEmpty()) return false
        val f = from ?: return true
        return mine.any { Proto.net(it) in fromNets } || f.isNotEmpty() && Beacon.wifiSsid() == f
    }

    /** Velox is about to join a network as ordinary Wi-Fi: remember whether there's a router to come back to. */
    fun leaving() {
        val a = addresses()
        // On the wrong one already: the right one stays the one to come back to.
        if (a.isEmpty() || !isHome()) return
        from = Beacon.wifiSsid(); fromNets = a.map { Proto.net(it) }.toSet(); gaveUp = false; elsewhere.value = null; backAt = 0L
    }

    /** A Wi-Fi network came up: if it's this phone's router, nobody is lost any more, however long it took. */
    fun arrived() {
        if (!onRouter()) return
        if (backAt > 0 && now() - backAt > 10 * 60_000L && !going) from = null
        if (isHome()) { stuck.value = null; elsewhere.value = null; gaveUp = false; if (!going) from = null }
        else if (!going) wrong()
    }

    /** Another network than the one it came from: said on both devices, with one tap back. An app can't switch a saved network itself. */
    private fun wrong() {
        val name = from ?: return; val on = Beacon.wifiSsid()
        if (elsewhere.value != null) return
        elsewhere.value = on; stuck.value = name
        val text = "${Core.myName} is on ${on.ifEmpty { "another Wi-Fi network" }}, not on ${name.ifEmpty { "the one it came from" }}"
        Dbg.log("home", "$text: Android picked it")
        for (p in Core.peers.value) if (p.addrs["router"]?.let { Proto.net(it) in fromNets } == true && now() - maxOf(p.sharedAt, p.seen["router"] ?: 0L) < 15 * 60_000L) p.add(InfoEvent(text))
        // Two minutes there and nobody changed it: then that's where this phone is now.
        thread(isDaemon = true, name = "velox-elsewhere") {
            val until = now() + 120_000
            while (now() < until && elsewhere.value != null) Thread.sleep(1000)
            if (elsewhere.value != null && onRouter() && !going) { Dbg.log("home", "still on ${on.ifEmpty { "the other network" }} after 2 min: that's home now"); from = null; stuck.value = null; elsewhere.value = null }
        }
    }

    /**
     * A test goes straight on from one hotspot to the next, and this phone is still needed for it (v0.2.5.4): no window with "your router
     * is there" in the middle. It ends by itself after 90 s without a sign of that part, and each phone ends it on its own (v0.2.5.6;
     * 30 Dec: only the test's results ended it, and they couldn't reach a phone that wasn't home).
     */
    @Volatile private var holdUntil = 0L
    private val held get() = holdUntil > 0 && (now() < holdUntil || Routes.hosting || PhoneHotspot.hosting)
    fun hold() { holdUntil = now() + 90_000 }
    /** This phone's part is over, however it ended: the way home starts fresh, with its own time. */
    fun release(why: String) {
        // Not held, but maybe not home either: helped once more, unless it's on its way already.
        if (holdUntil == 0L) { if (!alive) again(); return }
        holdUntil = 0L
        if (from != null && !isHome()) Dbg.log("home", "this phone isn't needed any more ($why): now it goes home")
        again()
    }
    /** On another hotspot, or on its way there: that's no moment to look for the router (v0.2.5.6). */
    private fun elsewhereNow() = Routes.joining != null || Routes.onAsk()
    /** The way back is running already: it starts over. */
    @Volatile private var fresh = false
    @Volatile private var alive = false
    /** The way back wasn't finished: it's helped and watched again. */
    fun again() { if (from != null && !isHome()) comeBack() }

    /** The last two times this phone only came home through Android's small Wi-Fi window (the P30 Pro): it gets it after 3 s, not after 10 (v0.2.5.5). */
    private fun needsWindow() = Core.ctx.prefs().getInt("home_window", 0) >= 2
    private fun cameHome(window: Boolean) { val pr = Core.ctx.prefs(); pr.edit().putInt("home_window", if (window) (pr.getInt("home_window", 0) + 1).coerceAtMost(9) else 0).apply() }

    /** Velox let go of a network it had joined: this phone should be back on its router in a moment. It's helped and watched. */
    fun comeBack() {
        val name = from ?: return
        synchronized(this) { fresh = true; if (alive) return; alive = true; going = true; gaveUp = false; backAt = now() }
        thread(isDaemon = true, name = "velox-home-again") {
            val began = now(); var t0 = began
            try {
                Thread.sleep(500)
                if (isHome()) { from = null; Dbg.log("home", "still on the router"); return@thread }
                // Android joins a known network when it sees it in its list: so it's asked to look again (v0.2.4).
                // Four searches in two minutes is all Android allows, and joining used some of them (v0.2.5: spread out).
                var scans = ArrayDeque<Long>(); var spent = 0L; var panel = false; var other = 0; var empty = false; var waits = false
                fun start() { fresh = false; t0 = now(); spent = 0L; other = 0; empty = false; waits = false; scans = ArrayDeque(listOf(1_000L, 8_000L, 20_000L)); going = true; gaveUp = false }
                // Needed for the next part of a test: 6 s and one search, then it waits, and spends nothing (v0.2.5.6; 30 Dec: all four
                // searches and the whole minute were gone while the phone was still hosting).
                fun needed() = elsewhereNow() || held && spent >= 6_000
                start()
                while (!isHome() && spent < 60_000 && now() - began < 10 * 60_000L) {
                    // A file is running over another link: it gets the radio, home comes after it.
                    if (Core.activeBulk.get() > 0) { going = false; Thread.sleep(1000); continue }
                    if (needed()) { going = false; if (!waits) { waits = true; Dbg.log("home", "still needed ${if (elsewhereNow()) "on another hotspot" else "for the next part of the test"}: the way home waits") }; Thread.sleep(300); continue }
                    if (waits || fresh) start()
                    WifiLocks.letGo("coming home") {
                        while (!isHome() && spent < 60_000 && Core.activeBulk.get() == 0 && !needed() && !fresh) {
                            // Landed on another network, and stayed for 3 s: nothing waits any longer, and it's said.
                            if (onRouter()) { if (++other >= 12 && elsewhere.value == null) { going = false; wrong() } } else other = 0
                            if (scans.isNotEmpty() && spent >= scans.first()) {
                                scans.removeFirst()
                                if (!Scans.ask("the way home", home = true) && Scans.empty()) empty = true
                            }
                            // No search left: Android's window is the only help there is, so it doesn't wait for the 10 s (v0.2.5.6).
                            val limit = if ((empty || needsWindow()) && Alerts.foreground && !held) 3_000L else LIMIT
                            if (stuck.value == null && now() - t0 >= limit && !onRouter()) {
                                stuck.value = name
                                if (limit < LIMIT) Dbg.log("home", if (empty) "no search left: this phone gets the Wi-Fi window now" else "this phone needed the Wi-Fi window the last two times: it gets it now")
                            }
                            if (going && now() - t0 >= LIMIT && !onRouter()) {
                                going = false
                                Dbg.log("home", "not back on ${name.ifEmpty { "the router" }} after 10 s: going on over Bluetooth meanwhile")
                            }
                            // Android's own small Wi-Fi window makes it search, and there the router is one tap away (v0.2.5).
                            // One question at a time (v0.2.5.4): not while the other device has one open.
                            if (!panel && stuck.value != null && Alerts.foreground && !held && Routes.remoteJoin.value == null) { panel = true; Routes.wifiPanel(name) }
                            Thread.sleep(250); spent += 250
                        }
                    }
                }
                if (isHome()) {
                    // Android doesn't tell who did it. With the window open, or after a long time, it may well have been a tap (v0.2.5.6; 30 Dec: Eyad did it).
                    Dbg.log("home", "back on ${name.ifEmpty { "the router" }} after ${SpeedState.fmt((now() - t0) / 1000.0)} s · by ${if (panel) "Android, or a tap in the Wi-Fi window (it doesn't say)" else if (now() - t0 > 12_000) "Android, or by hand (it doesn't say)" else "Android"}")
                    cameHome(panel)
                    // Android's window doesn't close by itself, and an app can't close it: Velox comes to the front over it (v0.2.5.5).
                    if (panel && !Alerts.foreground) { Thread.sleep(700); Routes.front(); Thread.sleep(1_500); Dbg.log("home", "the Wi-Fi window ${if (Alerts.foreground) "is gone: Velox is in front" else "may still be open"}"); if (!Alerts.foreground) Routes.say("Back on ${name.ifEmpty { "your router" }}. You can close this window.") }
                    from = null; stuck.value = null; elsewhere.value = null }
                else if (onRouter()) gaveUp = true
                else { gaveUp = true; Dbg.log("home", "still not on the router after ${(now() - t0) / 1000} s: nothing waits for it any more") }
            } catch (e: Throwable) { Dbg.log("home", e.toString()) } finally {
                going = false; alive = false
                if (isHome()) { stuck.value = null; elsewhere.value = null }
                // Asked for again in the very moment it ended.
                else if (fresh && from != null && now() - began > 1_000) comeBack()
            }
        }
    }

        /** Waits until this phone is home, 10 s at most. */
    fun await(ms: Long = LIMIT) { val until = now() + ms; while (going && now() < until && !Budget.stopped) Thread.sleep(200) }

    fun via(p: Peer) = p.control != null && Proto.routeOf(p.control?.remoteIp) == "router"

    /** The two met over a router lately, and this phone still is (or is on its way back) there. */
    fun expected(p: Peer): Boolean {
        val theirs = p.addrs["router"] ?: return false
        if (now() - maxOf(p.sharedAt, p.seen["router"] ?: 0L) > 15 * 60_000L) return false
        val mine = addresses()
        return if (mine.isEmpty()) !gaveUp && (going || from != null) else mine.any { Proto.net(it) == Proto.net(theirs) }
    }

    /**
     * Both home: this phone reaches [p] over the router again. True at once when they already are; false after 10 s, or at
     * once when they never shared one.
     */
    fun both(p: Peer, why: String, ms: Long = LIMIT): Boolean {
        if (via(p)) return true
        if (!expected(p)) return false
        val t0 = now()
        while (now() - t0 < ms && !Budget.stopped) {
            if (addresses().isEmpty() && !going) break       // this phone is on no router and not on its way to one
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
