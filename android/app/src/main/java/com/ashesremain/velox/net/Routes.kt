package com.ashesremain.velox.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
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

/** Route helpers: hosting and joining a Wi-Fi Direct group, joining a hotspot (the PC's or a phone's) as Wi-Fi. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
object Routes {
    @Volatile private var pcHsAt = 0L
    @Volatile private var pcHs = false
    /** True while this phone's Wi-Fi is a PC's Mobile Hotspot (192.168.137.x): checked at most every 3 s. */
    fun onPcHotspot(): Boolean {
        val t = System.currentTimeMillis()
        if (t - pcHsAt > 3000) { pcHs = try { wifiNetsPublic().any { it.startsWith("192.168.137.") } } catch (_: Exception) { false }; pcHsAt = t }
        return pcHs
    }
    /** A PC reached at its router address while this phone sits on that PC's hotspot: the data rides the hotspot. */
    fun realRoute(route: String, plat: String) = if (route == "router" && plat == "windows" && onPcHotspot()) "hotspot" else route

    private var mgr: WifiP2pManager? = null
    private var ch: WifiP2pManager.Channel? = null

    private fun rand(n: Int, chars: String) = (1..n).map { chars[Random.nextInt(chars.length)] }.joinToString("")

    @Volatile var hosting = false
    @Volatile var joinedP2p = false
    /** True while a group is being made, joined or removed: connection-change broadcasts are expected then. */
    @Volatile var p2pBusy = false
    /** When this phone last finished setting up a group: Android reports the old one closing just after. */
    @Volatile var p2pDoneAt = 0L
    /** The group this phone hosts right now (ssid, pass, ip, freq), reused instead of rebuilt. */
    @Volatile private var mine: JSONObject? = null

    /**
     * This phone's group name and password, the same every time: Android remembers a network the user approved by
     * its name, so a phone joining it as ordinary Wi-Fi is asked only once.
     */
    private fun myCreds(): Pair<String, String> {
        val pr = Core.ctx.prefs()
        var n = pr.getString("grp_name", null); var pw = pr.getString("grp_pass", null)
        if (n == null || pw == null) {
            n = "DIRECT-vx-" + rand(4, "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"); pw = rand(12, "abcdefghijkmnpqrstuvwxyz23456789")
            pr.edit().putString("grp_name", n).putString("grp_pass", pw).apply()
        }
        return n to pw
    }

    private fun ensure(): Pair<WifiP2pManager, WifiP2pManager.Channel> {
        val m = mgr ?: (Core.ctx.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager).also { mgr = it }
        val c = ch ?: m.initialize(Core.ctx, Looper.getMainLooper(), null).also { ch = it }
        return m to c
    }

    private fun groupInfo(m: WifiP2pManager, c: WifiP2pManager.Channel): WifiP2pGroup? {
        val f = CompletableFuture<WifiP2pGroup?>()
        m.requestGroupInfo(c) { g -> f.complete(g) }
        return try { f.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
    }

    fun hostP2p(p: Peer) = hostP2p { Core.send(p, it) }

    /** Creates (or reuses) this phone's Wi-Fi Direct group and reports p2p_ready / p2p_failed through [out]. */
    fun hostP2p(out: (JSONObject) -> Unit) {
        val fail = { why: String -> Dbg.log("p2p", "host failed: $why"); out(Proto.obj("t" to "p2p_failed", "reason" to why)) }
        try {
            if (joinedP2p) leaveP2p()
            if (PhoneHotspot.hosting) PhoneHotspot.stopHost()
            // Android needs a moment after a join or group was cancelled: straight away it answers "internal error"
            // and the group lands on another channel (149 instead of 36: the radio then hops, 3× slower).
            val since = now() - lastP2pEnd
            if (since < 4000) Budget.sleep(4000 - since)   // v0.2.1: 2 s wasn't enough ("internal error", then 149)
            // Wi-Fi switched off: say so plainly (it isn't "busy").
            // v0.2.1: the other device asked and Wi-Fi is off: show the Wi-Fi panel (or a notification) and wait ~30 s.
            if (!Radios.wifiOn() && !Radios.needWifi(30_000, "the other device")) { fail("${Core.myName}'s Wi-Fi is off (it wasn't turned on in 30 s)"); return }
            val (m, c) = ensure()
            // Already hosting and the group is up: hand out the same one. v0.2.0: a group is rebuilt only if it's
            // actually slow, never just because it landed on another channel than expected.
            val rf0 = Platform.linkInfo().optInt("freq")
            mine?.let { cur ->
                val g = groupInfo(m, c)
                if (hosting && g != null && g.isGroupOwner) {
                    val gf = if (Build.VERSION.SDK_INT >= 29) g.frequency else 0
                    if (gf > 0 && rf0 > 0 && gf != rf0) Dbg.log("p2p", "group is on $gf MHz, router on $rf0 MHz: reused anyway (rebuilt only if it's slow)")
                    Dbg.log("p2p", "reusing group ${cur.optString("ssid")} ($gf MHz)"); out(JSONObject(cur.toString())); return
                }
            }
            p2pBusy = true
            SpeedState.line("Creating Wi-Fi Direct group…")
            removeGroupAndWait(m, c)
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            // On the router's channel when it's a normal 5 GHz one (then this phone doesn't hop between the router
            // and the group: up to 10× faster). Then just 5 GHz, then Android's default group (some phones refuse
            // a custom one).
            val rf = rf0
            val onRouter = Build.VERSION.SDK_INT >= 29 && rf in 5150..5895 && !PhoneSwitch.isDfs(rf)
            Dbg.log("p2p", "router link on ${if (rf > 0) "$rf MHz" else "no Wi-Fi"}; ${if (onRouter) "trying its channel first" else "can't use its channel"}")
            var why = ""
            val attempts = if (onRouter) mutableListOf(-1, 0, 1) else mutableListOf(0, 1)
            var routerRetried = 0
            var busyWaits = 0
            while (attempts.isNotEmpty()) {
                val attempt = attempts.removeAt(0)
                if (Budget.over()) break
                val f = CompletableFuture<Int>()
                val l = object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { f.complete(-1) }
                    override fun onFailure(reason: Int) { f.complete(reason) }
                }
                if (attempt == -1) {
                    val (n, pw) = myCreds()
                    Dbg.log("p2p", "group on the router's channel ($rf MHz)")
                    m.createGroup(c, WifiP2pConfig.Builder().setNetworkName(n).setPassphrase(pw).setGroupOperatingFrequency(rf).build(), l)
                } else if (attempt == 0 && Build.VERSION.SDK_INT >= 29) {
                    val (n, pw) = myCreds()
                    val b = WifiP2pConfig.Builder().setNetworkName(n).setPassphrase(pw)
                    if (wm.is5GHzBandSupported) b.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                    m.createGroup(c, b.build(), l)
                } else m.createGroup(c, l)
                val r = Budget.await(f, 8000) ?: 99
                if (r == -1) { hosting = true; report(out, m, c, if (attempt == -1) rf else 0, if (onRouter) rf else 0); return }
                why = when (r) { 0 -> "internal error"; 1 -> "Wi-Fi Direct not supported"; 2 -> "Wi-Fi is busy"; 99 -> "no answer from Android"; else -> "code $r" }
                Dbg.log("p2p", "createGroup attempt $attempt failed: $why")
                // The router's channel failed because Wi-Fi Direct was still busy: once more on it, after a pause.
                if (attempt == -1 && routerRetried < 2 && (r == 0 || r == 2)) {
                    routerRetried++; attempts.add(0, -1)
                    Dbg.log("p2p", "trying the router's channel again in 4 s (try ${routerRetried + 1})")
                    Budget.sleep(4000); continue
                }
                // "Wi-Fi is busy" (v0.2.0): wait for Wi-Fi to settle (up to ~8 s) instead of failing in 3 s.
                if (r == 2 && busyWaits < 4) {
                    busyWaits++; attempts.add(0, attempt)
                    Dbg.log("p2p", "Wi-Fi is busy: waiting for it to settle (${busyWaits * 2} s)")
                    Budget.sleep(2000); continue
                }
                Budget.sleep(1500)
            }
            fail(if (!Radios.wifiOn()) "Wi-Fi is off: turn it on to connect (no network needed)" else "Group creation failed ($why). Is Location allowed?")
        } catch (e: Exception) { fail(e.message ?: "Wi-Fi Direct unavailable") }
        finally { p2pBusy = false; p2pDoneAt = now() }
    }

    private fun report(out: (JSONObject) -> Unit, m: WifiP2pManager, c: WifiP2pManager.Channel, asked: Int = 0, routerCh: Int = 0) {
        val until = now() + Budget.cap(10_000)
        while (now() < until && !Budget.stopped) {
            val g = groupInfo(m, c)
            if (g != null && !g.passphrase.isNullOrEmpty()) {
                val freq = if (Build.VERSION.SDK_INT >= 29) g.frequency else 0
                // Our real address as group owner (not always 192.168.49.1).
                val inf = CompletableFuture<android.net.wifi.p2p.WifiP2pInfo?>()
                m.requestConnectionInfo(c) { inf.complete(it) }
                val gi = try { inf.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
                val ip = gi?.groupOwnerAddress?.hostAddress?.takeIf { gi.isGroupOwner } ?: waitP2pIp(3000) ?: "192.168.49.1"
                Proto.learn(ip, "direct")
                if (asked > 0 && freq > 0 && freq != asked) Dbg.log("p2p", "asked for $asked MHz, Android put the group on $freq MHz")
                if (routerCh > 0) Prep.sawGroup(routerCh, freq)
                SpeedState.line("Group ${g.networkName} ready${if (freq > 0) " on ${freq} MHz" else ""} at $ip")
                val j = Proto.obj("t" to "p2p_ready", "ssid" to g.networkName, "pass" to g.passphrase, "ip" to ip, "freq" to freq)
                mine = j
                out(JSONObject(j.toString()))
                watchIdle(m, c)
                return
            }
            Thread.sleep(400)
        }
        out(Proto.obj("t" to "p2p_failed", "reason" to "group did not come up in time"))
    }

    @Volatile private var idleWatch: Thread? = null

    /** A group nobody uses closes itself after a minute (so it never lingers and slows the router link). */
    private fun watchIdle(m: WifiP2pManager, c: WifiP2pManager.Channel) {
        if (idleWatch?.isAlive == true) return
        idleWatch = kotlin.concurrent.thread(isDaemon = true) {
            var idleSince = now()
            while (hosting) {
                Thread.sleep(5000)
                val g = groupInfo(m, c) ?: break
                // "In use" counts any device on it, including a PC that joined as ordinary Wi-Fi (Android doesn't list
                // those as group members): a device we route to, the other side saying it's on Wi-Fi Direct, or a
                // connection from the group's network.
                val net = p2pIp()?.let { Proto.net(it) }
                val used = g.clientList.isNotEmpty() || SpeedState.running.value ||
                    Core.peers.value.any { it.activeRoute == "direct" || it.peerRoute == "direct" || (it.activeRoute != null && it.routeIp != null) ||
                        (net != null && it.control?.remoteIp?.let { r -> Proto.net(r) == net } == true) }
                if (used) idleSince = now()
                else if (now() - idleSince > 60_000) { Dbg.log("p2p", "group idle for a minute; closing it"); removeP2p(); break }
            }
        }
    }

    /** Removes the current group and waits until Android confirms (so the next step doesn't collide). */
    private fun removeGroupAndWait(m: WifiP2pManager, c: WifiP2pManager.Channel) {
        val f = CompletableFuture<Boolean>()
        try {
            m.removeGroup(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { f.complete(true) }
                override fun onFailure(reason: Int) { f.complete(false) }
            })
            f.get(4, TimeUnit.SECONDS)
        } catch (_: Exception) {}
        mine = null
        Thread.sleep(800)
    }

    private fun v4s(): List<Pair<String, String>> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().mapNotNull { a -> a.hostAddress?.let { ni.name to it } } }
    } catch (_: Exception) { emptyList() }

    /** This phone's own Wi-Fi Direct address, if it has one (any network, not only 192.168.49.x). */
    fun p2pIp(): String? {
        val all = v4s()
        return all.firstOrNull { it.first.startsWith("p2p") }?.second ?: all.firstOrNull { it.second.startsWith("192.168.49.") }?.second
    }

    /** Our address in the same network as [gip] (the group owner): the one the other phone can reach us on. */
    fun ipNear(gip: String): String? = v4s().map { it.second }.firstOrNull { Proto.net(it) == Proto.net(gip) && it != gip }

    fun waitP2pIp(ms: Long): String? {
        val end = now() + ms
        while (now() < end) { p2pIp()?.let { return it }; Thread.sleep(250) }
        return null
    }

    @Volatile private var lastRedo = 0L

    /** A Wi-Fi Direct group this phone was in (as host or client) is gone: forget routes that used it. */
    fun onP2pDown() {
        if (p2pBusy) return
        // The old group closing as the new one comes up (seen: "Wi-Fi Direct ended" 0.2 s after "Group ready").
        if (now() - p2pDoneAt < 3000 && hosting) { Dbg.log("p2p", "old group's end reported just after the new one started: ignored"); return }
        joinedP2p = false; hosting = false; mine = null
        for (p in Core.peers.value) if (p.activeRoute == "direct" || Proto.routeOf(p.routeIp) == "direct") {
            val manual = p.manualRoute == "direct"
            p.routeIp = null; p.activeRoute = null; p.routeFactory = null
            p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
            // Picked by hand: set it up again, but at most once a minute and never in the middle of a test.
            val redo = manual && p.plat == "android" && !SpeedState.running.value && now() - lastRedo > 60_000
            p.add(InfoEvent(if (redo) "Wi-Fi Direct ended; setting it up again…" else "Wi-Fi Direct ended"))
            if (redo) { lastRedo = now(); kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(3000); PhoneSwitch.setManual(p, "direct") } }
        }
        Core.publish()
    }

    /**
     * Joins another phone's Wi-Fi Direct group with Android's Wi-Fi Direct connect (Android 10+: no prompt). This phone
     * stays on its normal Wi-Fi. One try, within the time budget. Returns the group owner's address.
     */
    fun joinP2p(ssid: String, pass: String): String {
        if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("joining Wi-Fi Direct needs Android 10 or newer on this phone")
        val (m, c) = ensure()
        p2pBusy = true
        try {
            // A phone can't host one group and join another: close ours first.
            if (hosting || joinedP2p) { hosting = false; joinedP2p = false; removeGroupAndWait(m, c) }
            val cfg = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(pass).enablePersistentMode(false).build()
            try {
                val f = CompletableFuture<Int>()
                m.connect(c, cfg, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { f.complete(-1) }
                    override fun onFailure(reason: Int) { f.complete(reason) }
                })
                val r = Budget.await(f, 10_000) ?: throw IllegalStateException(if (Budget.stopped) "stopped" else "no answer from Android in time")
                if (r != -1) throw IllegalStateException("Wi-Fi Direct connect failed (" + when (r) { 0 -> "internal error"; 1 -> "not supported"; 2 -> "Wi-Fi Direct is busy"; else -> "code $r" } + ")")
                joinedP2p = true
                // v0.2.0: the joining phone gets at least 20 s for its address (the S9 needed 11 s; the first try had
                // 6 s), and the log says what Android reported while waiting.
                val t0 = now()
                val until = t0 + maxOf(20_000L, Budget.cap(24_000))
                var seen = ""
                while (now() < until && !Budget.stopped) {
                    val inf = CompletableFuture<android.net.wifi.p2p.WifiP2pInfo?>()
                    m.requestConnectionInfo(c) { inf.complete(it) }
                    val i = try { inf.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
                    val gip = i?.groupOwnerAddress?.hostAddress
                    val mineNow = gip?.let { ipNear(it) }
                    val st = "group formed: ${i?.groupFormed ?: "?"} · owner ${gip ?: "none yet"} · this phone ${mineNow ?: v4s().filter { it.first.startsWith("p2p") }.joinToString("/") { it.second }.ifEmpty { "no address yet" }}"
                    if (st != seen) { seen = st; Dbg.log("p2p", "${(now() - t0) / 1000} s: $st") }
                    // Any address on our side of the group counts (newer phones don't use 192.168.49.x).
                    if (i != null && i.groupFormed && !i.isGroupOwner && gip != null && mineNow != null) {
                        Proto.learn(gip, "direct")
                        Dbg.log("p2p", "joined $ssid: owner $gip, us $mineNow · address after ${SpeedState.fmt((now() - t0) / 1000.0)} s")
                        return gip
                    }
                    Thread.sleep(300)
                }
                Dbg.log("p2p", "no address after ${(now() - t0) / 1000} s")
                throw IllegalStateException("joined the group but got no address in time")
            } catch (e: Exception) {
                Dbg.log("p2p", "join $ssid failed: ${e.message}")
                joinedP2p = false
                try { m.cancelConnect(c, null) } catch (_: Exception) {}
                removeGroupAndWait(m, c)
                throw e
            }
        } finally { p2pBusy = false }
    }

    /** When this phone last cancelled a join or removed a group (Android needs a moment after that). */
    @Volatile var lastP2pEnd = 0L

    fun leaveP2p() {
        if (!joinedP2p) return
        joinedP2p = false
        val (m, c) = ensure()
        p2pBusy = true
        try { try { m.cancelConnect(c, null) } catch (_: Exception) {}; removeGroupAndWait(m, c) } finally { p2pBusy = false; lastP2pEnd = now() }
    }

    /** Closes the group this phone hosts, and forgets the routes that used it. */
    fun removeP2p() {
        val had = hosting || mine != null
        hosting = false
        val m = mgr; val c = ch
        if (m != null && c != null) { p2pBusy = true; try { removeGroupAndWait(m, c) } finally { p2pBusy = false; lastP2pEnd = now() } }
        for (p in Core.peers.value) if (Proto.routeOf(p.routeIp) == "direct" && !joinedP2p) { p.routeIp = null; p.routeFactory = null; if (p.activeRoute == "direct") p.activeRoute = null }
        if (!joinedP2p) Proto.forget("direct")
        if (had) SpeedState.line("Wi-Fi Direct group removed")
    }

    // ---------------- joining a network as ordinary Wi-Fi ----------------
    /** A network joined as ordinary Wi-Fi: sockets bound to it, and the host's address (its gateway). */
    class Joined(val factory: SocketFactory, val network: Network? = null, val gateway: String? = null, val myIp: String? = null, val leave: () -> Unit)

    /**
     * Every Windows hotspot is 192.168.137.1: when Android hides the network's name, ask who answers. Another PC →
     * this hotspot isn't used. An older Velox that doesn't say is trusted (as before).
     */
    fun checkWho(p: Peer, ip: String, factory: javax.net.SocketFactory?) {
        val id = ApkShare.whoIs(ip, factory)
        when {
            id == null -> Dbg.log("join", "$ip doesn't say who it is (older Velox): trusting it")
            id == p.id -> Dbg.log("join", "$ip is ${p.name}: the right PC")
            else -> {
                val other = Core.peers.value.firstOrNull { it.id == id }?.name ?: "another device"
                wrongHotspot = other
                throw IllegalStateException("this phone is on $other's hotspot, not ${p.name}'s")
            }
        }
    }

    /** Android's answer to "Save this network?": 0 saved, 1 failed, 2 already saved, -1 closed (Cancel). */
    @Volatile var saveAnswer: java.util.concurrent.CompletableFuture<Int>? = null

    /**
     * Save first (v0.1.24): Android's "Save this network?" (Android 11+, Velox on screen). Saving hands the network to
     * Android's own Wi-Fi, which joins it at once with a fresh scan (the Nubia's stale scan list doesn't matter).
     * 10 s for an answer; "already saved" → 5 s to see whether Android joins by itself; Cancel or no answer → null,
     * and the automatic way goes on (the prompt is left as it is).
     */
    private fun saveFirst(ssid: String, pass: String, pc: Boolean, before: Set<String>): Joined? {
        val hook = saveNetworkHook ?: return null
        if (Build.VERSION.SDK_INT < 30 || !Alerts.foreground) return null
        val answer = java.util.concurrent.CompletableFuture<Int>()
        saveAnswer = answer
        val opened = try {
            val sg = android.net.wifi.WifiNetworkSuggestion.Builder().setSsid(ssid).setWpa2Passphrase(pass).build()
            hook(android.content.Intent(android.provider.Settings.ACTION_WIFI_ADD_NETWORKS)
                .putParcelableArrayListExtra(android.provider.Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(sg)))
        } catch (e: Exception) { Dbg.log("join", "save network: ${e.message}"); false }
        if (!opened) { saveAnswer = null; return null }
        Dbg.log("join", "asked Android to save $ssid (Save this network?)")
        SpeedState.line("Tap Save on Android's prompt to join $ssid · automatic in 10 s")
        patientHook?.invoke()
        var until = now() + 10_000
        var said = false
        try {
            while (now() < until && !Budget.stopped) {
                alreadyOn(ssid, pc)?.let { Thread.sleep(600); return it }
                wifiNets().firstOrNull { Proto.net(it.ip) !in before }?.let { Thread.sleep(600); return bound(it, "joined after Save") }
                if (!said && answer.isDone) {
                    said = true
                    val code = answer.getNow(-1)
                    Dbg.log("join", "Save network: Android answered " + when (code) { 0 -> "saved"; 2 -> "already saved"; 1 -> "couldn't save"; else -> "closed" })
                    when (code) {
                        0 -> until = now() + 8_000            // saved: Android joins in a moment
                        2 -> { Dbg.log("join", "already saved: giving Android 5 s to join it by itself"); until = now() + 5_000 }
                        else -> return null                   // Cancel / failed: the automatic way, now
                    }
                }
                Thread.sleep(400)
            }
            Dbg.log("join", "Save network: not joined in time; trying the automatic way")
            return null
        } finally { saveAnswer = null }
    }

    /** Set by the app's screen while it's open: shows Android's "Save this network?" prompt. True if it opened. */
    @Volatile var saveNetworkHook: ((android.content.Intent) -> Boolean)? = null

    /** Set while the phone needs the user to join a network by hand (Android's join screen failed). */
    val manualJoin = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)

    private fun cm() = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private fun v4(lp: LinkProperties?) = lp?.linkAddresses?.map { it.address }?.filterIsInstance<java.net.Inet4Address>()?.firstOrNull()?.hostAddress

    /** The host of a network we joined: its DHCP server or gateway (what Feem and Zapya use too). */
    fun gatewayOf(lp: LinkProperties?): String? {
        if (lp == null) return null
        if (Build.VERSION.SDK_INT >= 30) lp.dhcpServerAddress?.hostAddress?.let { if (it != "0.0.0.0") return it }
        lp.routes.mapNotNull { it.gateway }.filterIsInstance<java.net.Inet4Address>().firstOrNull { !it.isAnyLocalAddress }?.hostAddress?.let { return it }
        return v4(lp)?.let { Proto.net(it) + "1" }
    }

    private data class WNet(val net: Network, val ip: String, val gw: String?)
    private fun wifiNetsPublic(): List<String> = wifiNets().mapNotNull { it.gw }
    private fun wifiNets(): List<WNet> = try {
        cm().allNetworks.mapNotNull { n ->
            val caps = cm().getNetworkCapabilities(n) ?: return@mapNotNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@mapNotNull null
            val lp = cm().getLinkProperties(n)
            val ip = v4(lp) ?: return@mapNotNull null
            WNet(n, ip, gatewayOf(lp))
        }
    } catch (_: Exception) { emptyList() }

    private fun bound(w: WNet, how: String): Joined {
        Dbg.log("join", "$how: on ${w.ip}, host ${w.gw}")
        return Joined(w.net.socketFactory, w.net, w.gw, w.ip) {}
    }

    /**
     * This phone's own (system) hotspot address while you have it on, e.g. sharing its Wi-Fi; null if it's off.
     * Not Velox's own small hotspot or group, and not a network this phone joined.
     */
    fun ownApIp(): String? = try {
        if (PhoneHotspot.hosting) null else {
            val joined = wifiNets().map { it.ip }.toSet()
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")) }
                .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().mapNotNull { it.hostAddress }
                .firstOrNull { it !in joined && !it.startsWith("192.168.49.") && !it.startsWith("192.168.137.") && !it.startsWith("169.254.") }
        }
    } catch (_: Exception) { null }

    /** The name of a Wi-Fi network this phone is on ("" when Android hides it). */
    fun ssidOf(n: Network, only: Boolean): String {
        if (Build.VERSION.SDK_INT >= 29) try {
            val wi = cm().getNetworkCapabilities(n)?.transportInfo as? android.net.wifi.WifiInfo
            val s = wi?.ssid?.trim('"') ?: ""
            if (s.isNotBlank() && s != "<unknown ssid>") return s
        } catch (_: Exception) {}
        return if (only) Beacon.wifiSsid() else ""
    }

    /** Set when the phone was on another PC's hotspot (every Windows hotspot is 192.168.137.1): shown in the reason. */
    @Volatile var wrongHotspot: String? = null

    /**
     * Already on it? Matched by the network's NAME: every Windows hotspot uses 192.168.137.1, so the address alone
     * can't tell this PC's hotspot from another PC's. A name Android hides is trusted only with nothing better to go on.
     */
    /** This phone's ordinary Wi-Fi is already on [ssid] (a phone's group): that link can be used as it is. */
    fun onGroupAsWifi(ssid: String): Joined? = if (Beacon.wifiSsid() == ssid) alreadyOn(ssid, false) else null

    private fun alreadyOn(ssid: String, pc: Boolean): Joined? {
        val nets = wifiNets()
        if (pc) for (w in nets.filter { it.ip.startsWith("192.168.137.") }) {
            val name = ssidOf(w.net, nets.size == 1)
            when {
                name == ssid -> return bound(w, "already on the PC hotspot $ssid")
                name.isEmpty() -> return bound(w, "on a PC hotspot (Android hides its name; hoping it's $ssid)")
                else -> { if (wrongHotspot != name) Dbg.log("join", "on another PC's hotspot ($name), not $ssid: not using it"); wrongHotspot = name }
            }
        }
        if (Beacon.wifiSsid() == ssid) nets.firstOrNull { cm().getNetworkCapabilities(it.net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == false || nets.size == 1 }
            ?.let { return bound(it, "already on $ssid") }
        return null
    }

    /** Waits for the user to join [ssid] in Wi-Fi settings: a Wi-Fi network that wasn't there before is the one. */
    /**
     * Set while a route switch (Auto or picked by hand) asks the user to join through the Wi-Fi pop-up: called once
     * the pop-up is up, so the PC waits for the answer instead of its usual time limit. Null: a speed test.
     */
    @Volatile var patientHook: (() -> Unit)? = null
    @Volatile private var panelAt = 0L

    fun screenOn(): Boolean = try {
        (Core.ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
    } catch (_: Exception) { true }

    fun canOverlay(): Boolean = Build.VERSION.SDK_INT < 23 || try { android.provider.Settings.canDrawOverlays(Core.ctx) } catch (_: Exception) { false }

    /** The Wi-Fi pop-up (Android 10+) or, on Android 8–9, the Wi-Fi settings page. */
    fun wifiPanelIntent(): android.content.Intent =
        android.content.Intent(if (Build.VERSION.SDK_INT >= 29) android.provider.Settings.Panel.ACTION_WIFI else android.provider.Settings.ACTION_WIFI_SETTINGS)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    /** v0.2.1: coming back to Velox while the join pop-up waits is fine (the pop-up is there): nothing to do. */
    fun onAppResumed() {}

    /** The network this phone is on now, by name, if Android tells (it needs Location). */
    @Suppress("DEPRECATION")
    fun currentSsid(): String? = try {
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wm.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
    } catch (_: Exception) { null }

    /** The pop-up's line under the name: what the phone is on now, when it's the wrong one. */
    val joinNote = kotlinx.coroutines.flow.MutableStateFlow("")

    /**
     * The join pop-up (v0.2.1, owner's design): the network to join, big, with its password, [Open Wi-Fi] and one button
     * (Skip in a test, Cancel otherwise). No countdown and nothing "failed" while it's open: the test's clock is held,
     * Wi-Fi going off and on (to make the phone scan again) is expected, and the moment this phone is on the right
     * network the pop-up closes by itself. Only Skip/Cancel (or Stop) ends it.
     */
    private fun waitManualJoin(ssid: String, pass: String, pc: Boolean, before: Set<String>): Joined {
        val patient = patientHook
        manualJoin.value = ssid to pass
        joinNote.value = ""
        Dbg.log("join", "asking you to join $ssid (pop-up, no countdown)")
        if (SpeedState.running.value) SpeedState.line("Join $ssid to test this route (waiting for you, no countdown)")
        val other = joinPeer ?: SpeedState.testingWith() ?: SpeedState.helping?.id
        fun tell(on: Boolean) = Core.peers.value.firstOrNull { it.id == other }?.let { Core.send(it, Proto.obj("t" to "join_wait", "ssid" to ssid, "on" to on)) }
        tell(true)
        panelAt = 0L
        if (Alerts.foreground || canOverlay()) try {
            Core.ctx.startActivity(wifiPanelIntent()); panelAt = now()
        } catch (e: Exception) { Dbg.log("join", "Wi-Fi pop-up: ${e.message}") }
        Alerts.askToJoin(ssid, pc)
        patient?.invoke()
        try {
            var lastNote = ""
            while (!Budget.stopped) {
                alreadyOn(ssid, pc)?.let { Thread.sleep(800); Dbg.log("join", "joined $ssid"); return it }
                wifiNets().firstOrNull { Proto.net(it.ip) !in before && (!pc || it.ip.startsWith("192.168.137.")) }?.let { Thread.sleep(800); return bound(it, "joined by hand") }
                if (manualJoin.value == null) throw UserSkipped(if (SpeedState.running.value) "skipped by you" else "cancelled by you")
                // On the wrong network (not just Wi-Fi switching): say so in the pop-up, keep waiting.
                val on = if (Radios.wifiOn()) currentSsid() else null
                val note = when {
                    !Radios.wifiOn() -> "Wi-Fi is off. Turn it back on to see $ssid."
                    on != null && on != ssid -> "You're on $on. This needs $ssid."
                    else -> ""
                }
                if (note != lastNote) { lastNote = note; joinNote.value = note }
                Budget.hold()
                Thread.sleep(700)
            }
            throw UserSkipped("stopped")
        } finally {
            manualJoin.value = null; joinNote.value = ""; panelAt = 0L; Alerts.doneJoining()
            tell(false)
        }
    }

    /** The other device is waiting for its user to join this device's network: (peer id, network). */
    val remoteJoin = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)

    fun onRemoteJoin(p: Peer, ssid: String, on: Boolean) {
        if (!on) { if (remoteJoin.value?.first == p.id) remoteJoin.value = null; return }
        remoteJoin.value = p.id to ssid
        SpeedState.line("Waiting for ${p.name} to join $ssid… (no countdown)")
        // Our side of the test waits too: its clock is held while the other device's pop-up is open.
        kotlin.concurrent.thread(isDaemon = true) {
            while (remoteJoin.value?.first == p.id) { Budget.hold(); Thread.sleep(700) }
        }
    }

    /** Skip from this device: ends the wait on both. */
    fun skipJoin() {
        manualJoin.value = null
        remoteJoin.value?.let { (id, _) -> Core.peers.value.firstOrNull { it.id == id }?.let { Core.send(it, Proto.obj("t" to "join_skip")) } }
        remoteJoin.value = null
    }

    /** The other device in the join being waited for (it shows "Waiting for … to join" and can Skip too). */
    @Volatile var joinPeer: String? = null

    /**
     * Joins a hotspot (the PC's when [pc], or a phone's hotspot or group) as ordinary Wi-Fi, without touching saved
     * networks. Android's join screen first; if it fails (twice on this phone, it's skipped from then on) the user is
     * asked to join by hand when [allowManual]. Every socket to it is bound to that network.
     */
    fun joinWifi(ssid: String, pass: String, pc: Boolean = true, @Suppress("UNUSED_PARAMETER") allowManualAsked: Boolean = true): Joined {
        // v0.2.1: the join pop-up is offered everywhere (owner's rule): never a silent "needs you to join by hand".
        val allowManual = true
        wrongHotspot = null
        alreadyOn(ssid, pc)?.let { return it }
        // Wi-Fi is switching networks right now (on, but on none): wait for it to land before judging (up to 8 s).
        if (pc && Radios.wifiOn() && wifiNets().isEmpty()) {
            Dbg.log("join", "Wi-Fi is switching: waiting for it to settle")
            val until = now() + Budget.cap(8_000)
            while (now() < until && !Budget.stopped && wifiNets().isEmpty()) Thread.sleep(300)
            alreadyOn(ssid, pc)?.let { return it }
        }
        val before = wifiNets().map { Proto.net(it.ip) }.toSet()
        // "Save this network?" is only for a PC's hotspot: a saved phone group makes this phone's Wi-Fi jump onto
        // it whenever it appears (and fight the real Wi-Fi Direct join), as with DIRECT-vx-SK4D in v0.1.23.
        if (allowManual && pc && !ssid.startsWith("DIRECT-")) saveFirst(ssid, pass, pc, before)?.let { return it }
        val prefs = Core.ctx.prefs()
        // Only Android's own "couldn't join" counts (not our time limits or a cancelled prompt). New key: old
        // counts from v0.1.9 (which counted our own time-outs) start again from zero.
        // v0.2.0: counted per network (a sticky phone-wide count skipped a real join), reset after updates.
        val jk = "jf_" + ssid
        val fails = prefs.getInt(jk, 0)
        if (Build.VERSION.SDK_INT >= 29 && fails >= 2) {
            if (!allowManual) throw IllegalStateException("this phone needs you to join by hand: test this route on its own")
            return waitManualJoin(ssid, pass, pc, before)
        }
        // Picked by hand (or a test of this route alone): if this phone can't see the network, go straight to
        // Android's Wi-Fi panel (system scans always see it; some phones never refresh the list for apps).
        var pre: android.net.wifi.ScanResult? = null
        var scanned = false
        if (Build.VERSION.SDK_INT >= 29 && allowManual) {
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            pre = findInScan(ssid, wm); scanned = true
            if (pre == null) { Dbg.log("join", "can't see $ssid: opening the Wi-Fi panel to join it by hand"); return waitManualJoin(ssid, pass, pc, before) }
        }
        try {
            val j = joinWifiSpecifier(ssid, pass, before, pre, scanned)
            prefs.edit().remove(jk).apply()
            return j
        } catch (e: Exception) {
            if (Budget.stopped || e is NotSeen) throw e
            if (Build.VERSION.SDK_INT >= 29) {
                // Refused or timed out, both count (a timeout is what the Nubia does every time): after 2, this
                // phone skips Android's join screen and goes straight to "Save this network?" / the Wi-Fi pop-up.
                if (e !is UserSkipped) prefs.edit().putInt(jk, fails + 1).apply()
                Dbg.log("join", "Android's join screen failed (${e.message}); failures with $ssid: ${fails + 1}")
                if (allowManual && !Budget.over()) return waitManualJoin(ssid, pass, pc, before)
            }
            throw e
        }
    }

    @Volatile private var boundTo: Network? = null

    /**
     * Finds a way to reach [ip] over a joined network: through the network itself, or (second way) by sending all of
     * Velox through it for a while, when a side connection gets an address but carries nothing. Null: neither works.
     */
    fun reachVia(jn: Joined, ip: String): SocketFactory? {
        var why = Speed.probe(ip, jn.factory)
        var n = 1
        while (why != null && n < 4 && !Budget.over()) { Budget.sleep(1000); why = Speed.probe(ip, jn.factory); n++ }
        if (why == null) return jn.factory
        Dbg.log("join", "no answer from $ip over the side connection ($why); trying the whole app on it")
        val net = jn.network ?: return null
        return try {
            if (cm().bindProcessToNetwork(net)) {
                boundTo = net
                val why2 = Speed.probe(ip)
                if (why2 == null) { Dbg.log("join", "works with the whole app on it"); SocketFactory.getDefault() }
                else { Dbg.log("join", "still no answer ($why2)"); unbind(); null }
            } else null
        } catch (e: Exception) { Dbg.log("join", "bind: ${e.message}"); unbind(); null }
    }

    /** Back to the normal network for the whole app (after the second way). */
    fun unbind() { if (boundTo != null) { try { cm().bindProcessToNetwork(null) } catch (_: Exception) {}; boundTo = null } }

    /** True once this phone has joined [ssid] through Android's prompt (no prompt needed any more). */
    fun approved(ssid: String) = Core.ctx.prefs().getBoolean("hs_ok_$ssid", false)

    /** Scans until [ssid] shows up (up to ~10 s, within the time left). Null if it never does. */
    @Suppress("DEPRECATION")
    private fun findInScan(ssid: String, wm: WifiManager): android.net.wifi.ScanResult? {
        fun look() = try { wm.scanResults.filter { (if (Build.VERSION.SDK_INT >= 33) it.wifiSsid?.toString()?.trim('"') else it.SSID) == ssid }.maxByOrNull { it.level } } catch (_: SecurityException) { null }
        look()?.let { return it }
        val until = now() + Budget.cap(6_000)
        var asked = 0L; var allowed = 0; var refused = 0
        while (now() < until && !Budget.stopped) {
            if (now() - asked > 2500) {
                asked = now()
                if (try { wm.startScan() } catch (_: Exception) { false }) allowed++ else refused++
                // Android refuses scans to an app that isn't on screen: waiting gains nothing, go on at once.
                if (refused > 0 && allowed == 0 && !Alerts.foreground) break
            }
            Thread.sleep(400)
            look()?.let { return it }
        }
        // What the scan saw, so the log names the cause (Android rationing scans, Location off, old results).
        try {
            val all = wm.scanResults
            val newest = all.maxOfOrNull { it.timestamp } ?: 0L
            val ageS = if (newest > 0) (android.os.SystemClock.elapsedRealtime() * 1000 - newest) / 1_000_000 else -1
            val lm = Core.ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val loc = if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else true
            Dbg.log("wifi", "scan: Android allowed $allowed, refused $refused; ${all.size} networks, newest ${ageS}s old; Location ${if (loc) "on" else "OFF"}; on screen: ${Alerts.foreground}")
        } catch (e: Exception) { Dbg.log("wifi", "scan details: ${e.message}") }
        return null
    }

    private fun joinWifiSpecifier(ssid: String, pass: String, before: Set<String>, pre: android.net.wifi.ScanResult? = null, scanned: Boolean = false): Joined {
        val ctx = Core.ctx
        val cm = cm()
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (Build.VERSION.SDK_INT >= 29) {
            // Android shows its "connect to device" prompt only to the app on screen. If Velox is in the background
            // (you're holding the other phone), ask you to tap first, then ask Android.
            if (!Alerts.foreground) {
                Dbg.log("wifi", "not on screen: asking to tap before joining $ssid")
                Alerts.askToOpen("Tap to connect", "Velox needs to be on screen to join $ssid")
                val until = now() + Budget.cap(20_000)
                while (!Alerts.foreground && now() < until && !Budget.stopped) Thread.sleep(200)
                Alerts.doneAsking()
                if (Alerts.foreground) Thread.sleep(500) else Dbg.log("wifi", "still in the background; Android may not show its prompt")
            }
            // Look first, then ask: wait until this phone actually sees the network, then ask Android for exactly
            // that one (its radio address and its real security type). Asking too early, or for WPA2 when it's WPA3,
            // leaves Android's prompt spinning on "Searching for device…" even though the network is right there.
            // An empty scan never blocks: Android may still find it (we just can't pin the exact one).
            val seen = if (scanned) pre else findInScan(ssid, wm)
            val sb = WifiNetworkSpecifier.Builder().setSsid(ssid)
            if (seen == null) {
                Dbg.log("wifi", "can't see $ssid in a scan; asking Android anyway")
                sb.setWpa2Passphrase(pass)
            } else {
                val caps = seen.capabilities ?: ""
                val sae = caps.contains("SAE") && !caps.contains("PSK")
                Dbg.log("wifi", "sees $ssid: ${seen.BSSID} · ${seen.frequency} MHz · $caps · ${seen.level} dBm")
                try { sb.setBssid(android.net.MacAddress.fromString(seen.BSSID)) } catch (_: Exception) {}
                if (sae) sb.setWpa3Passphrase(pass) else sb.setWpa2Passphrase(pass)
            }
            val spec = sb.build()
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec).build()
            val f = CompletableFuture<Network>()
            val wantMs = Budget.cap(45_000).coerceAtLeast(1000)
            var askedAt = now()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { f.complete(network) }
                // Android also calls this when our own time limit runs out: only an early one is a real refusal.
                override fun onUnavailable() {
                    val early = now() - askedAt < wantMs - 1500
                    f.completeExceptionally(if (early) JoinRefused("Android couldn't join $ssid") else IllegalStateException("Android didn't join $ssid in time"))
                }
                override fun onLost(network: Network) { RouteSwitch.lost(); PhoneHotspot.lost() }
            }
            val wait = wantMs
            askedAt = now()
            cm.requestNetwork(req, cb, wait.toInt())
            val leave: () -> Unit = { try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {} }
            Budget.onStop(leave)
            SpeedState.line("Joining $ssid… (approve Android's prompt if it shows)")
            val got: Network? = try { Budget.await(f, wait + 1000) } catch (e: Exception) {
                leave()
                val c = if (e is JoinRefused) e else e.cause
                if (c is JoinRefused) throw c
                throw IllegalStateException(c?.message ?: e.message ?: "Could not join $ssid")
            }
            val net = got ?: run {
                leave()
                if (Budget.stopped) throw IllegalStateException("stopped")
                // Never seen and never joined: the hotspot probably isn't on the air (the host restarts it).
                if (seen == null) throw NotSeen("this phone can't see $ssid")
                throw IllegalStateException("Android didn't join $ssid in time")
            }
            // Wait for an address on it, then read the host's address from the network itself.
            var lp = cm.getLinkProperties(net)
            val until = now() + 4000
            while (v4(lp) == null && now() < until) { Thread.sleep(200); lp = cm.getLinkProperties(net) }
            val gw = gatewayOf(lp); val my = v4(lp)
            Dbg.log("join", "joined $ssid: us $my, host $gw")
            // Android remembers the approval from now on: next time it joins without asking.
            Core.ctx.prefs().edit().putBoolean("hs_ok_$ssid", true).apply()
            return Joined(net.socketFactory, net, gw, my, leave)
        } else {
            val prev = wm.connectionInfo?.networkId ?: -1
            val conf = WifiConfiguration().apply { SSID = "\"$ssid\""; preSharedKey = "\"$pass\"" }
            val id = wm.addNetwork(conf)
            wm.disconnect(); wm.enableNetwork(id, true); wm.reconnect()
            val leave: () -> Unit = {
                try { wm.removeNetwork(id); if (prev != -1) wm.enableNetwork(prev, true); wm.reconnect() } catch (_: Exception) {}
            }
            val until = now() + Budget.cap(25_000)
            while (now() < until && !Budget.stopped) {
                wifiNets().firstOrNull { Proto.net(it.ip) !in before || wm.connectionInfo?.ssid == "\"$ssid\"" }?.let {
                    Thread.sleep(800)
                    return Joined(it.net.socketFactory, it.net, it.gw, it.ip, leave)
                }
                Thread.sleep(400)
            }
            leave()
            throw IllegalStateException("couldn't join $ssid in time")
        }
    }

    /** Joins the PC's hotspot, measures, reports back, and leaves (the PC's route race). */
    fun joinHotspotAndTest(p: Peer, j: JSONObject) {
        val ssid = j.getString("ssid"); val pass = j.getString("pass")
        val deep = j.optBoolean("deep")
        val own = !Budget.active
        if (own) Budget.start(j.optLong("ms", 40_000))
        var joined: Joined? = null
        var ip = j.optString("ip", "192.168.137.1")
        var result = Proto.obj("t" to "hotspot_result", "ok" to false)
        SpeedState.helping = p
        try {
            SpeedState.line("Joining the PC hotspot $ssid…")
            RouteSwitch.leaveLeftovers()
            // The password card and the Wi-Fi pop-up in every test too (the RM11 can only join that way).
            joined = joinWifi(ssid, pass, pc = true, allowManualAsked = true)
            joined.gateway?.takeIf { it.startsWith("192.168.137.") }?.let { ip = it }
            val factory = reachVia(joined, ip) ?: throw IllegalStateException("joined, but the PC doesn't answer on $ip")
            checkWho(p, ip, factory)
            SpeedState.line("Joined. Measuring the hotspot route…")
            Speed.peerStrong = true   // a PC
            val rtt = Speed.tcpRttMs(ip, factory)
            val (up, down, bestN) = Speed.measure(ip, "hotspot", deep, "Hotspot", factory, p.id)
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val kept = Build.VERSION.SDK_INT >= 31 && try { wm.isStaConcurrencyForLocalOnlyConnectionsSupported } catch (_: Exception) { false }
            result = Proto.obj("t" to "hotspot_result", "ok" to (up > 0 || down > 0), "up" to up, "down" to down, "rtt" to rtt,
                "streams" to bestN, "keptWifi" to kept, "freq" to Platform.linkInfo().optInt("freq"), "rid" to java.util.UUID.randomUUID().toString())
            SpeedState.line("Hotspot: up ${SpeedState.mb(up)} / down ${SpeedState.mb(down)} (best with $bestN streams)")
            // v0.2.0: the result goes to the PC BEFORE leaving its hotspot, and again once back on the router (the
            // PC keeps the first that arrives): the phone hung ~1 min on "No result in time" before.
            val sent = Core.oneShot(ip, result, factory)
            Dbg.log("test", "hotspot result sent over the hotspot: ${if (sent) "yes" else "no"}")
        } catch (e: Exception) {
            val hint = wrongHotspot?.let { " · this phone was on another PC's hotspot ($it): in Wi-Fi settings, forget it or turn off its auto-connect" } ?: ""
            result = Proto.obj("t" to "hotspot_result", "ok" to false, "reason" to (e.message ?: e.toString()) + hint, "notseen" to (e is NotSeen))
            SpeedState.line("Hotspot route failed: ${result.optString("reason")}")
        } finally { if (own) Budget.finish(); SpeedState.helping = null }
        unbind()
        joined?.leave()
        // Back on the router: send it (again) there; the PC keeps the first copy.
        if (Core.awaitControl(p, 15_000)) Core.send(p, result)
        else Dbg.log("test", "couldn't send the hotspot result again: no connection back yet")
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
        if (p.plat != "windows") return false
        val manual = p.manualRoute != null
        // A route picked by hand is set up before every transfer, whatever its size (the golden rule).
        if (!manual) {
            if (bytes < ASK) return false
            if (p.activeRoute != null) return false
            if (!Core.ctx.prefs().getBoolean("auto_route", true)) return false
        } else if (p.activeRoute != null && p.activeRoute == p.manualRoute) return true
        var force = ""
        repeat(10) {
            val f = CompletableFuture<JSONObject>()
            Core.pending["route:" + p.id] = f
            if (!Core.send(p, Proto.obj("t" to "route_want", "bytes" to bytes, "force" to force))) { Core.pending.remove("route:" + p.id); return false }
            // A speed test or a Wi-Fi pop-up can take a while: up to 4 minutes for the PC's answer.
            val r = try { f.get(240, TimeUnit.SECONDS) } catch (_: Exception) { null }
            Core.pending.remove("route:" + p.id)
            RouteAsk.endPcSetup()
            when (r?.optString("t")) {
                "route_active" -> { Core.awaitControl(p, 10_000); return true }
                "route_ask" -> {
                    // The route you picked can't be set up: the PC sent the choices; nothing is sent until you answer.
                    val (text, opts) = RouteAsk.fromJson(r)
                    force = RouteAsk.ask(p, text, opts)
                    if (force == "cancel") throw RouteCancelled()
                }
                "route_abort" -> throw RouteCancelled()
                else -> return false
            }
        }
        return false
    }

    /** A running transfer's switch the user agreed to: asks the PC to move to [route] now. True if it's up. */
    fun force(p: Peer, route: String): Boolean {
        val f = CompletableFuture<JSONObject>()
        Core.pending["route:" + p.id] = f
        if (!Core.send(p, Proto.obj("t" to "route_want", "bytes" to 0L, "force" to route))) { Core.pending.remove("route:" + p.id); return false }
        val r = try { f.get(240, TimeUnit.SECONDS) } catch (_: Exception) { null }
        Core.pending.remove("route:" + p.id)
        if (r?.optString("t") != "route_active") return false
        Core.awaitControl(p, 10_000)
        return true
    }

    /** The switch the PC is leading right now (its id); a cancelled one is never adopted. */
    @Volatile private var sid = ""
    @Volatile private var cancelled = ""

    /** The PC (the leader) gave up on a switch: stop it here and never adopt it. */
    fun cancel(p: Peer, j: JSONObject) {
        val s = j.optString("sid")
        cancelled = s
        Dbg.log("route", "PC cancelled switch $s")
        if (s == sid) Budget.stopRun(runOf[s])
    }
    private val runOf = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** The PC asks this phone to join a route it set up. The PC leads: this phone only follows. */
    fun join(p: Peer, j: JSONObject) {
        val route = j.optString("route")
        val ip = j.optString("ip")
        val s = j.optString("sid")
        sid = s
        try {
            if (route == "hotspot") {
                val ssid = j.getString("ssid")
                p.add(InfoEvent("Switching to the PC hotspot for a faster transfer…"))
                // Drop anything left over from an earlier switch, then join.
                joined?.leave(); joined = null
                val own = !Budget.active
                if (own) Budget.start(j.optLong("ms", 60_000))
                Budget.handle()?.let { runOf[s] = it }
                // Auto may ask too (agreed in v0.1.16): if this phone can't see the hotspot, the Wi-Fi pop-up shows and
                // the PC waits for the answer. Closing it, or the screen being off, moves on to the next route at once.
                Routes.patientHook = { Core.send(p, Proto.obj("t" to "route_wait", "sid" to s)) }
                val jn = try { Routes.joinWifi(ssid, j.getString("pass"), allowManualAsked = true) } finally { Routes.patientHook = null; runOf.remove(s); if (own) Budget.finish() }
                if (s.isNotEmpty() && cancelled == s) {
                    // The PC moved on while we were joining: don't adopt a switch nobody leads any more.
                    jn.leave(); Dbg.log("route", "joined after the PC gave up; leaving"); return
                }
                joined = jn; peer = p
                p.routeIp = jn.gateway?.takeIf { it.startsWith("192.168.137.") } ?: ip.ifEmpty { "192.168.137.1" }
                p.routeFactory = Routes.reachVia(jn, p.routeIp!!) ?: throw IllegalStateException("joined, but the PC doesn't answer")
                Routes.checkWho(p, p.routeIp!!, p.routeFactory)
                p.activeRoute = "hotspot"
                // Move the control connection onto the hotspot.
                val c = Proto.connect(p.routeIp!!, Proto.KIND_CONTROL, null, p.routeFactory ?: jn.factory)
                val cc = ControlConn(c, outgoing = true)
                cc.send(Core.hello())
                kotlin.concurrent.thread(isDaemon = true) { cc.loop() }
            } else if (route == "direct") {
                // The group is already up (p2p_create); the PC dials us on 192.168.49.1.
                p.activeRoute = "direct"; peer = p
            }
        } catch (e: Exception) {
            if (s.isNotEmpty() && cancelled == s) { clear(p); return }
            val hint = Routes.wrongHotspot?.takeIf { route == "hotspot" }?.let { " · this phone was on another PC's hotspot ($it): in Wi-Fi settings, forget it or turn off its auto-connect" } ?: ""
            if (e is UserSkipped) p.add(InfoEvent("Not joining the hotspot (${e.message}); going on without it"))
            else p.add(InfoEvent("Route switch failed (${e.message})$hint; staying on the router"))
            clear(p)
            Core.send(p, Proto.obj("t" to "route_failed", "reason" to (e.message ?: "join failed"), "sid" to s, "notseen" to (e is NotSeen), "declined" to (e is UserSkipped)))
        }
    }

    fun onActive(p: Peer, j: JSONObject) {
        val r = j.optString("route")
        p.activeRoute = r
        if (r == "direct") {
            // Send to the PC's address on the group, never its router address: a PC on a cable stays reachable
            // there, and files would crawl through the router (seen: "via Wi-Fi Direct · 192.168.1.228", 10 MB/s).
            val mine = Routes.p2pIp()
            val ip = j.optString("ip").ifEmpty { null }
                ?: p.control?.remoteIp?.takeIf { mine != null && Proto.net(it) == Proto.net(mine) }
            if (ip != null) { Proto.learn(ip, "direct"); p.routeIp = ip; p.routeFactory = null; p.linkHow = "us" }
            Dbg.log("route", "PC on Wi-Fi Direct at ${ip ?: "unknown address"}")
        }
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
    fun hasLeftover() = joined != null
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
        Routes.unbind()
        joined?.leave(); joined = null
        p.routeIp = null; p.routeFactory = null; p.activeRoute = null
        p.control?.let { if (Proto.routeOf(it.remoteIp) != "router") it.close() }
    }
}

/** Android itself refused to join a network (its join screen failed): the only failure that counts. */
class JoinRefused(msg: String) : Exception(msg)

/** The network to join isn't on the air (as far as this phone can see): the host should restart it. */
class NotSeen(msg: String) : Exception(msg)
/** The user said no to the Wi-Fi pop-up (closed it, put the phone away): not a failure of the route. */
class UserSkipped(msg: String) : Exception(msg)
