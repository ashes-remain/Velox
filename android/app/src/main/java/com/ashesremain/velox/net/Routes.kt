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

    fun hostP2p(p: Peer) {
        val ctx = Core.ctx
        try {
            val m = ctx.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
            val c = m.initialize(ctx, Looper.getMainLooper(), null)
            mgr = m; ch = c
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            SpeedState.line("Creating Wi-Fi Direct group…")
            m.removeGroup(c, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = create(p, m, c, wm)
                override fun onFailure(reason: Int) = create(p, m, c, wm)
            })
        } catch (e: Exception) {
            Core.send(p, Proto.obj("t" to "p2p_failed", "reason" to (e.message ?: "Wi-Fi Direct unavailable")))
        }
    }

    private fun create(p: Peer, m: WifiP2pManager, c: WifiP2pManager.Channel, wm: WifiManager) {
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() { Thread { report(p, m, c) }.start() }
            override fun onFailure(reason: Int) {
                Core.send(p, Proto.obj("t" to "p2p_failed", "reason" to "Group creation failed (code $reason). Is Wi-Fi on and Location allowed?"))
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
            Core.send(p, Proto.obj("t" to "p2p_failed", "reason" to (e.message ?: "Wi-Fi Direct error")))
        }
    }

    private fun report(p: Peer, m: WifiP2pManager, c: WifiP2pManager.Channel) {
        repeat(20) {
            val f = CompletableFuture<WifiP2pGroup?>()
            m.requestGroupInfo(c) { g -> f.complete(g) }
            val g = try { f.get(2, TimeUnit.SECONDS) } catch (_: Exception) { null }
            if (g != null && !g.passphrase.isNullOrEmpty()) {
                val freq = if (Build.VERSION.SDK_INT >= 29) g.frequency else 0
                SpeedState.line("Group ${g.networkName} ready${if (freq > 0) " on ${freq} MHz" else ""}")
                Core.send(p, Proto.obj("t" to "p2p_ready", "ssid" to g.networkName, "pass" to g.passphrase,
                    "ip" to "192.168.49.1", "freq" to freq))
                return
            }
            Thread.sleep(500)
        }
        Core.send(p, Proto.obj("t" to "p2p_failed", "reason" to "Group did not come up"))
    }

    fun removeP2p() {
        val m = mgr; val c = ch
        if (m != null && c != null) try {
            m.removeGroup(c, null)
        } catch (_: Exception) {}
        SpeedState.line("Wi-Fi Direct group removed")
    }

    /** Joins the PC's hotspot, measures, reports back, and leaves. */
    fun joinHotspotAndTest(p: Peer, j: JSONObject) {
        val ssid = j.getString("ssid"); val pass = j.getString("pass"); val ip = j.optString("ip", "192.168.137.1")
        val ctx = Core.ctx
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        var cleanup: () -> Unit = {}
        var result = Proto.obj("t" to "hotspot_result", "ok" to false)
        var factory: SocketFactory = SocketFactory.getDefault()
        try {
            SpeedState.line("Joining the PC hotspot $ssid… (approve the prompt if Android asks)")
            if (Build.VERSION.SDK_INT >= 29) {
                val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(pass).build()
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(spec).build()
                val f = CompletableFuture<Network>()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { f.complete(network) }
                    override fun onUnavailable() { f.completeExceptionally(IllegalStateException("Could not join the hotspot")) }
                }
                cm.requestNetwork(req, cb, 60_000)
                cleanup = { try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {} }
                val net = f.get(65, TimeUnit.SECONDS)
                factory = net.socketFactory
            } else {
                val prev = wm.connectionInfo?.networkId ?: -1
                val conf = WifiConfiguration().apply { SSID = "\"$ssid\""; preSharedKey = "\"$pass\"" }
                val id = wm.addNetwork(conf)
                wm.disconnect(); wm.enableNetwork(id, true); wm.reconnect()
                cleanup = {
                    try { wm.removeNetwork(id); if (prev != -1) wm.enableNetwork(prev, true); wm.reconnect() } catch (_: Exception) {}
                }
                val end = now() + 25_000
                while (now() < end) {
                    val info = wm.connectionInfo
                    if (info != null && info.ssid == "\"$ssid\"" && wm.dhcpInfo?.ipAddress != 0) break
                    Thread.sleep(500)
                }
            }
            Thread.sleep(1500)
            SpeedState.line("Joined. Measuring the hotspot route…")
            val rtt = Speed.tcpRttMs(ip, factory)
            val up = Speed.upload(ip, 3, 4, factory)
            val down = Speed.download(ip, 3, 4, factory)
            result = Proto.obj("t" to "hotspot_result", "ok" to (up > 0 || down > 0), "up" to up, "down" to down, "rtt" to rtt)
            SpeedState.line("Hotspot: up ${SpeedState.fmt(up)} / down ${SpeedState.fmt(down)} Mbps")
            if (Core.oneShot(ip, result, factory)) { cleanup(); return }
        } catch (e: Exception) {
            result = Proto.obj("t" to "hotspot_result", "ok" to false, "reason" to (e.message ?: e.toString()))
            SpeedState.line("Hotspot route failed: ${result.optString("reason")}")
        }
        cleanup()
        // Fall back to the router connection to report.
        if (Core.awaitControl(p, 25_000)) Core.send(p, result)
    }
}
