package com.ashesremain.velox.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.concurrent.thread

/**
 * A visit to a chat (v0.2.4, the owner's rule): every visit starts on Auto, on the router; a fast link lives only as long
 * as its chat. Leaving it (home, or another device's chat) closes the link at once and both go home. A file on its way
 * goes on, and the link closes after it. Another app in front, or the screen off, isn't leaving.
 *
 * A route kept for one device ("Keep for Galaxy A15") is where each visit starts instead of Auto; the link itself is
 * made when a file is picked, always from the router.
 */
object Visit {
    /** The one line on the home screen while Velox cleans up: "Closing Wi-Fi Direct with …", then "Back on the router". */
    val status = MutableStateFlow("")
    /** "Send another file" was tapped: the open chat opens the file picker. */
    val pickNow = MutableStateFlow(0L)

    // ---------------- the kept route ----------------
    private fun key(p: Peer) = "keep_${p.id}"
    fun kept(p: Peer): String? = Core.ctx.prefs().getString(key(p), null)?.takeIf { it in listOf("router", "hotspot", "direct", Wfd.KEY) }
    /** The route in use is the kept one: Velox gives no advice then. */
    fun isKept(p: Peer) = p.manualRoute != null && kept(p) == p.manualRoute

    fun keep(p: Peer, route: String?, tell: Boolean = true) {
        val e = Core.ctx.prefs().edit(); if (route == null) e.remove(key(p)) else e.putString(key(p), route); e.apply()
        Dbg.log("route", if (route == null) "no kept route for ${p.name} any more" else "${p.nameOf(route)} is kept for ${p.name}: every visit starts there")
        if (tell) Core.send(p, Proto.obj("t" to "keep_route", "route" to (route ?: "")))
        Core.publish()
    }

    /** A chat is opened: the visit starts on the kept route, or on Auto. */
    fun entered(p: Peer) {
        // Drawn again (a share list in between, the screen turned): the same visit goes on (v0.2.5).
        if (inside == p.id) return
        inside = p.id
        val k = kept(p); p.stayPicked = false
        // One pick between the two (v0.2.5.8): what was picked on the other phone stands here when this one is opened.
        if (Governor.on(p) && p.manualRoute != null && !p.pickMine) return
        if (p.activeRoute == null && p.manualRoute != k && Mover.liveWith(p).isEmpty()) { p.manualRoute = k; Core.publish() }
    }

    /** "Clear preferences": every choice between the two, and the speeds they were based on, on both devices. The chat stays. */
    fun clearPrefs(p: Peer, fromPeer: Boolean = false) {
        keep(p, null, tell = false); Auto.forget(p); PhoneSwitch.forget(p); Mover.forget(p); Governor.forget(p)
        SpeedState.tables.value = SpeedState.tables.value - p.id
        if (p.manualRoute != null) p.manualRoute = null
        p.stayPicked = false
        if (!fromPeer) Core.sendAny(p, Proto.obj("t" to "clear_prefs"))
        p.add(InfoEvent(if (fromPeer) "${p.name} cleared the preferences between you" else "Preferences cleared: the next file starts on Auto, with nothing known", remote = fromPeer))
        Core.publish()
    }

    /** The device whose chat this visit is in, until it's left. Kept outside the screen: Android may throw that away meanwhile. */
    @Volatile var inside: String? = null

    // ---------------- leaving ----------------
    /**
     * Leaving this chat closes the fast link, and no file is on its way: that's asked first. On both devices (v0.2.5.1, the
     * owner's call): before, only the one that made the link asked and closed, and on the other one nothing happened.
     */
    fun asks(p: Peer): Boolean = SpeedState.testingWith() != p.id && p.activeRoute != null && p.linkHow != "external" && Mover.liveWith(p).isEmpty()

    /** The question's words. */
    fun question(p: Peer): String {
        val r = p.linkLabel
        val hand = if (p.activeRoute == "hotspot" && Routes.joinedByHand()) " You joined this one by hand, so you'd have to do it again." else ""
        return "This closes $r and takes you back to the router.$hand"
    }

    /** This chat was left. Returns a line to show when a file goes on without it. */
    fun left(p: Peer): String? {
        if (inside == p.id) inside = null
        // A speed test counts like a file (v0.2.5): it goes on, and what it leaves open closes after it.
        if (SpeedState.testingWith() == p.id) {
            val here = SpeedState.running.value
            thread(isDaemon = true, name = "velox-leaving-test") {
                while (SpeedState.testingWith() == p.id || Mover.liveWith(p).isNotEmpty()) Thread.sleep(700)
                Thread.sleep(2_500)          // the winner may still be coming up
                if (Alerts.openChat != p.id && SpeedState.testingWith() == null && Mover.liveWith(p).isEmpty()) { if (here && p.linkHow != "external" && p.activeRoute != null) p.linkMine = true; close(p) }
            }
            return "The test goes on. The link closes when it's done."
        }
        val files = Mover.liveWith(p)
        if (files.isEmpty()) { thread(isDaemon = true, name = "velox-leaving") { close(p) }; return null }
        if (p.activeRoute == null && p.manualRoute == kept(p)) return null
        thread(isDaemon = true, name = "velox-leaving-later") {
            while (Mover.liveWith(p).isNotEmpty()) Thread.sleep(1000)
            Thread.sleep(1500)
            if (Alerts.openChat != p.id && Mover.liveWith(p).isEmpty()) close(p)
        }
        return if (p.activeRoute != null) "The file goes on. The link closes when it's done." else null
    }

    private fun close(p: Peer) {
        val r = p.activeRoute
        val mine = p.linkHow != "external"
        if (p.pickMine || mine || r == null) { if (p.manualRoute != kept(p)) p.manualRoute = kept(p); p.pickMine = false }
        if (r != null && mine) {
            val what = "${p.nameOf(r)} with ${p.name}"
            Dbg.log("visit", "you left the chat with ${p.name}: closing ${p.nameOf(r)}")
            status.value = "Closing $what…"
            try {
                if (p.plat == "windows") { Core.sendAny(p, Proto.obj("t" to "route_close")); val u = now() + 6_000; while (p.activeRoute != null && now() < u) Thread.sleep(200) }
                else PhoneSwitch.deactivate(p, say = false)
                Home.await()
                val back = if (Home.expected(p)) Home.both(p, "you left the chat") else Home.onRouter()
                status.value = if (back) "Back on the router" else if (Home.onRouter()) "Closed. ${p.name} isn't on the router" else "Closed"
            } catch (e: Throwable) { Dbg.log("visit", e.toString()); status.value = "" }
            val s = status.value
            thread(isDaemon = true) { Thread.sleep(3500); if (status.value == s) status.value = "" }
        }
        Core.publish()
    }

    /**
     * Something is about to be sent to [p] while a fast link with another device is open: that one closes first (v0.2.4),
     * unless a file is still running over it. Then [p]'s goes over the router meanwhile.
     */
    fun only(p: Peer) {
        for (q in Core.peers.value) if (q !== p && q.activeRoute != null && q.linkHow != "external" && Mover.liveWith(q).isEmpty() && SpeedState.testingWith() == null) {
            Dbg.log("visit", "${p.name} is next: closing ${q.linkLabel} with ${q.name} first")
            close(q.also { it.linkMine = true })
        }
    }
    /** Another device whose file is running over a fast link right now, or null. */
    fun busyWith(p: Peer): Peer? = Core.peers.value.firstOrNull { it !== p && it.activeRoute != null && Mover.liveWith(it).isNotEmpty() }
}
