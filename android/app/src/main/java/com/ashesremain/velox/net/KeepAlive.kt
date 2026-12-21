package com.ashesremain.velox.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeping a fast link open (v0.1.22). If nobody lost internet because of the link, it stays open while Velox runs.
 * If someone did, it closes 5 minutes after the last transfer or chat message, with a heads-up card for the last
 * minute; "Keep open" holds it until the next transfer or message. With a PC, the PC decides (it asks this phone
 * with inet_q). Between phones, the phone that lost internet closes the link.
 */
object KeepAlive {
    const val IDLE_MS = 5 * 60_000L
    const val WARN_MS = 60_000L
    private val lastUse = ConcurrentHashMap<String, Long>()
    private val kept = ConcurrentHashMap.newKeySet<String>()

    /** A transfer or a chat message with [p]: the 5 minutes start again. */
    fun touch(p: Peer) { lastUse[p.id] = now(); kept.remove(p.id) }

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
        if (p.id in kept) return false
        if (now() - (lastUse[p.id] ?: now()) < IDLE_MS - WARN_MS) return false
        if (online()) return false
        val route = p.activeRoute ?: return false
        val label = Proto.routeLabel(route)
        fun text(left: Long) = "$label closes in ${(left + 999) / 1000} s to give this phone its internet back"
        val e = SetupEvent(route, WARN_MS, text(WARN_MS)).apply { button = "Keep open"; onSkip = { kept.add(p.id) } }
        val mark = lastUse[p.id]
        val start = now()
        p.add(e)
        try {
            while (true) {
                val left = (WARN_MS - (now() - start)).coerceAtLeast(0)
                e.text = text(left); e.leftMs = left; Core.tick.value = now()
                if (e.skipped || p.id in kept) { kept.add(p.id); p.add(InfoEvent("$label kept open until the next transfer or message")); return false }
                if (lastUse[p.id] != mark || p.activeRoute != route || online()) return false
                if (left <= 0) break
                Thread.sleep(500)
            }
        } finally { Core.remove(p, e) }
        p.add(InfoEvent("$label closed after 5 min with nothing sent, to give this phone its internet back. The next transfer sets it up again."))
        close()
        return true
    }
}
