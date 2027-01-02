package com.ashesremain.velox.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Real Wi-Fi Direct with a PC (v0.2.5.6, being tested): the phone's part of Wfd.cs on the PC, which leads. Not to be confused with "direct" with a PC,
 * which is this phone's network joined as ordinary Wi-Fi, a hotspot. Behind one switch in the settings; off on one of the two is
 * enough, and then nothing here runs. Its key is "wfd". Auto knows nothing about it, and between two phones nothing changes.
 */
object Wfd {
    const val KEY = "wfd"
    /** What it's called between the devices, in a test's lines. On every screen: "Wi-Fi Direct". */
    const val WIRE = "P2P"
    const val NEW = "being tested · Auto doesn't use it yet"
    val can get() = Build.VERSION.SDK_INT >= 29
    var on: Boolean
        get() = Core.ready && can && Core.ctx.prefs().getBoolean("wfd_on", true)
        set(v) {
            Core.ctx.prefs().edit().putBoolean("wfd_on", v).apply(); log("switched ${if (v) "on" else "off"} in the settings")
            thread(isDaemon = true) {
                if (!v) link?.let { shut(it.p) }
                for (p in Core.allPeers()) { if (!v && p.manualRoute == KEY) p.manualRoute = null; if (p.plat == "windows" && p.control != null) Core.send(p, Proto.obj("t" to "wfd_on", "on" to on)) }
                Core.publish()
            }
        }
    /** Both have it, and it's on on both. */
    fun with(p: Peer) = p.plat == "windows" && p.wfd && on
    /** Who hosts, as picked by hand on one of the two (v0.2.5.7): "us", "them", or "" when nobody said. Velox never changes a picked host. */
    fun pick(p: Peer): String = if (Core.ready) Core.ctx.prefs().getString("wfd_pick_" + p.id, "") ?: "" else ""
    fun want(p: Peer, us: Boolean, tell: Boolean = true) {
        Core.ctx.prefs().edit().putString("wfd_pick_" + p.id, if (us) "us" else "them").apply(); log("picked: ${if (us) Core.myName else p.name} hosts")
        if (tell) Core.sendAny(p, Proto.obj("t" to "wfd_want", "me" to us)); Core.publish()
    }
    /** "Wi-Fi Direct · SuperX hosts": the open one, else the picked one. */
    fun label(p: Peer): String { val w = if (p.activeRoute == KEY && p.linkHow.startsWith("wfd_")) p.linkHow.substring(4) else pick(p); return if (w.isEmpty()) "Wi-Fi Direct" else "Wi-Fi Direct · ${if (w == "us") Core.myName else p.name} hosts" }
    private fun log(s: String) = Dbg.log("wfd", s)
    fun start() = log("real Wi-Fi Direct with a PC is ${if (on) "on" else "off"} (settings)")

    private class Link(val p: Peer, val weHost: Boolean, val no: Long) { @Volatile var theirs = "" }
    @Volatile private var link: Link? = null
    private val gate = Any()

    fun onMessage(p: Peer, j: JSONObject) {
        val no = j.optLong("no")
        when (val t = j.optString("t")) {
            "wfd_on" -> { p.wfd = j.optBoolean("on"); log("${p.name}: ${if (p.wfd) "on" else "off"}"); Core.publish() }
            "wfd_want" -> if (Trust.accepted(p)) want(p, !j.optBoolean("me"), tell = false)
            "wfd_q" -> if (Trust.accepted(p)) thread(isDaemon = true) {
                val (ok, ms) = inet()
                Core.sendAny(p, Proto.obj("t" to "wfd_a", "no" to no, "inet" to ok, "ms" to ms, "router" to Home.onRouter(), "freq" to Routes.groupFreqNow()))
            }
            "wfd_join", "wfd_host" -> if (Trust.accepted(p)) thread(isDaemon = true, name = "velox-wfd") {
                Dbg.with(p); val lines = JSONArray(); fun say(s: String) { log(s); lines.put(s) }
                val a = if (!on) Proto.obj("ok" to false, "why" to if (can) "switched off in the settings" else "needs Android 10 or newer")
                else synchronized(gate) {
                    val own = !Budget.active; if (own) Budget.start(80_000)
                    try {
                        link?.let { shut(it.p) }
                        val l = Link(p, t == "wfd_host", j.optLong("link")); link = l; val t0 = now()
                        say("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · ${Platform.linkInfo().let { if (it.optInt("freq") > 0) "router on ${PhoneSwitch.bandText(it.optInt("freq"))}" else "no router" }}")
                        // Still on its way back to the router from the last link: first home, then the next one (v0.2.5.8).
                        if (Home.going || !Home.onRouter() && now() - Platform.wifiDownAt < 30_000) { val h0 = now(); if (Home.going) Home.await(10_000); while (!Home.onRouter() && now() - h0 < 8_000 && !Budget.stopped) Thread.sleep(200); say(if (Home.onRouter()) "home on the router after ${SpeedState.fmt((now() - h0) / 1000.0)} s" else "no router after ${SpeedState.fmt((now() - h0) / 1000.0)} s: going on") }
                        if (l.weHost) host(p, ::say) else join(p, l, j, ::say)
                    } catch (e: Exception) { log("didn't work: ${e.message}"); shut(p); Proto.obj("ok" to false, "why" to (e.message ?: e.javaClass.simpleName)) }
                    finally { if (own) Budget.finish() }
                }
                a.put("t", if (t == "wfd_join") "wfd_joined" else "wfd_hosting").put("no", no).put("lines", lines)
                Core.sendAny(p, a)
            }
            "wfd_use" -> link?.takeIf { it.p === p }?.let { l ->
                val ip = j.optString("ip").ifEmpty { l.theirs }
                if (ip.isEmpty()) return
                // What it is counts, never its address: Windows may use the hotspot's numbers for it too.
                Proto.learn(ip, KEY); p.linkHow = if (l.weHost) "wfd_us" else "wfd_them"; p.linkFreq = j.optInt("freq"); p.routeFactory = null; p.routeIp = ip; p.activeRoute = KEY
                p.add(InfoEvent("Now on Wi-Fi Direct (${if (l.weHost) Core.myName else p.name} hosts)", remote = true))
                Core.pending["route:" + p.id]?.complete(Proto.obj("t" to "route_active", "route" to KEY, "ip" to ip))
                Core.publish(); watch(l)
            }
            "wfd_end" -> thread(isDaemon = true) {
                Dbg.with(p); val was = p.activeRoute == KEY; synchronized(gate) { shut(p) }
                if (was) p.add(InfoEvent("Wi-Fi Direct closed; back on the router", remote = true))
                Core.sendAny(p, Proto.obj("t" to "wfd_ended", "no" to no)); Core.publish()
            }
        }
    }

