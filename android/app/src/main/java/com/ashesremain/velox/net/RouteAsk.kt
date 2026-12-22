package com.ashesremain.velox.net

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture

/** One choice in the "manual route failed" question. */
data class AskOption(val key: String, val label: String, val detail: String, val enabled: Boolean, val star: Boolean)

/** A question in the chat: the route you picked can't be set up, so what now? Nothing is sent until you answer. */
class RouteAskEvent(val text: String, val options: List<AskOption>, override val time: Long = now(), val aid: String = "", val remote: Boolean = false) : Event() {
    val answer = CompletableFuture<String>()
    /** Shown on both devices (v0.2.0): answered on the other one, or closed there. */
    @Volatile var answeredThere = false
    @Volatile var closed = false
}

/** A route being set up: what it's doing, a countdown bar that fills up to the time limit, and Skip. */
class SetupEvent(val route: String, val limitMs: Long, @Volatile var title: String, override val time: Long = now()) : Event() {
    @Volatile var text = "$title…"
    @Volatile var leftMs = limitMs
    @Volatile var popup = false
    @Volatile var skipped = false
    /** The button's word: Skip for a setup, Keep open for the closing heads-up. */
    @Volatile var button = "Skip"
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
        // Wi-Fi Direct and the hotspot both need this phone's Wi-Fi: checked once, for both, before asking.
        val wifiOff = !(Core.ctx.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager).isWifiEnabled
        fun unavailable(r: String): String? = when (r) {
            "router" -> if (viaRouter) null else "no shared router right now"
            "direct" -> if (android.os.Build.VERSION.SDK_INT < 29) "needs Android 10 or newer" else if (wifiOff) "this phone's Wi-Fi is off" else if (!connected && !p.btNearby) "not connected to this phone" else null
            "hotspot" -> if (wifiOff) "this phone's Wi-Fi is off" else if (!connected && !p.btNearby) "not connected to this phone" else null
            else -> null
        }
        // v0.2.0: Wi-Fi Direct failed both ways round: one plain question, on both phones.
        if (failed == "direct") {
            val hs = unavailable("hotspot"); val rt = unavailable("router")
            val o = mutableListOf(AskOption("hotspot", "Use hotspot", hs ?: last("hotspot")?.let { "last ${SpeedState.mb(it.first)} · ${age(it.third)}" } ?: "", hs == null, hs == null))
            if (rt == null) o += AskOption("router", "Use router", last("router")?.let { "last ${SpeedState.mb(it.first)} · ${age(it.third)}" } ?: "the shared Wi-Fi", true, hs != null)
            o += AskOption("cancel", "Cancel", "", true, false)
            val why = PhoneSwitch.lastFail
            return "Wi-Fi Direct didn't work either way${if (why.isNotEmpty()) " ($why)" else ""}. Try the hotspot instead?" to o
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

    /** The longest a setup may take before it's skipped (the countdown), per route. */
    /** Wi-Fi Direct: up to 15 s for each way round (v0.1.25), so 30 s in all, like the hotspot. */
    fun limitMs(route: String) = if (route == "hotspot" || route == "direct") 30_000L else 20_000L

    /** Skip on a setup card. */
    fun skip(e: SetupEvent) { e.skipped = true; e.onSkip?.invoke() }

    /** The PC is setting up a route for this phone's send: its countdown card shows here (removed when it answers). */
    @Volatile private var pcSetup: Pair<Peer, SetupEvent>? = null
    fun onPcSetup(p: Peer, j: JSONObject) {
        endPcSetup()
        val route = j.optString("route")
        val e = SetupEvent(route, j.optLong("ms", limitMs(route)), j.optString("title", "Setting up ${label(route)}")).apply {
            onSkip = { Core.send(p, Proto.obj("t" to "route_skip")) }
            button = j.optString("button", "Skip")
        }
        pcSetup = p to e
        p.add(e)
    }
    fun onPcStep(j: JSONObject) {
        val e = pcSetup?.second ?: return
        e.text = j.optString("text", e.text); e.leftMs = j.optLong("left", e.leftMs); e.popup = j.optBoolean("popup")
        Core.tick.value = now()
    }
    fun endPcSetup() { pcSetup?.let { (p, e) -> Core.remove(p, e) }; pcSetup = null }
}
