package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture

/** One choice in the "manual route failed" question. */
data class AskOption(val key: String, val label: String, val detail: String, val enabled: Boolean, val star: Boolean)

/** A question in the chat: the route you picked can't be set up, so what now? Nothing is sent until you answer. */
class RouteAskEvent(val text: String, val options: List<AskOption>, override val time: Long = now()) : Event() {
    val answer = CompletableFuture<String>()
}

/** The picked route is being set up: a live line with the seconds, and "Choose another route". */
class SetupEvent(val route: String, val start: Long = now(), override val time: Long = now()) : Event() {
    @Volatile var skipped = false
    /** Set for a PC's setup: the tap is sent to the PC. */
    @Volatile var onSkip: (() -> Unit)? = null
}

/** Cancel was picked in the question: the transfer is cancelled. */
class RouteCancelled : Exception("cancelled: the route you picked couldn't be set up")

/**
 * The golden rule: a route picked by hand is obeyed. When it truly can't be set up, Velox asks (the other two routes
 * with their last speeds, a speed test, try again, or cancel) and sends nothing until you answer. The answer counts
 * for this transfer only: the next one tries your route again.
 */
object RouteAsk {
    private const val GOOD_NOW = 280.0   // Mbit/s = 35 MB/s: a link this fast is a fine place to stay

    private fun label(r: String) = when (r) { "hotspot" -> "Hotspot"; "direct" -> "Wi-Fi Direct"; else -> "Router" }

    private fun age(at: Long): String {
        if (at <= 0) return ""
        val m = (now() - at) / 60_000
        return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
    }

    /** The options a PC sent with route_ask. */
    fun fromJson(j: JSONObject): Pair<String, List<AskOption>> {
        val a = j.optJSONArray("options") ?: JSONArray()
        val opts = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            AskOption(it.optString("key"), it.optString("label"), it.optString("detail"), it.optBoolean("enabled", true), it.optBoolean("star"))
        }
        return j.optString("text") to opts
    }

    /** The question between two phones (this phone is the sender and builds it from its own records). */
    fun buildForPhone(p: Peer, failed: String, bytes: Long, viaRouter: Boolean): Pair<String, List<AskOption>> {
        val sum = PhoneSwitch.summary(p)
        fun last(r: String) = sum[r]?.takeIf { it.second && it.first > 0 }
        val connected = p.control != null
        fun unavailable(r: String): String? = when (r) {
            "router" -> if (viaRouter) null else "no shared router right now"
            "direct" -> if (android.os.Build.VERSION.SDK_INT < 29) "needs Android 10 or newer" else if (!connected && !p.btNearby) "not connected to this phone" else null
            "hotspot" -> if (!connected && !p.btNearby) "not connected to this phone" else null
            else -> null
        }
        val others = listOf("router", "direct", "hotspot").filter { it != failed }
        var star: String? = null
        val cur = p.route
        if (cur in others && unavailable(cur) == null && (last(cur)?.first ?: 0.0) >= GOOD_NOW) star = cur
        if (star == null) star = others.filter { unavailable(it) == null && last(it) != null }.maxByOrNull { last(it)!!.first }
        if (star == null && others.none { last(it) != null } && bytes > (1L shl 30) && connected) star = "test"
        if (star == null && unavailable("router") == null) star = "router"
        val opts = others.map { r ->
            val why = unavailable(r)
            val l = last(r)
            AskOption(r, label(r), why ?: if (l != null) "last ${SpeedState.mb(l.first)} · ${age(l.third)}" else "not tested yet", why == null, star == r)
        } + listOf(
            AskOption("test", "Run a speed test", if (connected) "then use the fastest" else "not connected to this phone", connected, star == "test"),
            AskOption("retry", "Try ${label(failed)} again", "", true, false),
            AskOption("cancel", "Cancel", "", true, false)
        )
        val why = PhoneSwitch.lastFail
        return "Couldn't set up ${label(failed)}, the route you picked${if (why.isNotEmpty()) ": $why" else ""}. Nothing is sent until you choose; what you choose becomes your route." to opts
    }

    /** Shows the question in [p]'s chat (and a silent notification) and waits for the answer. */
    fun ask(p: Peer, text: String, opts: List<AskOption>): String {
        val e = RouteAskEvent(text, opts)
        p.add(e)
        Alerts.routeAsk(p)
        val choice = try { e.answer.get() } catch (_: Exception) { "cancel" } finally { Core.remove(p, e); Alerts.doneRouteAsk() }
        Dbg.log("route", "manual route failed; you picked $choice")
        return choice
    }

    fun answer(e: RouteAskEvent, key: String) { e.answer.complete(key) }

    /** Waiting longer than this for the picked route opens the question by itself. */
    const val SETUP_MS = 15_000L

    /** "Choose another route" on a setup card. */
    fun skip(e: SetupEvent) { e.skipped = true; e.onSkip?.invoke() }

    /** The PC is setting up the route this phone's send needs: show it live (removed when the PC answers). */
    @Volatile private var pcSetup: Pair<Peer, SetupEvent>? = null
    fun onPcSetup(p: Peer, route: String) {
        endPcSetup()
        val e = SetupEvent(route).apply { onSkip = { Core.send(p, Proto.obj("t" to "route_skip")) } }
        pcSetup = p to e
        p.add(e)
    }
    fun endPcSetup() { pcSetup?.let { (p, e) -> Core.remove(p, e) }; pcSetup = null }
}