    /** This phone opens its group, and says what it's called over Wi-Fi Direct: that's how Windows finds it. */
    private fun host(p: Peer, say: (String) -> Unit): JSONObject {
        val f = java.util.concurrent.CompletableFuture<JSONObject>(); Routes.hostP2p { f.complete(it) }
        val r = f.getNow(null) ?: Budget.await(f, 30_000) ?: throw IllegalStateException("no answer from Android in time")
        if (r.optString("t") != "p2p_ready") throw IllegalStateException(r.optString("reason").ifEmpty { "couldn't open a group" })
        val (name, mac) = Routes.p2pName()
        say("hosting ${r.optString("ssid")} on ${PhoneSwitch.bandText(r.optInt("freq"))}, seen by others as \"$name\"")
        p.add(InfoEvent("${p.name} joins over Wi-Fi Direct. If Android asks about an invitation, tap Accept.", remote = false))
        return Proto.obj("ok" to true, "ssid" to r.optString("ssid"), "pass" to r.optString("pass"), "ip" to r.optString("ip"), "freq" to r.optInt("freq"), "dev" to name, "mac" to mac)
    }

    /** Joins the PC's group the way Wi-Fi Direct devices pair with a button; its name and password only if that fails (v0.2.5.7: with a PC they never worked and cost 12 s). */
    private fun join(p: Peer, l: Link, j: JSONObject, say: (String) -> Unit): JSONObject {
        val t0 = now(); var how = "pairing"; var asked = true
        Routes.withPc.set(true)      // (this thread ends with it)
        val gw = try { Routes.joinP2pByName(j.optString("dev"), j.getString("ssid"), 35_000) }
            catch (e: Exception) {
                if (Budget.stopped) throw e
                say("by looking for it: ${e.message}. Now by name and password")
                how = "name and password"; asked = false; Budget.sleep(2_000)      // right after the other try Android says "busy"
                try { Routes.joinP2p(j.getString("ssid"), j.getString("pass"), 0) } catch (x: Exception) { log("by name and password: ${x.message}"); throw IllegalStateException(e.message ?: "it didn't get in") }
            }
        Proto.learn(gw, KEY); l.theirs = gw
        val mine = Routes.ipNear(gw) ?: Routes.p2pIp() ?: ""; val f = Routes.groupFreqNow()
        say("in the group by $how after ${SpeedState.fmt((now() - t0) / 1000.0)} s: $mine → $gw${if (f > 0) " on ${PhoneSwitch.bandText(f)}" else ""}")
        return Proto.obj("ok" to true, "ip" to mine, "gw" to gw, "how" to how, "asked" to asked, "freq" to f)
    }

    /** This phone's part is closed. */
    private fun shut(p: Peer) {
        val l = link; link = null
        if (p.activeRoute == KEY) { p.routeIp = null; p.routeFactory = null; p.activeRoute = null; p.linkHow = ""; p.lostAt = 0 }
        if (l != null) try { if (Routes.joinedP2p) Routes.leaveP2p() else Routes.removeP2p() } catch (e: Exception) { log("closing: ${e.message}") }
        Proto.forget(KEY); for (q in Core.allPeers()) { q.addrs.remove(KEY); q.seen.remove(KEY) }
        Core.publish()
    }

    /** The group ended by itself: files go on over the router. */
    private fun watch(l: Link) = thread(isDaemon = true, name = "velox-wfd-watch") {
        var gone = 0
        while (link === l && l.p.activeRoute == KEY) {
            Thread.sleep(1_500); gone = if (Routes.p2pIp() == null) gone + 1 else 0
            if (gone >= 2 && link === l) { log("the group ended · by: not known"); l.p.add(InfoEvent("Wi-Fi Direct ended")); Core.sendAny(l.p, Proto.obj("t" to "route_close")); synchronized(gate) { shut(l.p) }; return@thread }
        }
    }

    /** Is the internet still there over the Wi-Fi (mobile data doesn't count), and how fast does it answer? */
    private fun inet(): Pair<Boolean, Long> {
        val cm = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val n = cm.allNetworks.firstOrNull { x -> cm.getNetworkCapabilities(x)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } == true } ?: return false to 0L
        val t0 = now()
        for (ip in listOf("1.1.1.1", "8.8.8.8")) try { n.socketFactory.createSocket().use { it.connect(java.net.InetSocketAddress(ip, 443), 2_500) }; return true to now() - t0 } catch (_: Exception) {}
        return false to now() - t0
    }
}
