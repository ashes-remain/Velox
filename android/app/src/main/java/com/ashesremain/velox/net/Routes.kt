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

    private fun rand(n: Int, chars: String) = (1..n).map { chars[Crypto.rnd.nextInt(chars.length)] }.joinToString("")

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
    /** A device was forgotten or blocked: it may know the old password, so there's a new one, under a new name (v0.2.4). */
    fun newCreds() { Core.ctx.prefs().edit().remove("grp_name").remove("grp_pass").apply() }

    fun creds() = myCreds()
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

    /** Is there a Wi-Fi Direct group on this phone right now? Null: Android didn't answer. */
    private fun groupUp(m: WifiP2pManager, c: WifiP2pManager.Channel): Boolean? {
        val f = CompletableFuture<Boolean>()
        return try {
            m.requestGroupInfo(c) { g ->
                if (g != null) f.complete(true) else m.requestConnectionInfo(c) { i -> f.complete(i?.groupFormed == true) }
            }
            f.get(2, TimeUnit.SECONDS)
        } catch (_: Exception) { null }
    }

    /**
     * v0.2.2: Wi-Fi Direct really is ready (switched on, and a search starts). Right after an install or a start it
     * isn't yet, and asking for a group then gives "internal error", which says nothing about what this phone can host.
     */
    fun p2pReady(ms: Long): Boolean {
        val (m, c) = ensure()
        val end = now() + ms
        while (now() < end) {
            try {
                val on = if (Build.VERSION.SDK_INT >= 29) {
                    val f = CompletableFuture<Int>(); m.requestP2pState(c) { f.complete(it) }
                    f.get(2, TimeUnit.SECONDS) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                } else true
                if (on) {
                    val s = CompletableFuture<Boolean>()
                    m.discoverPeers(c, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { s.complete(true) }
                        override fun onFailure(reason: Int) { s.complete(false) }
                    })
                    val ok = try { s.get(3, TimeUnit.SECONDS) } catch (_: Exception) { false }
                    if (ok) { try { m.stopPeerDiscovery(c, null) } catch (_: Exception) {}; Thread.sleep(700); return true }
                }
            } catch (_: Exception) {}
            Thread.sleep(1000)
        }
        return false
    }

    /** The Wi-Fi Direct group that's open on this phone right now, asked from Android (v0.2.5.4). [mine]: Velox made or joined it. */
    class Group(val name: String, val host: Boolean, val mine: Boolean)
    fun group(): Group? {
        val (m, c) = try { ensure() } catch (_: Exception) { return null }
        val g = groupInfo(m, c) ?: return null
        val n = g.networkName ?: ""
        return Group(n, g.isGroupOwner, ours(n, g.isGroupOwner))
    }
    /** The password Android has for this phone's own group; null when it doesn't say. Only ever compared, never written down. */
    fun groupPass(): String? = groupInfo(ensure().first, ensure().second)?.takeIf { it.isGroupOwner }?.passphrase
    /** What two passwords are compared by without sending one. */
    fun print(s: String) = if (s.isEmpty()) "" else java.security.MessageDigest.getInstance("SHA-256").digest(("velox-lock|$s").toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    /** This phone's own name, one Velox wrote down before it asked for it, or one only Velox makes. */
    private fun ours(name: String, host: Boolean) = Opened.knows(name, host) || name == Core.ctx.prefs().getString("grp_name", null) || name.startsWith("DIRECT-vx-") || hosting && host || joinedP2p && !host
    /** Closes whatever group is open, as [Clean] asks for it. [hard]: the second way, with a new channel to Android's Wi-Fi Direct. */
    fun dropGroup(hard: Boolean) {
        hosting = false; joinedP2p = false
        val (m, c) = ensure()
        p2pBusy = true
        try {
            if (!hard) { askRemove(m, c); waitGone(m, c, 4_000) }
            else {
                try { m.cancelConnect(c, null) } catch (_: Exception) {}
                try { if (Build.VERSION.SDK_INT >= 27) c.close() } catch (_: Exception) {}
                ch = null; Thread.sleep(500)
                val (m2, c2) = ensure(); askRemove(m2, c2); waitGone(m2, c2, 4_000)
            }
            mine = null; if (groupUp(ensure().first, ensure().second) == false) Opened.gone("group", "joined")
        } finally { p2pBusy = false; lastP2pEnd = now() }
        for (p in Core.peers.value) if (p.plat != "windows" && Proto.routeOf(p.routeIp) == "direct") { p.routeIp = null; p.routeFactory = null; if (p.activeRoute == "direct") p.activeRoute = null }
        Proto.forget("direct")
    }
    /** A group came up although nobody waits for it any more (Android answered late): closed at once (v0.2.5.4). */
    fun onP2pUp() {
        Thread.sleep(2_500)
        if (p2pBusy || hosting || joinedP2p || Budget.anyActive()) return
        val g = group() ?: return
        if (!g.mine || Core.peers.value.any { it.activeRoute == "direct" }) return
        Dbg.log("p2p", "${g.name} came up late, for an attempt that's over: closed · by Velox")
        dropGroup(hard = false)
    }

    private fun groupInfo(m: WifiP2pManager, c: WifiP2pManager.Channel): WifiP2pGroup? {
        val f = CompletableFuture<WifiP2pGroup?>()
        m.requestGroupInfo(c) { g -> f.complete(g) }
        return try { f.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
    }

    fun hostP2p(p: Peer, wpa2: Boolean = false) = hostP2p(wpa2) { if (it.optInt("freq") > 0) p.linkFreq = it.optInt("freq"); Core.send(p, it) }

    /** Android 16+: this phone can say which security its group has. "" means Android decides (WPA2 and WPA3 together on new phones). */
    private fun canChooseSecurity(): Boolean = Build.VERSION.SDK_INT >= 36 && try { ensure().first.isPccModeSupported } catch (_: Throwable) { false }
    private fun WifiP2pConfig.Builder.sec(wpa2: Boolean): WifiP2pConfig.Builder {
        if (wpa2 && canChooseSecurity()) try { setPccModeConnectionType(WifiP2pConfig.PCC_MODE_CONNECTION_TYPE_LEGACY_ONLY) } catch (e: Throwable) { Dbg.log("p2p", "WPA2 only: ${e.message}") }
        return this
    }

    /** A hotspot or group nobody of [p]'s uses any more, before the router is used (nothing to do most of the time). */
    fun dropLinkless(p: Peer) { if (p.activeRoute == null && joinedP2p && Core.peers.value.none { it.activeRoute == "direct" }) leaveP2p() }

    /** The number of this phone's own group (0: none open). */
    fun groupNo() = mine?.optLong("no") ?: 0L
    /** This phone's own group [ssid] is open right now, asked of Android. */
    fun groupOpen(ssid: String): Boolean = hosting && mine?.optString("ssid") == ssid && groupUp(ensure().first, ensure().second) != false
    /** Creates (or reuses) this phone's Wi-Fi Direct group and reports p2p_ready / p2p_failed through [out]. */
    /** This phone is still on another phone's group, joined as ordinary Wi-Fi. */
    fun onOtherGroup() = wifiNets().any { it.ip.startsWith("192.168.49.") && it.ip != "192.168.49.1" }
    /** Every join Velox asked of Android and still holds: what no link uses any more is let go of (v0.2.5.4). */
    private val asks = java.util.concurrent.ConcurrentHashMap.newKeySet<Ask>()
    fun leaveAsks() { for (a in asks.toList()) a.leave() }
    /** On a network one of those joins brought this phone to. */
    fun onAsk() = asks.any { it.joined != null || it.net != null }

    /** Going straight on to this phone's hotspot in a test (v0.2.5.6): 5 s to open it, else the test goes by the router. */
    val brief = object : ThreadLocal<Boolean>() { override fun initialValue() = false }

    /** The channel of the link this phone just left, for the next group while it has no router. */
    @Volatile var nearFreq = 0
    fun hostP2p(wpa2: Boolean = false, out: (JSONObject) -> Unit) {
        val fail = { why: String -> Dbg.log("p2p", "host failed: $why"); out(Proto.obj("t" to "p2p_failed", "reason" to why)) }
        try {
            if (joinedP2p) leaveP2p()
            if (PhoneHotspot.hosting) PhoneHotspot.stopHost()
            // On another phone's group as ordinary Wi-Fi: two hosts would share 192.168.49.1 (seen: this phone called itself).
            if (Core.peers.value.none { it.activeRoute != null }) PhoneSwitch.dropGroupWifi()
            // (192.168.49.1 is this phone's own group, still open: that's no other phone's, seen 26 Dec.)
            fun onOther() = onOtherGroup()
            // Leaving it takes Android a second or two, also when nobody is on the way home (v0.2.5.5; 28 Dec: given up 3 ms after letting go).
            if (onOther()) { val u = now() + 5_000; while (onOther() && now() < u && !Budget.stopped) Thread.sleep(150) }
            if (onOther()) { Home.await(); if (onOther()) { fail("${Core.myName} is on another phone's group"); return } }
            // On the way back to the router: the group goes on the router's channel only when the phone is there (v0.2.5; seen
            // 26 Dec: asked 0.6 s too early, and the hotspot landed on 149, at half the speed).
            if (Home.going) Home.await(8_000)
            else if (!Home.onRouter() && SpeedState.testingWith() != null && now() - Platform.wifiDownAt < 10_000) { val u = now() + 6_000; while (!Home.onRouter() && now() < u && !Budget.stopped) Thread.sleep(200); if (Home.onRouter()) Budget.sleep(1500) }
            // Android needs a moment after a join or group was cancelled: straight away it answers "internal error"
            // and the group lands on another channel (149 instead of 36: the radio then hops, 3× slower).
            val since = now() - lastP2pEnd
            if (since < 4000) Budget.sleep(4000 - since)   // v0.2.1: 2 s wasn't enough ("internal error", then 149)
            // Wi-Fi switched off: say so plainly (it isn't "busy").
            // v0.2.1: the other device asked and Wi-Fi is off: show the Wi-Fi panel (or a notification) and wait ~30 s.
            if (!Radios.wifiOn() && !Radios.needWifi(30_000, "the other device")) { fail("${Core.myName}'s Wi-Fi is off (it wasn't turned on in 30 s)"); return }
            var m = ensure().first; var c = ensure().second
            // Already hosting and the group is up: hand out the same one. v0.2.0: a group is rebuilt only if it's
            // actually slow, never just because it landed on another channel than expected.
            // Without a router (it just was another hotspot's guest): the channel of the hotspot it left, so nobody changes channels (v0.2.5.5).
            // Only a real router says something about "on the router's channel" (v0.2.5.6; 30 Dec: a hotspot's channel 149 was saved as the router's).
            val routerNow = Home.isHome() && !onAsk()
            val rf0 = Platform.linkInfo().optInt("freq").takeIf { it > 0 } ?: nearFreq.also { if (it > 0) Dbg.log("p2p", "no router right now: the last link's channel ($it MHz)") }
            mine?.let { cur ->
                val g = groupInfo(m, c)
                // Asked for WPA2 only and it's open with both: it's made new, unless someone is on it.
                val fits = !wpa2 || cur.optString("sec") != "mix" || (g?.clientList?.isNotEmpty() == true && Core.peers.value.any { it.activeRoute == "direct" && it.routeIp != null })
                if (hosting && g != null && g.isGroupOwner && fits) {
                    val gf = if (Build.VERSION.SDK_INT >= 29) g.frequency else 0
                    if (gf > 0 && rf0 > 0 && gf != rf0) Dbg.log("p2p", "group is on $gf MHz, router on $rf0 MHz: reused anyway (rebuilt only if it's slow)")
                    Dbg.log("p2p", "reusing group ${cur.optString("ssid")} ($gf MHz)"); cur.put("no", now()); out(JSONObject(cur.toString())); return
                }
            }
            p2pBusy = true; askedAt = now(); bornAt = 0L
            Dbg.log("p2p", "a group is asked for, ${if (SpeedState.running.value || SpeedState.remote.value != null) "by a test" else if (Core.activeBulk.get() > 0) "for a file" else "for a route"}")
            SpeedState.line("Creating Wi-Fi Direct group…")
            // v0.2.2: the old group has to be really gone; a second one is never made on top of it.
            if (!removeGroupAndWait(m, c)) { fail(BUSY); return }
            m = ensure().first; c = ensure().second
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            // On the router's channel when it's a normal 5 GHz one (then this phone doesn't hop between the router
            // and the group: up to 10× faster). Then just 5 GHz, then Android's default group (some phones refuse
            // a custom one).
            val rf = rf0
            val onRouter = Build.VERSION.SDK_INT >= 29 && rf in 5150..5895 && !PhoneSwitch.isDfs(rf)
            Dbg.log("p2p", "${if (routerNow || rf <= 0) "router link" else "the last link"} on ${if (rf > 0) "$rf MHz" else "no Wi-Fi"}; ${if (onRouter) "trying its channel first" else "can't use its channel"}")
            var why = ""
            val attempts = if (onRouter) mutableListOf(-1, 0, 1) else mutableListOf(0, 1)
            var routerRetried = 0
            var busyWaits = 0
            // While the file runs over the router all the same, the router's channel is worth two more tries (v0.2.5.6): next to it the group
            // is up to twice as slow.
            val more = if (Core.activeBulk.get() > 0) 4 else 2
            val began = now(); val short = brief.get() == true; var again = false
            while (attempts.isNotEmpty()) {
                val attempt = attempts.removeAt(0)
                if (Budget.over()) break
                if (short && now() - began > 5_000) { why = why.ifEmpty { "not in 5 s" }; break }
                val f = CompletableFuture<Int>()
                val l = object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { if (!f.complete(-1)) { Dbg.log("p2p", "Android opened the group after Velox had given up on it"); kotlin.concurrent.thread(isDaemon = true) { onP2pUp() } } }
                    override fun onFailure(reason: Int) { f.complete(reason) }
                }
                if (attempt == -1) {
                    val (n, pw) = myCreds()
                    Dbg.log("p2p", "group on the router's channel ($rf MHz)"); Opened.add("group", n)
                    m.createGroup(c, WifiP2pConfig.Builder().setNetworkName(n).setPassphrase(pw).setGroupOperatingFrequency(rf).sec(wpa2).build(), l)
                } else if (attempt == 0 && Build.VERSION.SDK_INT >= 29) {
                    val (n, pw) = myCreds()
                    val b = WifiP2pConfig.Builder().setNetworkName(n).setPassphrase(pw)
                    if (wm.is5GHzBandSupported) b.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                    Opened.add("group", n)
                    m.createGroup(c, b.sec(wpa2).build(), l)
                } else { Opened.add("group", "?"); m.createGroup(c, l) }
                val r = Budget.await(f, 8000) ?: 99
                f.complete(99)          // a "yes" from now on is late
                if (r == -1) {
                    hosting = true
                    // Said yes, and no group came (v0.2.5.6; 30 Dec: 10 s of silence, and afterwards Android was "busy" for 17 s): taken back,
                    // Velox's line to Android opened anew, and asked once more.
                    if (report(out, m, c, if (attempt == -1) rf else 0, if (onRouter && routerNow) rf else 0, wpa2, if (short) 3_000L else 6_000L)) return
                    hosting = false; why = "group did not come up in time"
                    Dbg.log("p2p", "Android said yes, but no group came: taken back")
                    askRemove(m, c); Budget.sleep(500)
                    try { if (Build.VERSION.SDK_INT >= 27) c.close() } catch (_: Exception) {}
                    ch = null; Opened.gone("group"); m = ensure().first; c = ensure().second
                    if (short || again) break
                    again = true; attempts.add(0, attempt); Budget.sleep(1_000); continue
                }
                why = when (r) { 0 -> "internal error"; 1 -> "Wi-Fi Direct not supported"; 2 -> "Wi-Fi is busy"; 99 -> "no answer from Android"; else -> "code $r" }
                Dbg.log("p2p", "createGroup attempt $attempt failed: $why")
                // The router's channel failed because Wi-Fi Direct was still busy: once more on it, after a pause.
                if (attempt == -1 && routerRetried < more && (r == 0 || r == 2)) {
                    routerRetried++; attempts.add(0, -1)
                    Dbg.log("p2p", "trying the router's channel once more in 2 s (${routerRetried + 1} of ${more + 1})")
                    Budget.sleep(2000); continue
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

    const val BUSY = "Wi-Fi Direct is still busy with the old group"

    private fun report(out: (JSONObject) -> Unit, m: WifiP2pManager, c: WifiP2pManager.Channel, asked: Int = 0, routerCh: Int = 0, wpa2: Boolean = false, ms: Long = 6_000): Boolean {
        val until = now() + Budget.cap(ms)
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
                // Only a group that was asked for the router's channel, and accepted, says whether this phone can host
                // there (v0.2.2: after an "internal error" the group lands elsewhere, and that isn't a "can't").
                if (routerCh > 0 && (asked > 0 || freq == routerCh)) Prep.sawGroup(routerCh, freq)
                if (Build.VERSION.SDK_INT >= 36) Dbg.log("p2p", "group security: ${if (!wpa2) "Android's choice" else if (canChooseSecurity()) "WPA2 only asked for" else "WPA2 wanted, but this phone doesn't let Velox choose the lock"} · Android says ${try { g.securityType } catch (_: Throwable) { "?" }}")
                SpeedState.line("Group ${g.networkName} ready${if (freq > 0) " on ${freq} MHz" else ""} at $ip")
                nets[g.networkName] = g.passphrase ?: ""
                val j = Proto.obj("t" to "p2p_ready", "no" to now(), "ssid" to g.networkName, "pass" to g.passphrase, "ip" to ip, "freq" to freq, "asked" to asked, "sec" to if (canChooseSecurity() && !wpa2) "mix" else "wpa2")
                mine = j
                // Does this phone keep its router while it hosts? Asked of Android's own state, not of the hotspot check.
                if (Home.onRouter()) kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(3000); if (hosting) Core.ctx.prefs().edit().putInt("p2p_keeps", if (Home.onRouter()) 1 else 0).apply() }
                bornAt = askedAt.takeIf { it > 0 } ?: now()
                out(JSONObject(j.toString()))
                moved(m, c, j)
                watchIdle(m, c)
                return true
            }
            Thread.sleep(400)
        }
        return false
    }

    /** When this phone's group was asked for (0: none): its age stands in the log when it ends. */
    @Volatile private var askedAt = 0L
    @Volatile private var bornAt = 0L
    /** ", 121 s after it was asked for". */
    private fun age() = if (bornAt > 0) ", ${(now() - bornAt) / 1000} s after it was asked for" else ""

    /** Android can move a group right after opening it (v0.2.5.6; three times on 30 Dec: said 36, and was on 149). So it's asked again. */
    private fun moved(m: WifiP2pManager, c: WifiP2pManager.Channel, j: JSONObject) {
        if (Build.VERSION.SDK_INT < 29) return
        kotlin.concurrent.thread(isDaemon = true, name = "velox-group-channel") {
            for (gap in longArrayOf(1_500, 3_000, 6_000)) {
                Thread.sleep(gap)
                if (!hosting || mine !== j) return@thread
                val f = groupInfo(m, c)?.frequency ?: continue; val was = j.optInt("freq")
                if (f <= 0 || f == was) continue
                Dbg.log("p2p", "Android moved the group from $was to $f MHz"); j.put("freq", f)
                for (p in Core.peers.value) if (p.linkHow.startsWith("us") && p.activeRoute != null && p.linkFreq == was) p.linkFreq = f
                Core.publish()
            }
        }
    }
    /** The channel this phone's group is on right now, as far as Android says. */
    fun groupFreq() = if (hosting) mine?.optInt("freq") ?: 0 else 0

    @Volatile private var idleWatch: Thread? = null

    /** A group nobody uses closes itself after a minute (so it never lingers and slows the router link). */
    private fun watchIdle(m: WifiP2pManager, c: WifiP2pManager.Channel) {
        if (idleWatch?.isAlive == true) return
        idleWatch = kotlin.concurrent.thread(isDaemon = true) {
            var idleSince = now(); var lonely = 0; var none = 0
            while (hosting) {
                Thread.sleep(5000)
                // One missing answer ended this watch for good, and the group stayed open (v0.2.5.8): only Android's "there's none", twice, does.
                val g = groupInfo(m, c)
                if (g == null) { if (groupUp(ensure().first, ensure().second) == false) { if (++none >= 2) { Dbg.log("p2p", "this phone's group is gone, says Android${age()}"); break } } else none = 0; continue }
                none = 0
                // Used as a link, and nobody is on it any more, and its goodbye never came (v0.2.5: it stayed open for minutes).
                val on = Core.peers.value.filter { it.plat != "windows" && it.activeRoute != null && it.linkHow != "external" }
                if (on.isNotEmpty() && g.clientList.isEmpty() && Core.activeBulk.get() == 0 && !SpeedState.running.value && !Budget.anyActive() && on.none { q -> q.control?.remoteIp?.let { Proto.routeOf(it) != "router" } == true } && on.none { Core.reachable(it, 500) }) {
                    if (++lonely >= 2) { Dbg.log("p2p", "nobody is on this phone's group any more: closing it"); for (q in on) { q.routeIp = null; q.routeFactory = null; q.activeRoute = null }; PhoneHotspot.stopHosting(); removeP2p(); Core.publish(); break }
                    continue
                } else lonely = 0
                // In use: by a guest of this very group, or while something is being set up or measured. A PC that joined as ordinary Wi-Fi isn't
                // in Android's list, so an address in the group's network counts too. A link with anybody else doesn't (v0.2.5.8).
                val net = p2pIp()?.let { Proto.net(it) }
                val used = g.clientList.isNotEmpty() || SpeedState.running.value || waitingForUser() || Budget.anyActive() ||
                    (net != null && Core.peers.value.any { (it.activeRoute != null && it.routeIp?.let { r -> Proto.net(r) == net } == true) || it.control?.remoteIp?.let { r -> Proto.net(r) == net } == true })
                if (used) idleSince = now()
                else if (now() - idleSince > 60_000) { Dbg.log("p2p", "nobody has used this phone's group for a minute: closing it${age()}"); removeP2p(); break }
            }
        }
    }

    private fun askRemove(m: WifiP2pManager, c: WifiP2pManager.Channel) {
        val f = CompletableFuture<Boolean>()
        try {
            m.removeGroup(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { f.complete(true) }
                override fun onFailure(reason: Int) { f.complete(false) }
            })
            f.get(4, TimeUnit.SECONDS)
        } catch (_: Exception) {}
    }

    private fun waitGone(m: WifiP2pManager, c: WifiP2pManager.Channel, ms: Long): Boolean {
        val end = now() + ms
        var seen = false; var silent = 0
        while (true) {
            val up = groupUp(m, c)
            if (up == false) return true
            if (up == true) seen = true
            // Android doesn't say at all (a missing permission, say): nothing to wait for.
            else if (!seen && ++silent >= 2) return true
            if (now() >= end) return !seen
            Thread.sleep(300)
        }
    }

    /**
     * Removes the current group and checks that it's really gone (v0.2.2: asked from Android, not a fixed pause). Still
     * there after 6 s: asked once more, then Velox's own Wi-Fi Direct connection to Android is reset, but only when no
     * device is using Wi-Fi Direct with this phone. False: still there; the caller must not go on.
     */
    private fun removeGroupAndWait(m: WifiP2pManager, c: WifiP2pManager.Channel): Boolean {
        val t0 = now()
        val had = groupUp(m, c) != false
        askRemove(m, c)
        mine = null
        fun took() = SpeedState.fmt((now() - t0) / 1000.0)
        if (waitGone(m, c, 6_000)) { Opened.gone("group", "joined"); if (had) { Dbg.log("p2p", "old group gone after ${took()} s · by Velox"); Thread.sleep(500) }; return true }
        Dbg.log("p2p", "old group still up after 6 s: asking Android to remove it once more")
        askRemove(m, c)
        if (waitGone(m, c, 6_000)) { Opened.gone("group", "joined"); Dbg.log("p2p", "old group gone after ${took()} s (second removal) · by Velox"); Thread.sleep(500); return true }
        val user = Core.peers.value.firstOrNull { it.activeRoute == "direct" && (Core.activeBulk.get() > 0 || it.linkHow == "external") }
        if (user != null) { Dbg.log("p2p", "old group still up; no reset: ${user.name} is using Wi-Fi Direct with this phone"); return false }
        Dbg.log("p2p", "old group still up: resetting Velox's Wi-Fi Direct connection to Android")
        try { if (Build.VERSION.SDK_INT >= 27) c.close() } catch (_: Exception) {}
        ch = null
        Thread.sleep(500)
        val (m2, c2) = ensure()
        askRemove(m2, c2)
        val ok = waitGone(m2, c2, 4_000)
        if (ok) Opened.gone("group", "joined")
        Dbg.log("p2p", if (ok) "gone after the reset (${took()} s in all)" else "still busy after the reset (${took()} s in all): not going on")
        return ok
    }

    private fun v4s(): List<Pair<String, String>> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>().mapNotNull { a -> a.hostAddress?.let { ni.name to it } } }
    } catch (_: Exception) { emptyList() }

    fun isMine(ip: String) = v4s().any { it.second == ip }

    /** The sockets of the Wi-Fi network that holds this phone's address [mine] (a group joined as ordinary Wi-Fi), else null. */
    fun factoryOf(mine: String): SocketFactory? = wifiNets().firstOrNull { it.ip == mine }?.net?.socketFactory

    /**
     * At every start (v0.2.4): a Wi-Fi Direct group of Velox's own (they all start with "DIRECT-vx-") that's still open
     * from before a crash is closed. One the user made in Android's settings stays.
     */
    fun cleanStart() {
        if (Build.VERSION.SDK_INT < 29) return
        val (m, c) = ensure()
        val g = groupInfo(m, c) ?: run { Opened.clear(); return }
        val name = g.networkName ?: ""
        if (!ours(name, g.isGroupOwner)) { Dbg.log("start", "a Wi-Fi Direct link that isn't Velox's is open ($name): left alone"); return }
        Dbg.log("start", "cleaning up from last time: Wi-Fi Direct (${if (g.isGroupOwner) "hosted here" else "joined"}, $name) · opened by Velox")
        p2pBusy = true
        try { removeGroupAndWait(m, c) } finally { p2pBusy = false; lastP2pEnd = now() }
    }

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
        // The word that an older group ended can come after the new one is up (v0.2.5.4; 28 Dec, 0.2 s after it): Android is asked.
        if ((hosting || joinedP2p) && groupUp(ensure().first, ensure().second) == true) { Dbg.log("p2p", "an older group's end, reported late: ignored"); return }
        // The old group closing as the new one comes up (seen: "Wi-Fi Direct ended" 0.2 s after "Group ready").
        if (now() - p2pDoneAt < 3000 && hosting) { Dbg.log("p2p", "old group's end reported just after the new one started: ignored"); return }
        val old = if (hosting) age() else ""
        joinedP2p = false; hosting = false; mine = null; bornAt = 0L
        for (p in Core.peers.value) if (p.activeRoute == "direct" || Proto.routeOf(p.routeIp) == "direct") {
            // It said goodbye (it closed Velox, or the link): nothing is set up again (v0.2.5.5).
            val manual = p.manualRoute == "direct" && now() - p.byeAt > 15_000
            p.routeIp = null; p.activeRoute = null; p.routeFactory = null
            p.control?.let { if (Proto.routeOf(it.remoteIp) == "direct") it.close() }
            // Picked by hand: set it up again, but at most once a minute and never in the middle of a test.
            val redo = manual && Alerts.openChat == p.id && p.plat == "android" && !SpeedState.running.value && now() - lastRedo > 60_000
            p.add(InfoEvent(if (redo) "Wi-Fi Direct ended; setting it up again…" else "Wi-Fi Direct ended")); Dbg.log("p2p", "the group ended · by: not known$old")
            if (redo) { lastRedo = now(); kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(3000); PhoneSwitch.setManual(p, "direct") } }
        }
        Core.publish()
    }

    /**
     * Joins another phone's Wi-Fi Direct group with Android's Wi-Fi Direct connect (Android 10+: no prompt). This phone
     * stays on its normal Wi-Fi. One try, within the time budget. Returns the group owner's address.
     */
    fun joinP2p(ssid: String, pass: String, freq: Int = 0): String = WifiLocks.letGo("joining $ssid") { joinP2pNow(ssid, pass, freq) }
    /** Joining a PC's group (see Wfd): how that goes says nothing about this phone with other phones, so nothing is remembered from it. */
    val withPc = object : ThreadLocal<Boolean>() { override fun initialValue() = false }
    /** The last [joinP2p] had seen its group (then the other way of joining needn't try Wi-Fi Direct again). */
    @Volatile var sawGroup = false; private set

    /**
     * Android is asked at once, and Velox searches only when that didn't get in within 5 s (v0.2.5.5). The Red Magic searched 7 s before
     * every join and never saw the group (9 of 9 on 29 Dec), and was in 0.3 to 3 s after asking; 5 s is the limit now, it was 14 once.
     * Two joins in a row that needed the search: this phone looks first, until one works without.
     */
    private fun looksFirst() = connectBroken() || Core.ctx.prefs().getString("p2p_need", "").let { it == "2|" + Prep.stamp().substringAfter('|') }
    private fun neededSearch(yes: Boolean) {
        if (withPc.get() == true) return
        val st = Prep.stamp().substringAfter('|'); val pr = Core.ctx.prefs(); val had = pr.getString("p2p_need", "") ?: ""
        if (!yes) { if (had.isNotEmpty()) pr.edit().remove("p2p_need").apply(); return }
        pr.edit().putString("p2p_need", (if (had == "1|$st" || had == "2|$st") "2|" else "1|") + st).apply()
    }

    /** One search for [ssid], [ms] at most, seen since [from]. True: seen just now. False: not in the list. Null: there's no search to wait for. */
    @Suppress("DEPRECATION")
    private fun seek(ssid: String, ms: Long, from: Long): Boolean? {
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val t0 = now()
        fun seen() = lookFor(ssid, wm, from - 1_000_000) != null
        if (seen()) return true
        if (!Scans.ask("$ssid (Wi-Fi Direct)")) { Dbg.log("p2p", "no search for $ssid right now: asking Android once more without one"); return null }
        while (now() - t0 < ms && !Budget.stopped) {
            if (seen()) { Dbg.log("p2p", "$ssid seen after ${SpeedState.fmt((now() - t0) / 1000.0)} s: joining it now"); return true }
            Budget.hold(); Thread.sleep(200)
        }
        Dbg.log("p2p", "$ssid isn't in Android's list after ${(now() - t0) / 1000} s of searching: asking Android to join all the same")
        return false
    }
    private fun upNow() = android.os.SystemClock.elapsedRealtime() * 1000

    /** [quick]: it's in the list this moment: one short try, 3 s. */
    private fun joinP2pNow(ssid: String, pass: String, freq: Int, quick: Boolean = false): String {
        if (Build.VERSION.SDK_INT < 29) throw IllegalStateException("joining Wi-Fi Direct needs Android 10 or newer on this phone")
        var m = ensure().first; var c = ensure().second
        p2pBusy = true
        try {
            // A phone can't host one group and join another: close ours first (and see that it's really gone).
            if (hosting || joinedP2p || groupUp(m, c) == true) {
                hosting = false; joinedP2p = false
                if (!removeGroupAndWait(m, c)) throw IllegalStateException(BUSY)
                m = ensure().first; c = ensure().second
            }
            // v0.2.3: with the group's exact channel Android searches only there (without it every channel: 10-20 s).
            fun cfg(f: Int) = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(pass).enablePersistentMode(false)
                .also { if (f > 0) it.setGroupOperatingFrequency(f) }.build()
            fun connect(f: Int): Int {
                val done = CompletableFuture<Int>()
                val conf = try { cfg(f) } catch (e: Exception) { Dbg.log("p2p", "channel $f MHz not accepted: ${e.message}"); return 0 }
                m.connect(c, conf, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { done.complete(-1) }
                    override fun onFailure(reason: Int) { done.complete(reason) }
                })
                return Budget.await(done, 10_000) ?: throw IllegalStateException(if (Budget.stopped) "stopped" else "no answer from Android in time")
            }
            try {
                fun askJoin() {
                    var r = connect(freq)
                    if (r != -1 && freq > 0) { Dbg.log("p2p", "Android refused to join on $freq MHz (code $r): once more without the channel"); Budget.sleep(1000); r = connect(0) }
                    if (r == 0) noteConnectError()
                    if (r != -1) throw IllegalStateException("Wi-Fi Direct connect failed (" + when (r) { 0 -> "internal error"; 1 -> "not supported"; 2 -> "Wi-Fi Direct is busy"; else -> "code $r" } + ")")
                    joinedP2p = true
                }
                // Two waits, told apart (v0.2.3): until Android is in the group, and from there until the address (24 s in all).
                /** The owner's address, or null: never in the group within [ms]. */
                fun waitIn(ms: Long): String? {
                    val t0 = now(); var groupAt = 0L
                    var seen = ""
                    while (!Budget.stopped && now() - t0 < (if (groupAt == 0L) ms else 24_000L)) {
                        val inf = CompletableFuture<android.net.wifi.p2p.WifiP2pInfo?>()
                        m.requestConnectionInfo(c) { inf.complete(it) }
                        val i = try { inf.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
                        if (groupAt == 0L && i?.groupFormed == true) groupAt = now()
                        val gip = i?.groupOwnerAddress?.hostAddress
                        val mineNow = gip?.let { ipNear(it) }
                        val st = "group formed: ${i?.groupFormed ?: "?"} · owner ${gip ?: "none yet"} · this phone ${mineNow ?: v4s().filter { it.first.startsWith("p2p") }.joinToString("/") { it.second }.ifEmpty { "no address yet" }}"
                        if (st != seen) { seen = st; Dbg.log("p2p", "${(now() - t0) / 1000} s: $st") }
                        // Any address on our side of the group counts (newer phones don't use 192.168.49.x).
                        if (i != null && i.groupFormed && !i.isGroupOwner && gip != null && mineNow != null) {
                            Proto.learn(gip, "direct")
                            if (withPc.get() != true) Core.ctx.prefs().edit().remove("p2pc_err3").apply()
                            Dbg.log("p2p", "joined $ssid: owner $gip, us $mineNow · in the group after ${SpeedState.fmt((groupAt - t0) / 1000.0)} s, address ${SpeedState.fmt((now() - groupAt) / 1000.0)} s later")
                            return gip
                        }
                        Thread.sleep(300)
                    }
                    if (Budget.stopped) throw IllegalStateException("stopped")
                    if (groupAt == 0L) { Dbg.log("p2p", "not in the group after ${SpeedState.fmt((now() - t0) / 1000.0)} s"); return null }
                    Dbg.log("p2p", "in the group, but no address after ${(now() - groupAt) / 1000} s")
                    throw IllegalStateException("joined the group but got no address in time")
                }
                // Android gets in within about 3 s or not at all: asked at once, 5 s; then one search, and asked once more.
                val up0 = upNow()
                val look = !quick && looksFirst()
                // With a search running Android gets in, whether the group ever shows up in the list or not (v0.2.5.6): no 7 s of waiting for it.
                var seen: Boolean? = if (look) seek(ssid, 2_500, up0) else quick.takeIf { it }
                sawGroup = seen == true
                Opened.add("joined", ssid)
                askJoin()
                var gip = waitIn(if (quick) 3_000 else 5_000)
                if (gip != null && !quick) { if (!look) neededSearch(false) }
                if (gip == null && !quick) {
                    try { m.cancelConnect(c, null) } catch (_: Exception) {}
                    Budget.sleep(400)
                    if (seen != true) { seen = seek(ssid, if (look) 5_000 else 2_500, up0); sawGroup = seen == true }
                    askJoin(); gip = waitIn(6_000)
                    if (gip != null && !look) neededSearch(true)
                }
                if (gip == null) {
                    if (seen == true) noteConnectError()        // it was there, and this phone didn't get in
                    throw IllegalStateException(if (seen != true) "Android doesn't see the group" else "Android never joined the group")
                }
                return gip
            } catch (e: Exception) {
                Dbg.log("p2p", "join $ssid failed: ${e.message}")
                joinedP2p = false; Opened.gone("joined")
                try { m.cancelConnect(c, null) } catch (_: Exception) {}
                removeGroupAndWait(m, c)
                throw e
            }
        } finally { p2pBusy = false }
    }

    /** What this phone is called over Wi-Fi Direct, and its address there ("" when Android keeps it to itself). */
    @android.annotation.SuppressLint("MissingPermission")
    fun p2pName(): Pair<String, String> {
        val f = CompletableFuture<Pair<String, String>>(); val (m, c) = ensure()
        return try { m.requestDeviceInfo(c) { d -> f.complete((d?.deviceName ?: "") to (d?.deviceAddress ?: "").takeIf { it != "02:00:00:00:00:00" }.orEmpty()) }; f.get(3, TimeUnit.SECONDS) } catch (_: Exception) { Core.myName to "" }
    }
    /** The channel of the group this phone is in, whoever hosts it (0: none, or Android doesn't say). */
    @android.annotation.SuppressLint("MissingPermission")
    fun groupFreqNow(): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        val f = CompletableFuture<Int>(); val (m, c) = ensure()
        return try { m.requestGroupInfo(c) { g -> f.complete(g?.frequency ?: 0) }; f.get(2, TimeUnit.SECONDS) } catch (_: Exception) { 0 }
    }
    /** What Android says about its search while it's watched: that it began, that it ended. */
    private class Search(val off: () -> Unit) { val words = java.util.concurrent.CopyOnWriteArrayList<String>(); fun said() = if (words.isEmpty()) "nothing said" else words.takeLast(6).joinToString(", "); fun close() = off() }
    private fun watchSearch(): Search {
        var r: android.content.BroadcastReceiver? = null; val t0 = now(); val s = Search { r?.let { try { Core.ctx.unregisterReceiver(it) } catch (_: Exception) {} } }
        r = object : android.content.BroadcastReceiver() {
            override fun onReceive(x: Context?, i: android.content.Intent?) { val on = i?.getIntExtra(WifiP2pManager.EXTRA_DISCOVERY_STATE, -1) == WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED; s.words += "${if (on) "began" else "ended"} at ${SpeedState.fmt((now() - t0) / 1000.0)} s" }
        }
        try { androidx.core.content.ContextCompat.registerReceiver(Core.ctx, r, android.content.IntentFilter(WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION), androidx.core.content.ContextCompat.RECEIVER_EXPORTED) } catch (e: Exception) { Dbg.log("wfd", "watching the search: ${e.message}") }
        return s
    }

    /**
     * Joins the group of the device called [dev] the classic way: search, find it by its name, connect (see Wfd; only with a PC). Returns the
     * owner's address.
     */
    @android.annotation.SuppressLint("MissingPermission")
    fun joinP2pByName(dev: String, ssid: String, ms: Long): String = WifiLocks.letGo("joining $dev") {
        var (m, c) = ensure(); p2pBusy = true
        // Android needs a moment after the Wi-Fi locks are gone: with them held until the search, 1 of 4 found anything (v0.2.5.8).
        WifiLocks.settle(); val t0 = now()
        try {
            fun done(f: CompletableFuture<Int>) = object : WifiP2pManager.ActionListener { override fun onSuccess() { f.complete(-1) }; override fun onFailure(r: Int) { f.complete(r) } }
            // One search asked for once went quiet in 3 of 3 starts from the phone (v0.2.5.7): asked again every 4 s, the second time with a new line to Android.
            var hit: android.net.wifi.p2p.WifiP2pDevice? = null; val seen = LinkedHashSet<String>(); var others = 0
            val state = watchSearch(); var asks = 0; var askAt = 0L; var ok = false; var code: Int? = 0
            try {
                while (hit == null && now() - t0 < ms * 2 / 3 && !Budget.stopped) {
                    if (now() - askAt >= 4_000) {
                        askAt = now(); asks++
                        if (asks == 2 && seen.isEmpty()) { Dbg.log("wfd", "nothing in sight: a new line to Android's Wi-Fi Direct"); try { m.stopPeerDiscovery(c, null) } catch (_: Exception) {}; try { if (Build.VERSION.SDK_INT >= 27) c.close() } catch (_: Exception) {}; ch = null; Budget.sleep(400); val n = ensure(); m = n.first; c = n.second }
                        val s = CompletableFuture<Int>(); m.discoverPeers(c, done(s)); code = Budget.await(s, 3_000); if (code == -1) ok = true
                        Dbg.log("wfd", "search $asks: ${if (code == -1) "started" else "refused (${when (code) { 0 -> "internal error"; 1 -> "not supported"; 2 -> "busy"; null -> "no answer"; else -> "code $code" }})"} · ${WifiLocks.about()} · Android: ${state.said()}")
                        if (code != -1) askAt = now() - 2_500       // busy for a moment after the last one: again in 1.5 s
                    }
                    val f = CompletableFuture<List<android.net.wifi.p2p.WifiP2pDevice>>(); m.requestPeers(c) { f.complete(it.deviceList.toList()) }
                    val l = try { f.get(2, TimeUnit.SECONDS) } catch (_: Exception) { emptyList() }
                    hit = l.firstOrNull { it.deviceName.equals(dev, ignoreCase = true) || it.deviceName == ssid }
                    for (d in l) if (seen.add(d.deviceAddress ?: d.deviceName)) { if (d !== hit) others++ else Dbg.log("wfd", "in sight after ${SpeedState.fmt((now() - t0) / 1000.0)} s: \"${d.deviceName}\"${if (d.isGroupOwner) ", hosting" else ""} · search $asks") }
                    Budget.hold(); Thread.sleep(500)
                }
            } finally { state.close() }
            Dbg.log("wfd", "search over after ${SpeedState.fmt((now() - t0) / 1000.0)} s: ${if (hit != null) "found" else "not found"} · $others other device${if (others == 1) "" else "s"} in sight · asked $asks times · Android: ${state.said()}")
            if (!ok) throw IllegalStateException("Android doesn't search (code $code)")
            val d = hit ?: throw IllegalStateException("your phone couldn't find this PC over Wi-Fi Direct")
            val g = CompletableFuture<Int>()
            m.connect(c, WifiP2pConfig().apply { deviceAddress = d.deviceAddress; wps.setup = android.net.wifi.WpsInfo.PBC; groupOwnerIntent = 0 }, done(g))
            Budget.await(g, 10_000).let { if (it != -1) throw IllegalStateException("Android didn't connect (code $it)") }
            joinedP2p = true
            while (now() - t0 < ms && !Budget.stopped) {
                val i = CompletableFuture<android.net.wifi.p2p.WifiP2pInfo?>(); m.requestConnectionInfo(c) { i.complete(it) }
                val gip = try { i.get(2, TimeUnit.SECONDS)?.takeIf { it.groupFormed && !it.isGroupOwner }?.groupOwnerAddress?.hostAddress } catch (_: Exception) { null }
                if (gip != null && ipNear(gip) != null) return@letGo gip
                Budget.hold(); Thread.sleep(300)
            }
            throw IllegalStateException(if (Budget.stopped) "stopped" else "it didn't let this phone in within ${ms / 1000} s")
        } catch (e: Exception) { joinedP2p = false; try { m.cancelConnect(c, null) } catch (_: Exception) {}; removeGroupAndWait(m, c); throw e }
        finally { p2pBusy = false }
    }

    /**
     * Phones whose Wi-Fi Direct connect answers "internal error" twice in a row join groups as ordinary Wi-Fi from then
     * on (seen: the Red Magic, 23 Dec). Counted per Velox + Android version, so it's tried again after an update.
     */
    private fun noteConnectError() {
        if (withPc.get() == true) return
        val pr = Core.ctx.prefs()
        val old = pr.getString("p2pc_err3", "") ?: ""
        val n = if (sameAndroid(old)) (old.substringAfterLast('#').toIntOrNull() ?: 0) + 1 else 1
        pr.edit().putString("p2pc_err3", Prep.stamp() + "#" + n).apply()
        if (n == 2) { Dbg.log("p2p", "Wi-Fi Direct connect failed twice: this phone joins groups as Wi-Fi from now on, and hosts first (tried again in a test, and after an Android update)"); Prep.announce() }
    }
    /** A new Velox changes nothing about what Android can do (v0.2.5): only a new Android starts the count again. */
    private fun sameAndroid(old: String) = old.contains('#') && old.substringBeforeLast('#').substringAfter('|') == Prep.stamp().substringAfter('|')
    fun connectBroken(): Boolean {
        val old = Core.ctx.prefs().getString("p2pc_err3", "") ?: ""
        return sameAndroid(old) && (old.substringAfterLast('#').toIntOrNull() ?: 0) >= 2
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

    /** Android kept a group of Velox's open all the same: asked once more when it has settled. */
    private fun again() { kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(15_000); if (!hosting && !joinedP2p && !p2pBusy && !Budget.anyActive() && group()?.mine == true) { Dbg.log("p2p", "the old group is still there: closing it"); dropGroup(hard = true) } } }

    /** Closes the group this phone hosts, and forgets the routes that used it. */
    fun removeP2p() {
        val had = hosting || mine != null
        hosting = false
        val m = mgr; val c = ch
        if (m != null && c != null) { p2pBusy = true; try { if (!removeGroupAndWait(m, c)) again() } finally { p2pBusy = false; lastP2pEnd = now() } }
        for (p in Core.peers.value) if (Proto.routeOf(p.routeIp) == "direct" && !joinedP2p) { p.routeIp = null; p.routeFactory = null; if (p.activeRoute == "direct") p.activeRoute = null }
        if (!joinedP2p) Proto.forget("direct")
        if (had) SpeedState.line("Wi-Fi Direct group removed")
    }

    // ---------------- joining a network as ordinary Wi-Fi ----------------
    /** A network joined as ordinary Wi-Fi: sockets bound to it, and the host's address (its gateway). */
    class Joined(val factory: SocketFactory, @Volatile var network: Network? = null, val gateway: String? = null, val myIp: String? = null, val leave: () -> Unit) {
        /** Joined next to the phone's own Wi-Fi (Android's in-memory join): the phone may still be on its router too. */
        @Volatile var inMemory = false
        /** The channel this link is on (MHz), 0 if Android doesn't say. */
        fun freq(): Int = try {
            val cm = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            (if (Build.VERSION.SDK_INT >= 29) network?.let { (cm.getNetworkCapabilities(it)?.transportInfo as? android.net.wifi.WifiInfo)?.frequency } else null) ?: 0
        } catch (_: Exception) { 0 }
    }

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
        SpeedState.line("Tap Save on Android's prompt to move to $ssid")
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
                // Android's question is still on screen: it waits for you, no countdown.
                if (!answer.isDone && !Alerts.foreground) until = maxOf(until, now() + 5_000)
                Budget.hold()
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

    /** The channel (MHz) of this phone's own Wi-Fi network, the one with a router: never the side link Velox joined. */
    fun routerFreq(side: Network? = RouteSwitch.sideNetwork()): Int = try {
        // On a hotspot of Velox's this phone has no router: the channel is the hotspot's, not one to compare with.
        if (Build.VERSION.SDK_INT < 31) (if (Home.onRouter()) Platform.linkInfo().optInt("freq") else 0)
        else cm().allNetworks.mapNotNull { n ->
            val c = cm().getNetworkCapabilities(n)
            if (n == side || c == null || !c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) null
            else (c.transportInfo as? android.net.wifi.WifiInfo)?.frequency
        }.firstOrNull { it > 0 } ?: 0
    } catch (_: Exception) { 0 }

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
        // A PC's hotspot is always 192.168.137.x (v0.2.5.2): any other address belongs to something else.
        if (pc) return null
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

    fun screenOn(): Boolean = try {
        (Core.ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
    } catch (_: Exception) { true }

    fun canOverlay(): Boolean = Build.VERSION.SDK_INT < 23 || try { android.provider.Settings.canDrawOverlays(Core.ctx) } catch (_: Exception) { false }

    /**
     * The phone's normal Wi-Fi settings (v0.2.3): the page a long press on the Wi-Fi tile opens, which people know.
     * (Android's small Wi-Fi panel ended up on "a generic settings page" on some phones.)
     */
    fun wifiPanelIntent(): android.content.Intent =
        android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).fresh()

    /** Opens the Wi-Fi settings; the small panel only if that page can't be opened. Logs which page answered. */
    fun openWifi(c: Context = Core.ctx, byYou: Boolean = false) {
        try {
            val i = wifiPanelIntent()
            val who = try { i.resolveActivity(c.packageManager)?.flattenToShortString() } catch (_: Exception) { null }
            c.startActivity(i)
            Dbg.log("join", "opened the phone's Wi-Fi settings (${who ?: "page name hidden by Android"}) · by ${if (byYou) "you" else "Velox"}")
        } catch (e: Exception) {
            Dbg.log("join", "Wi-Fi settings: ${e.message}")
            if (Build.VERSION.SDK_INT >= 29) try { c.startActivity(android.content.Intent(android.provider.Settings.Panel.ACTION_WIFI).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }

    /** Android's small Wi-Fi window over Velox (Android 10 and newer), to get back on [name]. Not there on a phone: the line's button does it. */
    fun wifiPanel(name: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val i = android.content.Intent(android.provider.Settings.Panel.ACTION_WIFI).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        try { Core.ctx.startActivity(i); Dbg.log("home", "opened Android's small Wi-Fi window: one tap on ${name.ifEmpty { "the router" }} brings this phone back") }
        catch (e: Exception) { Dbg.log("home", "this phone has no small Wi-Fi window (${e.javaClass.simpleName})") }
    }

    /** A short word over whatever is on screen. */
    fun say(t: String) { android.os.Handler(Looper.getMainLooper()).post { try { android.widget.Toast.makeText(Core.ctx, t, android.widget.Toast.LENGTH_LONG).show() } catch (_: Exception) {} } }

    /** Back in Velox while the join message waits: only then does it show its one line of help. */
    fun onAppResumed() { if (manualJoin.value != null) cameBack = true }
    @Volatile private var cameBack = false
    @Volatile private var handsOn = false
    /** The user goes to the Wi-Fi settings to join by hand. */
    fun byHand() { handsOn = true }

    /** On the hotspot, joined by hand: Velox comes back to the front by itself, or says that it's done. */
    fun front() {
        if (Alerts.foreground) return
        if (canOverlay()) try {
            Core.ctx.startActivity(android.content.Intent(Core.ctx, com.ashesremain.velox.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            Dbg.log("join", "back to Velox by itself"); return
        } catch (e: Exception) { Dbg.log("join", "couldn't come to the front: ${e.message}") }
        if (manualJoin.value != null || SpeedState.testingWith() != null) Alerts.joined()
    }

    /** The network this phone is on now, by name, if Android tells (it needs Location). */
    @Suppress("DEPRECATION")
    fun currentSsid(): String? = try {
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wm.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
    } catch (_: Exception) { null }

    /** The pop-up's line under the name: what the phone is on now, when it's the wrong one. */
    val joinNote = kotlinx.coroutines.flow.MutableStateFlow("")

    /** Skip or Cancel was pressed (here or on the other device) while a join was going on. */
    @Volatile private var joinStopped = false
    /** Set on a thread that must not bother anyone: a network that needs a tap isn't joined then. */
    val quietJoin = object : InheritableThreadLocal<Boolean>() { override fun initialValue() = false }

    /** Someone is being asked to join a network, here or on the other device: nothing else may run out of time. */
    // ---- a hotspot the user joined by hand for Velox: Android doesn't let an app leave it (v0.2.3) ----
    private val askedByHand = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    /**
     * After a join by hand in a test the phone is still in its Wi-Fi settings, which search for networks the whole time and
     * spoil the measuring (seen 24 Dec): wait until Velox is on screen again, 15 s at most (v0.2.4).
     */
    private fun backToVelox() {
        front()
        if (Alerts.foreground || SpeedState.testingWith() == null) return
        SpeedState.line("Joined. Come back to Velox: the measuring starts then")
        val until = now() + 15_000
        while (!Alerts.foreground && now() < until && !Budget.stopped) { Budget.hold(); Thread.sleep(300) }
    }
    fun joinedByHand() = Beacon.wifiSsid().let { it.isNotEmpty() && it in askedByHand }
    @Volatile private var idleSince = 0L
    /** (the hotspot the phone is still on, the Wi-Fi it was on before), once nothing uses that hotspot any more for 20 s. */
    fun stillOn(): Pair<String, String>? {
        val on = Beacon.wifiSsid()
        if (on.isEmpty()) { idleSince = 0; return null }
        val pr = Core.ctx.prefs()
        if (on !in askedByHand) { idleSince = 0; if (!ourName(on) && pr.getString("home_wifi", "") != on) pr.edit().putString("home_wifi", on).apply(); return null }
        val used = manualJoin.value != null || SpeedState.testingWith() != null || Core.activeBulk.get() > 0 || Core.peers.value.any { it.activeRoute != null }
        if (used) { idleSince = 0; return null }
        if (idleSince == 0L) idleSince = now()
        return if (now() - idleSince > 20_000) on to (pr.getString("home_wifi", "") ?: "").takeIf { it != on }.orEmpty() else null
    }

    /** What a join with [p] waits for, for its row on the home screen ("" when nothing waits). */
    fun waitingFor(p: Peer): String = manualJoin.value?.takeIf { joinPeer == null || joinPeer == p.id || joinPeer == p.name }?.let { "Waiting for you to join ${it.first}" }
        ?: remoteJoin.value?.takeIf { it.first == p.id }?.let { "Waiting for it to join ${it.second}" } ?: ""
    fun waitingForUser() = manualJoin.value != null || remoteJoin.value != null || dialogUp
    /** Android's own "Connect to …?" is on screen (Velox's screen is paused behind it). */
    @Volatile private var dialogUp = false
        set(v) { field = v; asking.value = v }
    /** Android's own join window is over Velox: everything behind it goes out of focus (v0.2.5). */
    val asking = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The networks this phone made: name and password, for the message while the other device joins by hand. */
    val nets = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** One in-memory join asked of Android, with no time limit: it answers when the phone is on it, or when it's refused. */
    private class Ask(val ssid: String, val bssid: String = "") {
        val got = CompletableFuture<Network>()
        @Volatile var refused = false
        @Volatile var cb: ConnectivityManager.NetworkCallback? = null
        /** The network it's on now: Android sometimes swaps it for a new one to the same hotspot (v0.2.4). */
        @Volatile var net: Network? = null
        @Volatile var lostAt = 0L
        @Volatile var joined: Joined? = null
        val factory = object : SocketFactory() {
            override fun createSocket(): java.net.Socket {
                val until = now() + 10_000; var said = false
                while (true) {
                    val n = net
                    try { return (n ?: throw java.io.IOException("not on $ssid any more")).socketFactory.createSocket() }
                    catch (e: java.io.IOException) {
                        if (cb == null || now() >= until) throw e
                        if (!said) { said = true; Dbg.log("join", "$ssid: ${e.message}; waiting for the network Android has now") }
                        Thread.sleep(300)
                    }
                }
            }
            private fun to(h: java.net.InetAddress, port: Int) = createSocket().also { it.connect(java.net.InetSocketAddress(h, port)) }
            override fun createSocket(host: String, port: Int) = to(java.net.InetAddress.getByName(host), port)
            override fun createSocket(host: String, port: Int, l: java.net.InetAddress?, lp: Int) = to(java.net.InetAddress.getByName(host), port)
            override fun createSocket(host: java.net.InetAddress, port: Int) = to(host, port)
            override fun createSocket(host: java.net.InetAddress, port: Int, l: java.net.InetAddress?, lp: Int) = to(host, port)
        }
        /** Lets go of the network. Android keeps looking for it as long as Velox asks for it, and never goes home (v0.2.4). */
        fun leave() {
            asks -= this
            val c = cb; cb = null
            if (c != null) {
                try { (Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(c) } catch (_: Exception) {}
                if (joined != null) { Dbg.log("home", "let go of $ssid · by Velox"); Home.comeBack() }
            }
        }
    }

    @android.annotation.TargetApi(29)
    private fun startAsk(ssid: String, pass: String, seen: android.net.wifi.ScanResult?): Ask {
        val sb = WifiNetworkSpecifier.Builder().setSsid(ssid)
        if (seen == null) { Dbg.log("wifi", "can't see $ssid in a scan; asking Android anyway"); sb.setWpa2Passphrase(pass) }
        else {
            // Exactly that one: its radio address and its real security type (asking for WPA2 when it's WPA3 spins forever).
            val caps = seen.capabilities ?: ""
            Dbg.log("wifi", "sees $ssid: ${seen.BSSID} · ${seen.frequency} MHz · $caps · ${seen.level} dBm")
            try { sb.setBssid(android.net.MacAddress.fromString(seen.BSSID)) } catch (_: Exception) {}
            if (caps.contains("SAE") && !caps.contains("PSK")) sb.setWpa3Passphrase(pass) else sb.setWpa2Passphrase(pass)
        }
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(sb.build()).build()
        val a = Ask(ssid, seen?.BSSID ?: "")
        failWhy = 0
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val old = a.net
                a.net = network; a.lostAt = 0L; a.joined?.network = network
                if (old != null && old != network) Dbg.log("join", "Android swapped the network behind $ssid ($old → $network): going on with the new one")
                a.got.complete(network)
            }
            override fun onUnavailable() { a.refused = true; Dbg.log("join", "$ssid: not joined · by Android") }
            // Gone: a new one often follows within a second. Not after 3 s: the link is over, and Velox lets go of it.
            override fun onLost(network: Network) {
                if (a.net != network) return
                val at = now(); a.lostAt = at
                kotlin.concurrent.thread(isDaemon = true, name = "velox-lost-net") {
                    Thread.sleep(3000)
                    if (a.lostAt != at || a.cb == null) return@thread
                    Dbg.log("join", "$ssid is gone · by: not known")
                    RouteSwitch.lost(); PhoneHotspot.lost(); PhoneSwitch.groupLost(network)
                    a.leave()
                }
            }
        }
        a.cb = cb; asks += a
        cm().requestNetwork(req, cb)
        SpeedState.line("Joining $ssid… (tap Connect if Android asks)")
        watchFailures()
        return a
    }

    /** Android's last reason for a join that failed (Android 14 and newer; 0: none). */
    @Volatile private var failWhy = 0
    private var watching = false
    /** Android 14 and newer say why a join of Velox's own failed: into the log. */
    private fun watchFailures() {
        if (Build.VERSION.SDK_INT < 34 || watching) return
        watching = true
        try {
            (Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).addLocalOnlyConnectionFailureListener(java.util.concurrent.Executors.newSingleThreadExecutor()) { spec, why ->
                failWhy = why
                Dbg.log("join", "Android's reason: " + when (why) {
                    WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_ASSOCIATION -> "the hotspot answered and didn't let this phone in"
                    WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_AUTHENTICATION -> "the password didn't fit"
                    WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_IP_PROVISIONING -> "it got no address there"
                    WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_NOT_FOUND -> "the hotspot wasn't found"
                    WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_NO_RESPONSE -> "the hotspot didn't answer"
                    WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_USER_REJECT -> "you said no"
                    else -> "unknown ($why)"
                })
            }
        } catch (e: Throwable) { Dbg.log("join", "Android's reasons can't be read: ${e.message}") }
    }

    /** The phone is on the network an [Ask] was for: its address, the host's address, and the way back out. */
    private fun landed(a: Ask, net: Network): Joined {
        var lp = cm().getLinkProperties(net)
        val until = now() + 5000
        while (v4(lp) == null && now() < until) { Thread.sleep(200); lp = cm().getLinkProperties(net) }
        val gw = gatewayOf(lp); val my = v4(lp)
        Dbg.log("join", "joined ${a.ssid}: us $my, host $gw")
        // Android remembers the yes for this exact access point (name and radio address, v0.2.5.5): asked for that one again, it's silent.
        val at = a.bssid.ifEmpty { if (Build.VERSION.SDK_INT >= 29) try { (cm().getNetworkCapabilities(net)?.transportInfo as? android.net.wifi.WifiInfo)?.bssid?.takeIf { it != "02:00:00:00:00:00" } ?: "" } catch (_: Exception) { "" } else "" }
        if (at.isNotEmpty()) Core.ctx.prefs().edit().putString("hs_at_${a.ssid}", at.lowercase()).apply()
        return Joined(a.factory, a.net ?: net, gw, my) { a.leave() }.also { it.inMemory = true; a.joined = it }
    }

    /** Velox made this network (its own names), so the phone can't have an old password for it. */
    private fun ourName(ssid: String) = ssid.startsWith("Velox-") || ssid.startsWith("DIRECT-") || ssid.startsWith("AndroidShare")

    /** How old Android's list of networks is, in seconds (-1: empty). */
    @Suppress("DEPRECATION")
    private fun listAge(wm: WifiManager): Long = try {
        val newest = wm.scanResults.maxOfOrNull { it.timestamp } ?: 0L
        if (newest <= 0) -1 else (android.os.SystemClock.elapsedRealtime() * 1000 - newest) / 1_000_000
    } catch (_: Exception) { -1 }

    /** [since]: seen after that moment (µs since the phone started). An older entry may be the group from the part before, with the same name (v0.2.5.5). */
    @Suppress("DEPRECATION")
    private fun lookFor(ssid: String, wm: WifiManager, since: Long = 0L): android.net.wifi.ScanResult? = try {
        wm.scanResults.filter { it.timestamp >= since }.filter { (if (Build.VERSION.SDK_INT >= 33) it.wifiSsid?.toString()?.trim('"') else it.SSID) == ssid }.maxByOrNull { it.level }
    } catch (_: SecurityException) { null }

    /**
     * Joining a network (v0.2.3, new in v0.2.5.5). The host has said that it's open. This phone looks for it 2 s and 9 s later, and
     * asks Android once it's really in the list, by name and radio address: then a "yes" given once is enough. Not seen: Android
     * is asked by name alone when no more searches are allowed (10 s), or after 20 s, when the host says that it's still open.
     * Android's own question is never closed while it's on screen. What doesn't work by itself becomes the full-screen message
     * with the name, the password, the button to Wi-Fi settings and Cancel. One join at a time: a newer one ends this one.
     */
    private fun joinPatiently(ssid: String, pass: String, pc: Boolean, before: Set<String>, auto: Boolean = true): Joined =
        WifiLocks.letGo("joining $ssid") { joinNow(ssid, pass, pc, before, auto) }

    /** The group's channel, when what's joined as ordinary Wi-Fi is a Wi-Fi Direct group that wasn't seen yet: once it is, Wi-Fi Direct gets a last quiet try, before anybody is asked to tap (v0.2.5.3). */
    val lastTry = object : ThreadLocal<Int?>() { override fun initialValue(): Int? = null }
    /** In the group with Wi-Fi Direct after all; [gip] is its owner. */
    class InByDirect(val gip: String) : Exception("in the group with Wi-Fi Direct")

    /** The host hasn't opened it yet and will say so (one hotspot straight after the other): nothing is asked before that. */
    val later = object : ThreadLocal<Boolean>() { override fun initialValue() = false }
    /** Asks the host whether its network is still open: yes, no, or null (it can't be asked, or its Velox is older). */
    val stillOpen = object : ThreadLocal<(() -> Boolean?)?>() { override fun initialValue(): (() -> Boolean?)? = null }
    /** "It's up" from the host: network → when (µs since the start of this phone), -1: it couldn't open it. */
    private val told = java.util.concurrent.ConcurrentHashMap<String, Long>()
    fun hostSaid(ssid: String, up: Boolean) { told[ssid] = if (up) micros() else -1L }
    fun forgetTold(ssid: String) { told.remove(ssid) }
    private fun micros() = android.os.SystemClock.elapsedRealtime() * 1000

    /** Counts the joins: a newer one takes the older one's place, with its question (v0.2.5.5). */
    private val joinNo = java.util.concurrent.atomic.AtomicInteger()
    /** The network being joined right now, and the host's number for it. */
    @Volatile var joining: String? = null; private set
    @Volatile private var joiningNo = 0L
    @Volatile private var closedThere = ""
    val hostNo = object : ThreadLocal<Long>() { override fun initialValue() = 0L }

    /** The new kind of WPA2 and WPA3 together, which some phones can't open although Velox asked for WPA2 (the Red Magic with the OnePlus). */
    private fun newLock(r: android.net.wifi.ScanResult?) = r?.capabilities?.let { it.contains("RSNO") && it.contains("PSK") } == true
    private fun canSee() = Radios.locationOn() && androidx.core.content.ContextCompat.checkSelfPermission(Core.ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun joinNow(ssid: String, pass: String, pc: Boolean, before: Set<String>, auto: Boolean): Joined {
        val my = joinNo.incrementAndGet()
        if (joining != null) { Dbg.log("join", "a new try to join $ssid takes the place of the one for $joining"); val u = now() + 2_000; while (joining != null && now() < u) Thread.sleep(50) }
        joinStopped = false; skippedThere = ""; closedThere = ""; dialogUp = false; joinNote.value = ""; cameBack = false; handsOn = false
        val patient = patientHook; val asksHost = stillOpen.get()
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val other = joinPeer ?: SpeedState.testingWith() ?: SpeedState.helping?.id
        val peer = Core.peers.value.firstOrNull { it.id == other }
        val host = peer?.name ?: "the other device"
        val wait = WaitTeller(other, ssid)
        val canAsk = auto && Build.VERSION.SDK_INT >= 29; val sees = canSee()
        val t0 = now(); val from = micros()
        fun secs() = SpeedState.fmt((now() - t0) / 1000.0)
        var ask: Ask? = null; var asks = 0; var askAt = 0L; var refusedAt = 0L
        var leftAt = 0L         // the phone has left its network: Android is on its way in, and isn't disturbed for 12 s (v0.2.5)
        var last = now(); var popup = false; var lastNote = ""; var askedAt = 0L; var tapMs = 0L; var gone = false
        var seen: android.net.wifi.ScanResult? = null
        var searched = 0; var none = false; var awayAt = 0L; var hostAsked = false; var toldAt = 0L; var dialogEnd = 0L
        // Open already, unless the host opens it later and says so. [since]: only what's seen from then on counts.
        val late = later.get() == true
        var upAt = if (late) 0L else t0; var since = if (late) from else from - 1_000_000L
        val quiet = quietJoin.get() == true
        var direct = lastTry.get().takeIf { !pc && Build.VERSION.SDK_INT >= 29 }
        joining = ssid; joiningNo = hostNo.get() ?: 0L
        listAge(wm).let { a -> Dbg.log("join", "$ssid: Velox ${if (Alerts.foreground) "is" else "isn't"} on screen, Wi-Fi lock off, Android's list is ${if (a < 0) "empty" else "$a s old"}${if (late) " · $host opens it in a moment" else ""}${if (!sees) " · this phone can't look for networks (Location is off or not allowed)" else ""}") }
        // Moving by itself never asks anyone anything: not approved yet, or not found by itself, means "not now".
        if (quiet && (!approved(ssid) || !canAsk || !Alerts.foreground)) { joining = null; throw IllegalStateException("it needs your tap to join $ssid") }
        fun showPopup(why: String) {
            if (quiet) throw IllegalStateException("$ssid didn't come up by itself")
            popup = true
            other?.let { Core.ctx.prefs().edit().putBoolean("hs_quiet_$it", false).apply() }
            manualJoin.value = ssid to pass; askedByHand += ssid
            askedAt = now()
            Dbg.log("join", "question on this phone after ${secs()} s: join $ssid ($why) · by Velox; it stays until you're on it, or Cancel")
            if (SpeedState.running.value) SpeedState.line("Join $ssid to test this route (waiting for you)")
            // Over another app: the Wi-Fi settings, if Velox may show them there. In Velox, the message has its button.
            if (!Alerts.visible && canOverlay() && screenOn()) openWifi()
            Alerts.askToJoin(ssid, pc)
            wait.start(); patient?.invoke()
        }
        fun startAsking(s: android.net.wifi.ScanResult?) {
            try { ask = startAsk(ssid, pass, s); asks++; askAt = now(); refusedAt = 0L; dialogEnd = 0L } catch (e: Exception) { Dbg.log("join", "Android can't be asked: ${e.message}"); asks = 99; showPopup("Android can't be asked here") }
        }
        // The new lock, seen on the air, and this phone wasn't let in: neither Android nor the user is asked for it again.
        fun refusedBy(why: String): LockRefused { Dbg.log("join", "$ssid has the new lock (${seen?.capabilities}), and this phone doesn't get in ($why): not asked for it again"); return LockRefused("${Core.myName} can't open the lock of $host's hotspot") }
        try {
            while (!Budget.stopped) {
                if (my != joinNo.get()) throw UserSkipped("a newer try took its place")
                // On it already: by Android's join, by the user's own tap in Wi-Fi settings, or by itself.
                ask?.let { a -> if (a.got.isDone) { val j = landed(a, a.got.get()); ask = null; Budget.onStop { a.leave() }
                    if (!popup && tapMs < 1_000) other?.let { Core.ctx.prefs().edit().putBoolean("hs_quiet_$it", true).apply() }
                    // Android doesn't tell an app who tapped: what Velox knows is written, nothing more (v0.2.5.5).
                    Dbg.log("join", "$ssid joined after ${secs()} s · " + if (tapMs >= 1_000) "Android's question had been open for ${tapMs / 1000} s: a tap on Connect, or Android by itself (it doesn't say)" else if (popup) "behind Velox's message, by Android" else "by Velox, without a question"); return j } }
                val byHand = alreadyOn(ssid, pc) ?: if (popup) wifiNets().firstOrNull { Proto.net(it.ip) !in before && (!pc || it.ip.startsWith("192.168.137.")) }?.let { bound(it, "joined by hand") } else null
                if (byHand != null) {
                    // It may be Velox's own request that brought it here, and Android says so a little later. Letting go of that request now
                    // would take the network away again (v0.2.5.5; 29 Dec: 0.9 s of patience, and Velox hung up its own link).
                    val a = ask
                    if (a != null && !a.refused) {
                        val u = now() + 10_000
                        while (now() < u && !a.got.isDone && !a.refused && !Budget.stopped) { Budget.hold(); Thread.sleep(100) }
                        if (a.got.isDone) continue
                    }
                    Dbg.log("join", "$ssid joined after ${secs()} s · " + if (popup) "by hand, with Velox's message open for ${(now() - askedAt) / 1000} s" else "by: not known")
                    ask = null; backToVelox()
                    if (a == null || a.refused) return byHand
                    // Still no word: the request stays open as long as the link lives.
                    return Joined(byHand.factory, byHand.network, byHand.gateway, byHand.myIp) { a.leave() }
                }
                // The button to Wi-Fi settings was pressed: Velox's own request doesn't knock at the same moment as the user's tap.
                if (handsOn) { handsOn = false; ask?.leave(); ask = null; refusedAt = now() }
                if (closedThere.isNotEmpty()) throw IllegalStateException("$closedThere closed its hotspot again")
                if (joinStopped || (popup && manualJoin.value == null)) throw UserSkipped(if (skippedThere.isNotEmpty()) "skipped by $skippedThere" else if (SpeedState.running.value || SpeedState.helping != null) "skipped by you" else "cancelled by you")

                val t = now(); val dt = t - last; last = t
                // A sign of life for the host while this phone looks for it: it isn't "nothing happened for 20 s" there.
                if (peer != null && t - toldAt > 3_000) { toldAt = t; sign(peer, Proto.obj("t" to "join_look", "ssid" to ssid)) }
                if (upAt == 0L) {
                    val w = told[ssid]
                    if (w != null && w < 0) throw IllegalStateException("$host couldn't open its hotspot")
                    if (w != null) { upAt = t; since = w - 1_000_000L; Dbg.log("join", "$host says $ssid is open, after ${secs()} s") }
                    else if (t - t0 > 60_000) throw IllegalStateException("$host's hotspot never came up")
                }
                // Android's own question is over Velox (Velox still shows behind it).
                val open = ask != null && !ask!!.refused && !Alerts.foreground && Alerts.visible && !approved(ssid, seen?.BSSID ?: "")
                if (dialogUp && !open) dialogEnd = t
                dialogUp = !popup && open
                if (dialogUp) { tapMs += dt; dialogEnd = 0L; wait.start(); patient?.invoke() }
                val away = before.isNotEmpty() && wifiNets().none { Proto.net(it.ip) in before }
                if (leftAt == 0L && ask != null && !ask!!.refused && away) { leftAt = t; Dbg.log("join", "Android has left the old network after ${secs()} s: waiting for it to arrive") }
                val arriving = leftAt > 0 && t - leftAt < 12_000 && ask?.refused != true
                // Joining by hand: out of the old network and back on it again means it was refused there (seen three times in a row, 29 Dec).
                if (popup && newLock(seen)) { if (away) gone = true else if (gone) throw refusedBy("tried by hand, and back on the old network") }

                // Two searches: 2 s after it's open (a group that just came up isn't on the air at once) and at 9 s. One the host opens later
                // and says nothing about is looked for at 12 s and 25 s: seeing it is as good as its word.
                val due = if (upAt > 0) longArrayOf(upAt + 2_000, upAt + 9_000) else longArrayOf(t0 + 12_000, t0 + 25_000)
                if (seen == null && sees && searched < 2 && t >= due[searched]) { searched++; if (!Scans.ask("$ssid (search $searched)")) none = true }
                if (seen == null) lookFor(ssid, wm, since)?.let { s ->
                    seen = s
                    Dbg.log("join", "$ssid seen after ${secs()} s · lock ${s.capabilities}")
                    if (upAt == 0L) { upAt = t; Dbg.log("join", "$ssid is on the air: that's as good as $host's word") }
                }
                direct?.let { ch ->
                    if (seen != null) {
                        direct = null
                        val gip = try { joinP2pNow(ssid, pass, ch, quick = true) } catch (e: Exception) { Dbg.log("join", "Wi-Fi Direct didn't get in now either (${e.message}): as ordinary Wi-Fi"); null }
                        if (gip != null) throw InByDirect(gip)
                    } else if (upAt > 0 && t - upAt > 9_500) direct = null
                    last = now()
                    if (direct != null) { Budget.hold(); Thread.sleep(200) }
                }
                if (direct != null) continue

                ask?.let { a -> if (a.refused && refusedAt == 0L) {
                    refusedAt = t; val no = Build.VERSION.SDK_INT >= 34 && failWhy == WifiManager.STATUS_LOCAL_ONLY_CONNECTION_FAILURE_USER_REJECT
                    Dbg.log("join", "Android didn't join $ssid (${if (no) "you said no" else "refused, closed, or not found"})"); a.leave()
                    if (newLock(seen) && !no) { if (popup) throw refusedBy("Android's join failed"); ask = null; showPopup("it has the new lock and Android wasn't let in: by hand first") } else
                    if (!popup && asks == 1 && !no && seen != null && approved(ssid, seen?.BSSID)) { ask = null; asks = 0 } else if (!popup) showPopup("it didn't work by itself")
                } }
                // Asked for a long time, no question on screen any more and not on the way there: that try is over.
                ask?.let { a -> if (!a.refused && !popup && !dialogUp && !arriving && t - askAt > 6_000 && t - maxOf(askAt, dialogEnd) > (if (dialogEnd > 0) 6_000 else 25_000)) {
                    Dbg.log("join", "nothing came of Android's join of $ssid in ${(t - askAt) / 1000} s")
                    a.leave(); ask = null; refusedAt = t
                    if (newLock(seen) && popup) throw refusedBy("Android found it and never got in")
                    showPopup("Android didn't join it")
                } }

                if (Alerts.visible) awayAt = 0L else if (awayAt == 0L) awayAt = t
                val up = upAt > 0; val upFor = if (up) t - upAt else 0L
                if (up && !popup && ask == null && asks == 0) when {
                    !canAsk -> showPopup("Android can't be asked here")
                    // Not on screen: Android lets an app neither search nor ask then.
                    !Alerts.visible -> if (t - awayAt >= 1_500) showPopup("Velox isn't on screen")
                    !Alerts.foreground -> {}
                    seen != null -> {
                        if (quiet && !approved(ssid, seen!!.BSSID)) throw IllegalStateException("it needs your tap to join $ssid")
                        startAsking(seen)
                    }
                    quiet -> if (upFor > 20_000 || none && upFor > 10_000) throw IllegalStateException("$ssid wasn't found by itself")
                    !sees && upFor > 1_500 -> startAsking(null)
                    none && upFor > 10_000 -> startAsking(null)
                    upFor > 20_000 -> {
                        if (!hostAsked) { hostAsked = true; val o = asksHost?.invoke(); Dbg.log("join", "$ssid isn't in the list after ${upFor / 1000} s · $host ${if (o == null) "can't be asked" else if (o) "says it's open" else "says it's closed"}"); if (o == false) throw IllegalStateException("$host's hotspot isn't open any more") }
                        startAsking(null)
                    }
                }
                // Velox was left while Android was joining.
                else if (!popup && !arriving && ask != null && !Alerts.visible && t - awayAt >= (if (ask?.refused == false) 15_000L else 3_000L)) showPopup("Velox has been off the screen for ${(t - awayAt) / 1000} s")
                // Behind the message, only for a network Android joins without a question.
                else if (popup && canAsk && Alerts.foreground && (ask == null || ask!!.refused) && asks < 6 && seen != null && approved(ssid, seen!!.BSSID) && t - refusedAt > 8_000) startAsking(seen)

                if (popup) {
                    // One line of help, only once the user is back in Velox without being on it (or Wi-Fi is off).
                    val on = if (cameBack && Radios.wifiOn()) currentSsid() else null
                    val note = when {
                        !Radios.wifiOn() -> "Wi-Fi is off. Turn it on to see $ssid."
                        !cameBack -> ""
                        Build.VERSION.SDK_INT <= 30 && !Radios.locationOn() -> "Location is off: on this Android it has to be on to see Wi-Fi networks."
                        !ourName(ssid) -> "Doesn't connect? Your phone may have an old password: forget $ssid, then use this one."
                        seen == null -> "Not in the list? Turn Wi-Fi off and on."
                        on != null && on != ssid -> "You're on $on. Not in the list? Turn Wi-Fi off and on."
                        else -> "Not in the list? Turn Wi-Fi off and on."
                    }
                    if (note != lastNote) { lastNote = note; joinNote.value = note }
                }
                Budget.hold()
                Thread.sleep(300)
            }
            throw UserSkipped("stopped")
        } finally {
            ask?.leave()
            dialogUp = false
            if (my == joinNo.get() || joining == ssid) { joining = null; joiningNo = 0L }
            if (popup) { if (my == joinNo.get()) { manualJoin.value = null; joinNote.value = ""; Alerts.doneJoining() }; Dbg.log("join", "question gone after ${(now() - askedAt) / 1000} s: ${if (closedThere.isNotEmpty()) "$closedThere closed it" else if (joinStopped) "Skip or Cancel" + if (skippedThere.isNotEmpty()) " · by $skippedThere" else " · by you" else "it's joined, or over · by itself"}") }
            SpeedState.waitedForTap(tapMs + if (popup) now() - askedAt else 0L)
            wait.end()
        }
    }

    @Volatile private var btSignAt = 0L
    /** A sign of life for the host: over the link, and without one over Bluetooth, every 12 s (v0.2.5.6: it closed under an open question). */
    private fun sign(p: Peer, m: JSONObject) {
        if (Core.send(p, m) || !p.btHeard || !Turn.knows6(p) || now() - btSignAt < 12_000) return
        btSignAt = now()
        kotlin.concurrent.thread(isDaemon = true) { Dbg.with(p); Beacon.tell(p, m) }
    }

    /**
     * Tells the other device "waiting for … to join": a sign of life every 3 s while it lasts, and the end again and
     * again until it's sure to have arrived (one message, sent while the phone changed networks, got lost every time).
     */
    private class WaitTeller(val other: String?, val ssid: String) {
        private val id = java.util.UUID.randomUUID().toString().take(8)
        @Volatile private var on = false
        private var t0 = 0L
        private fun peer() = Core.peers.value.firstOrNull { it.id == other }
        private fun msg(v: Boolean) = Proto.obj("t" to "join_wait", "ssid" to ssid, "on" to v, "hb" to true, "wid" to id, "ms" to now() - t0)
        fun start() {
            if (on || other == null) return
            on = true; t0 = now()
            kotlin.concurrent.thread(isDaemon = true, name = "join-wait") { while (on) { peer()?.let { sign(it, msg(true)) }; Thread.sleep(3000) } }
        }
        fun end() {
            if (!on) return
            on = false
            kotlin.concurrent.thread(isDaemon = true, name = "join-wait-end") {
                for (gap in longArrayOf(0, 1500, 3000, 5000, 8000, 10_000)) { Thread.sleep(gap); val p = peer() ?: return@thread; if (!Core.send(p, msg(false)) && gap == 5000L) Core.sendAny(p, msg(false)) }
            }
        }
    }

    /**
     * v0.2.2, "Leave your router for this transfer?": the phone moves its whole Wi-Fi onto [ssid] (no hopping between two
     * channels). Android's "Save this network?" first (it joins right after), then the pop-up if it stays on the router.
     */
    fun joinFully(ssid: String, pass: String, pc: Boolean): Joined {
        joinStopped = false
        alreadyOn(ssid, pc)?.let { return it }
        val before = wifiNets().map { Proto.net(it.ip) }.toSet()
        saveFirst(ssid, pass, pc, before)?.let { return it }
        return joinPatiently(ssid, pass, pc, before, auto = false)
    }

    /** The other device is waiting for its user to join this device's network: (peer id, network). */
    val remoteJoin = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)

    @Volatile private var rjFrom = 0L; @Volatile private var rjAt = 0L; @Volatile private var rjHb = false; @Volatile private var rjWid = ""
    private val rjEnded = java.util.Collections.synchronizedSet(HashSet<String>())

    /** [wid]: which wait this is, so a late "it's over" (or a late sign of life) can't touch another one. */
    fun onRemoteJoin(p: Peer, ssid: String, on: Boolean, hb: Boolean = false, wid: String = "", ms: Long = 0L) {
        if (!on) { if (wid.isNotEmpty()) rjEnded += wid; if (remoteJoin.value?.first == p.id && (wid.isEmpty() || wid == rjWid)) remoteDone(p, "joined, or cancelled there"); return }
        if (wid.isNotEmpty() && wid in rjEnded) return
        rjAt = now(); rjHb = hb; rjWid = wid
        if (remoteJoin.value == p.id to ssid) return
        remoteJoin.value = p.id to ssid; rjFrom = now() - ms.coerceIn(0L, 600_000L)      // it may have been asked while this phone couldn't hear it (v0.2.5.5)
        SpeedState.line("Waiting for ${p.name} to join $ssid…")
        // Our side of the test waits too: its clock is held while the other device's message is open. Without a sign of
        // life the line goes by itself: 30 s while connected (v0.2.5.5: after a tap on Connect it's between networks for
        // 5 to 20 s, and the connection here doesn't know yet; 10 s closed the hotspot in front of it), 45 s while the phone is between networks (v0.2.3).
        kotlin.concurrent.thread(isDaemon = true) {
            while (remoteJoin.value?.first == p.id) {
                Budget.hold(); Thread.sleep(700)
                SpeedState.tapThere = p.name
                val quiet = now() - rjAt
                if (rjHb && quiet > (if (p.control != null) 30_000 else 45_000)) remoteDone(p, "no sign of life for ${quiet / 1000} s")
            }
        }
    }

    /** The wait for [p] is over, whatever told us so: the link is up, a result came, or a new test or transfer starts. */
    fun remoteDone(p: Peer, why: String) {
        if (remoteJoin.value?.first != p.id) return
        remoteJoin.value = null; SpeedState.waitedForTap(now() - rjFrom)
        Dbg.log("join", "no longer waiting for ${p.name} to join ($why)")
    }

    /** A newer pick: the join that's waiting ends. */
    fun stopJoin() { joinStopped = true; manualJoin.value = null }
    /** [p] closed the network number [no] that this phone is still trying to join: the question goes, and says why (v0.2.5.5). */
    fun hostClosed(p: Peer, no: Long) {
        if (no <= 0 || joining == null || joiningNo != no || joinPeer != p.id) return
        Dbg.log("join", "${p.name} closed $joining: this phone stops asking for it"); closedThere = p.name; joinStopped = true; manualJoin.value = null
    }

    @Volatile private var skippedThere = ""
    /** The other device pressed Skip. */
    fun remoteSkip(who: String = "") { skippedThere = who; joinStopped = true; manualJoin.value = null; remoteJoin.value = null }

    /** Skip from this device: ends the wait on both. */
    fun skipJoin() {
        joinStopped = true
        manualJoin.value = null
        remoteJoin.value?.let { (id, _) -> Core.peers.value.firstOrNull { it.id == id }?.let { Core.sendAny(it, Proto.obj("t" to "join_skip")) } }
        remoteJoin.value = null
    }

    /** When the other device last said that it's looking for this phone's hotspot. */
    @Volatile var lookedAt = 0L
    /** The other device in the join being waited for (it shows "Waiting for … to join" and can Skip too). */
    @Volatile var joinPeer: String? = null

    /**
     * Joins a hotspot (the PC's when [pc], or a phone's hotspot or group) as ordinary Wi-Fi. Android's in-memory join
     * first, quietly, then the pop-up that stays ([joinPatiently]). Every socket to it is bound to that network.
     */
    fun joinWifi(ssid: String, pass: String, pc: Boolean = true, @Suppress("UNUSED_PARAMETER") allowManualAsked: Boolean = true): Joined {
        wrongHotspot = null
        alreadyOn(ssid, pc)?.let { return it }
        // A PC's hotspot: the PC is asked whether it's still open (v0.2.5.5).
        if (pc && stillOpen.get() == null) (joinPeer ?: SpeedState.helping?.id)?.let { id -> Core.peers.value.firstOrNull { it.id == id } }?.let { q ->
            stillOpen.set { if (!Turn.knows5(q) || q.control == null) null else PhoneSwitch.askOpen(q, ssid) }
            try { return joinWifi(ssid, pass, pc) } finally { stillOpen.set(null) }
        }
        // Wi-Fi is switching networks right now (on, but on none): wait for it to land before judging (up to 8 s).
        if (pc && Radios.wifiOn() && wifiNets().isEmpty()) {
            Dbg.log("join", "Wi-Fi is switching: waiting for it to settle")
            val until = now() + Budget.cap(8_000)
            while (now() < until && !Budget.stopped && wifiNets().isEmpty()) Thread.sleep(300)
            alreadyOn(ssid, pc)?.let { return it }
        }
        Home.leaving()
        val before = wifiNets().map { Proto.net(it.ip) }.toSet()
        if (Build.VERSION.SDK_INT < 29) try { return joinOldWay(ssid, pass, before) }
            catch (e: Exception) { if (Budget.stopped) throw e; Dbg.log("join", "Android 9 or older: ${e.message}") }
        return joinPatiently(ssid, pass, pc, before)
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

    /**
     * True once this phone has joined [ssid] through Android's prompt: no prompt any more, but only for that exact access point
     * and only when Velox names it (v0.2.5.5; 29 Dec: asked by name alone, Android put its question up every single time).
     */
    fun approved(ssid: String, at: String? = null) = (Core.ctx.prefs().getString("hs_at_$ssid", "") ?: "").let { it.isNotEmpty() && (at == null || it == at.lowercase()) }

    /** Android 9 and older: the network is added to Wi-Fi settings for a while. */
    private fun joinOldWay(ssid: String, pass: String, before: Set<String>): Joined {
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val prev = wm.connectionInfo?.networkId ?: -1
        val conf = WifiConfiguration().apply { SSID = "\"$ssid\""; preSharedKey = "\"$pass\"" }
        val id = wm.addNetwork(conf)
        wm.disconnect(); wm.enableNetwork(id, true); wm.reconnect()
        val leave: () -> Unit = {
            try { wm.removeNetwork(id); if (prev != -1) wm.enableNetwork(prev, true); wm.reconnect() } catch (_: Exception) {}
        }
        val until = now() + maxOf(15_000L, Budget.cap(25_000))
        while (now() < until && !Budget.stopped) {
            wifiNets().firstOrNull { Proto.net(it.ip) !in before || wm.connectionInfo?.ssid == "\"$ssid\"" }?.let {
                Thread.sleep(800)
                return Joined(it.net.socketFactory, it.net, it.gw, it.ip, leave)
            }
            Budget.hold(); Thread.sleep(400)
        }
        leave()
        throw IllegalStateException("couldn't join $ssid in time")
    }

    /** Joins the PC's hotspot, measures, reports back, and leaves (the PC's route race). */
    fun joinHotspotAndTest(p: Peer, j: JSONObject) {
        val ssid = j.getString("ssid"); val pass = j.getString("pass")
        val own = !Budget.active; val tap0 = SpeedState.waitMs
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
            val (up, down, bestN) = Speed.measure(ip, "hotspot", "Hotspot", factory, p.id)
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val kept = Build.VERSION.SDK_INT >= 31 && try { wm.isStaConcurrencyForLocalOnlyConnectionsSupported } catch (_: Exception) { false }
            result = Proto.obj("t" to "hotspot_result", "odd_up" to Speed.odd.first, "odd_down" to Speed.odd.second, "tapped" to (SpeedState.waitMs > tap0), "ok" to (up > 0 || down > 0), "up" to up, "down" to down, "rtt" to rtt,
                "streams" to bestN, "keptWifi" to kept, "freq" to Platform.linkInfo().optInt("freq"), "rid" to java.util.UUID.randomUUID().toString())
            SpeedState.line("Hotspot measured: ${Core.myName} → ${p.name} ${SpeedState.mb(up)}, back ${SpeedState.mb(down)}")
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
    /** The PC hotspot this phone is on: name and password (to move the whole phone onto it, if you say so). */
    @Volatile private var creds: Pair<String, String>? = null
    fun hotspotFreq(): Int = joined?.freq() ?: 0
    /** Joined next to the phone's own Wi-Fi, not instead of it. */
    fun sideBySide() = joined?.inMemory == true
    fun sideNetwork(): Network? = if (joined?.inMemory == true) joined?.network else null

    /** "Leave your router for this transfer": the phone's whole Wi-Fi moves onto the PC's hotspot. False: as it was. */
    fun moveFully(p: Peer): Boolean {
        val (ssid, pass) = creds ?: return false
        // The PC keeps its hotspot open while this phone is between networks.
        Core.sendAny(p, Proto.obj("t" to "route_hold", "ms" to 240_000))
        val old = joined; joined = null
        p.routeFactory = null; p.routeIp = null
        old?.leave()
        Thread.sleep(1500)
        fun use(jn: Routes.Joined): Boolean {
            joined = jn; peer = p
            val ip = jn.gateway?.takeIf { it.startsWith("192.168.137.") } ?: "192.168.137.1"
            p.routeIp = ip
            p.routeFactory = Routes.reachVia(jn, ip) ?: return false
            p.activeRoute = "hotspot"
            val cc = ControlConn(Proto.connect(ip, Proto.KIND_CONTROL, null, p.routeFactory ?: jn.factory), outgoing = true)
            cc.send(Core.hello(cc))
            kotlin.concurrent.thread(isDaemon = true) { cc.loop() }
            return true
        }
        try { if (use(Routes.joinFully(ssid, pass, true))) return true }
        catch (e: Exception) { Dbg.log("switch", "leaving the router: ${e.message}") }
        // Not moved: back on the hotspot next to the router, as before.
        try { use(Routes.joinWifi(ssid, pass, true)) }
        catch (e: Exception) { Dbg.log("switch", "back on the hotspot: ${e.message}"); clear(p); Core.sendAny(p, Proto.obj("t" to "route_close")) }
        return false
    }

    /**
     * Asks the PC (which leads every link between the two) to set [route] up now, next to whatever is running. True if
     * it's up. [quiet]: only if nobody has to tap anything. The PC's reason for a no is kept for the card.
     */
    fun force(p: Peer, route: String, quiet: Boolean = false): Boolean {
        val f = CompletableFuture<JSONObject>()
        Core.pending["route:" + p.id] = f
        if (!Core.sendAny(p, Proto.obj("t" to "route_want", "bytes" to 0L, "force" to route, "bg" to true, "quiet" to quiet))) { Core.pending.remove("route:" + p.id); PhoneSwitch.lastFail = "${p.name} isn't connected"; return false }
        // Waiting for the user to join has no limit; otherwise 100 s is plenty.
        val t0 = now(); var held = 0L; var r: JSONObject? = null
        while (r == null && now() - t0 - held < (if (route == Wfd.KEY) 185_000 else 100_000)) {
            r = try { f.get(500, TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
            if (Routes.waitingForUser()) held += 500
        }
        Core.pending.remove("route:" + p.id)
        if (r?.optString("t") != "route_active") { PhoneSwitch.lastFail = r?.optString("reason")?.ifEmpty { null } ?: joinFail.ifEmpty { if (r == null) "${p.name} didn't answer in time" else "it didn't come up" }; joinFail = ""; return false }
        joinFail = ""
        return Core.awaitControl(p, 10_000)
    }
    /** Why this phone's own side of the last switch failed. */
    @Volatile private var joinFail = ""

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
                Routes.joinPeer = p.id
                Routes.quietJoin.set(j.optBoolean("quiet"))
                val jn = try { Routes.joinWifi(ssid, j.getString("pass"), allowManualAsked = true) } finally { Routes.quietJoin.set(false); Routes.patientHook = null; Routes.joinPeer = null; runOf.remove(s); if (own) Budget.finish() }
                if (s.isNotEmpty() && cancelled == s) {
                    // The PC moved on while we were joining: don't adopt a switch nobody leads any more.
                    jn.leave(); Dbg.log("route", "joined after the PC gave up; leaving"); return
                }
                joined = jn; peer = p; creds = ssid to j.getString("pass")
                p.routeIp = jn.gateway?.takeIf { it.startsWith("192.168.137.") } ?: ip.ifEmpty { "192.168.137.1" }
                p.routeFactory = Routes.reachVia(jn, p.routeIp!!) ?: throw IllegalStateException("joined, but the PC doesn't answer")
                Routes.checkWho(p, p.routeIp!!, p.routeFactory)
                p.activeRoute = "hotspot"
                // Move the control connection onto the hotspot.
                val c = Proto.connect(p.routeIp!!, Proto.KIND_CONTROL, null, p.routeFactory ?: jn.factory)
                val cc = ControlConn(c, outgoing = true)
                cc.send(Core.hello(cc))
                kotlin.concurrent.thread(isDaemon = true) { cc.loop() }
            } else if (route == "direct") {
                // The group is already up (p2p_create); the PC dials us on 192.168.49.1.
                p.activeRoute = "direct"; peer = p
            }
        } catch (e: Exception) {
            if (s.isNotEmpty() && cancelled == s) { clear(p); return }
            joinFail = e.message ?: "this phone couldn't join"
            val hint = Routes.wrongHotspot?.takeIf { route == "hotspot" }?.let { " · this phone was on another PC's hotspot ($it): in Wi-Fi settings, forget it or turn off its auto-connect" } ?: ""
            if (e is UserSkipped) p.add(InfoEvent("Not joining the hotspot (${e.message}); going on without it"))
            else p.add(InfoEvent("Route switch failed (${e.message})$hint; staying on the router"))
            clear(p)
            Core.send(p, Proto.obj("t" to "route_failed", "reason" to (e.message ?: "join failed"), "sid" to s, "notseen" to (e is NotSeen), "declined" to (e is UserSkipped)))
        }
    }

    fun onActive(p: Peer, j: JSONObject) {
        val r = j.optString("route")
        if (r == Wfd.KEY && p.activeRoute == r) { Core.pending["route:" + p.id]?.complete(j); return }      // it's up already (see Wfd)
        p.activeRoute = r
        if (r == "direct") {
            // Send to the PC's address on the group, never its router address: a PC on a cable stays reachable
            // there, and files would crawl through the router (seen: "via Wi-Fi Direct · 192.168.1.228", 10 MB/s).
            val mine = Routes.p2pIp()
            val ip = j.optString("ip").ifEmpty { null }
                ?: p.control?.remoteIp?.takeIf { mine != null && Proto.net(it) == Proto.net(mine) }
            if (ip != null) { Proto.learn(ip, "direct"); p.routeIp = ip; p.routeFactory = null; p.linkHow = "us" }
            Dbg.log("route", "the PC is on this phone's hotspot at ${ip ?: "unknown address"}")
        }
        p.add(InfoEvent("Now on ${p.nameOf(r)}"))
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
    /** A file runs over it. */
    fun inUse() = peer?.let { Clean.running(it) } == true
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
        p.routeIp = null; p.routeFactory = null; p.activeRoute = null; p.closesIdle = false
        p.control?.let { if (Proto.routeOf(it.remoteIp) != "router") it.close() }
    }
}

/** The network to join isn't on the air (as far as this phone can see): the host should restart it. */
class NotSeen(msg: String) : Exception(msg)
/** The other device's hotspot has a lock this phone can't open (v0.2.5.5): the other one hosts instead, and nobody types a password that can't work. */
class LockRefused(msg: String) : Exception(msg)
/** The user said no to the Wi-Fi pop-up (closed it, put the phone away): not a failure of the route. */
class UserSkipped(msg: String) : Exception(msg)
