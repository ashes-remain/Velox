package com.ashesremain.velox.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.concurrent.ConcurrentHashMap

/**
 * Closing a fast link (v0.2.3, one rule for every link): 5 minutes after the last file or chat message. The route you
 * picked stays picked; the next file makes the link again. While a file or folder is being picked, here or on the other
 * device, the 5 minutes stand still (10 minutes at most). With a PC, the PC does the closing.
 */
object KeepAlive {
    const val IDLE_MS = 5 * 60_000L
    private const val PICK_MAX = 10 * 60_000L
    private val lastUse = ConcurrentHashMap<String, Long>()
    private val picking = ConcurrentHashMap<String, Long>()

    /** A transfer or a chat message with [p]: the 5 minutes start again. */
    fun touch(p: Peer) { lastUse[p.id] = now() }

    /** The file picker opened or closed, here ([tell] the other device) or there. */
    fun pick(p: Peer, on: Boolean, tell: Boolean) {
        if (on) picking[p.id] = now() else picking.remove(p.id)
        touch(p)
        if (tell) kotlin.concurrent.thread(isDaemon = true) { Core.send(p, Proto.obj("t" to "picking", "on" to on)) }
    }

    /** This phone reaches the internet some other way with the link up (mobile data, or its own Wi-Fi kept). */
    fun online(): Boolean = try {
        val cm = Core.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
        }
    } catch (_: Exception) { true }

    /** Phone↔phone: called about once a second while the link is idle. True: it was closed. */
    fun check(p: Peer, close: () -> Unit): Boolean {
        lastUse.putIfAbsent(p.id, now())
        picking[p.id]?.let { if (now() - it < PICK_MAX) { lastUse[p.id] = now(); return false } else picking.remove(p.id) }
        val route = p.activeRoute ?: return false
        if (p.linkHow == "external" || now() - (lastUse[p.id] ?: now()) < IDLE_MS) return false
        p.add(InfoEvent("${Proto.routeLabel(route)} closed: nothing sent for 5 min"))
        close()
        return true
    }
}
