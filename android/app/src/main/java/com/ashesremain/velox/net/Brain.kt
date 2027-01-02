package com.ashesremain.velox.net

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

/*
 * v0.2.0 "the brain" (docs/PLAN-v0.2.0.md, section 1): each phone checks what it can host, says so in its hello
 * (the hosting report card), and the pair decides who hosts from those cards and from per-host records, never from
 * "the way that worked last time".
 */

private fun prefs() = Core.ctx.prefs()
private fun chanOf(f: Int) = PhoneSwitch.chan(f)

/** "Preparing this phone": what this phone can host, checked at setup and once after every Velox or Android update. */
object Prep {
    class Step(val key: String, val title: String) {
        @Volatile var state = "next"      // next · running · done · failed · later
        @Volatile var note = ""
    }

    val steps = MutableStateFlow<List<Step>>(emptyList())
    val running = MutableStateFlow(false)
    /** The checklist card on the home screen: while checking, and a few seconds after. */
    val visible = MutableStateFlow(false)
    val tick = MutableStateFlow(0L)

    fun stamp() = "${Proto.VERSION}|${Build.VERSION.SDK_INT}|${Build.VERSION.INCREMENTAL}"
    fun due() = prefs().getString("prep_stamp", "") != stamp()
    val state: String get() = if (running.value) "running" else "done"

    /** At start: a new Velox or Android starts the join counters from zero (a sticky counter skipped real joins). */
    fun onStart() {
        if (!due()) return
        val e = prefs().edit()
        val rf = Platform.linkInfo().optInt("freq")
        // Channels from checks that ran while the phone was on a hotspot (up to v0.2.5.1): measured again.
        for (k in prefs().all.keys) if (k.startsWith("cd_") && k != "cd_$rf" ||  k.startsWith("jf_") || k == "join_fails2" || k == "p2p_noaddr") e.remove(k)
        e.apply()
        Dbg.log("prep", "new Velox or Android (${stamp()}): join counters reset; this phone checks itself again")
    }

    @Volatile private var lastTry = 0L
    /** Runs when due; an unfinished check (Wi-Fi off, Velox busy) tries again at most every 10 minutes. */
    fun runIfDue() { if (due() && !running.value && now() - lastTry > 10 * 60_000L) { lastTry = now(); run() } }

    fun run() {
        if (running.value) return
        running.value = true; visible.value = true
        val list = listOf(Step("phone", "Reading this phone"), Step("direct", "Wi-Fi Direct on the router's channel"), Step("hotspot", "Hotspot: band and Wi-Fi"))
        steps.value = list
        announce()
        thread(isDaemon = true, name = "velox-prep") {
            var complete = true
            try {
                stepPhone(list[0])
                complete = stepDirect(list[1]) and complete
                complete = stepHotspot(list[2], atSetup = true) and complete
            } catch (e: Throwable) { Dbg.log("prep", e.toString()); complete = false }
            finally {
                if (complete) prefs().edit().putString("prep_stamp", stamp()).apply()
                Dbg.log("prep", if (complete) "done" else "not finished: runs again when it can")
                running.value = false; tick.value = now()
                announce()
                thread(isDaemon = true) { Thread.sleep(8000); if (!running.value) visible.value = false }
            }
        }
    }

    private fun upd(s: Step, state: String, note: String) { s.state = state; s.note = note; tick.value = now(); Dbg.log("prep", "${s.title}: $state${if (note.isNotEmpty()) " · $note" else ""}") }

    private fun stepPhone(s: Step) {
        upd(s, "running", "")
        val chip = if (Build.VERSION.SDK_INT >= 31) listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() && it != "unknown" }.joinToString(" ") else Build.HARDWARE
        val li = Platform.linkInfo()
        val wifi = listOf(li.optString("standard"), PhoneSwitch.bandText(li.optInt("freq"))).filter { it.isNotEmpty() }.joinToString(" · ")
        upd(s, "done", listOf("${Build.MANUFACTURER} ${Build.MODEL}", "Android ${Build.VERSION.RELEASE}", chip, wifi.ifEmpty { "not on Wi-Fi" }).filter { it.isNotBlank() }.joinToString(" · "))
    }

    /** Busy with something real (a transfer, a test, a link): checks wait. */
    fun busyNow() = Core.activeBulk.get() > 0 || SpeedState.running.value || Routes.hosting || Routes.joinedP2p ||
        PhoneHotspot.hosting || Core.peers.value.any { it.activeRoute != null }

    /** Hosts a group for a moment: on the router's channel (yes/no), or which channel otherwise. */
    fun stepDirect(s: Step): Boolean {
        if (Build.VERSION.SDK_INT < 29) { upd(s, "failed", "needs Android 10 or newer"); return true }
        if (!Radios.wifiOn()) { upd(s, "later", "Wi-Fi is off: checked once it's on"); return false }
        if (busyNow()) { upd(s, "later", "checked when Velox is free"); return false }
        val rf = Platform.linkInfo().optInt("freq")
        upd(s, "running", if (rf > 0) "router on channel ${chanOf(rf)}" else "")
        // v0.2.2: right after an install or a start, Wi-Fi Direct isn't ready yet and answers "internal error".
        if (!Routes.p2pReady(12_000)) Dbg.log("prep", "Wi-Fi Direct doesn't say it's ready; checking anyway")
        Budget.start(26_000)
        val j: JSONObject? = try {
            val f = CompletableFuture<JSONObject>()
            Routes.hostP2p { f.complete(it) }
            f.getNow(null) ?: Budget.await(f, 24_000)
        } catch (e: Exception) { Proto.obj("t" to "p2p_failed", "reason" to (e.message ?: "error")) } finally { Budget.finish() }
        if (j?.optString("t") != "p2p_ready") {
            val why = j?.optString("reason") ?: "no answer from Android"
            try { Routes.removeP2p() } catch (_: Exception) {}
            // Not ready isn't "can't": nothing is saved, and it's checked again in a minute.
            if (why.contains("internal error") || why.contains("busy", true)) {
                againAt = now() + 60_000; upd(s, "later", "Wi-Fi Direct wasn't ready yet: checked again in a minute"); return true
            }
            upd(s, "failed", why)
            return !why.contains("Location", true) && !why.contains("permission", true)
        }
        val freq = j.optInt("freq")
        try { Routes.removeP2p() } catch (_: Exception) {}
        // The router's channel was possible to ask for, but Android didn't take the question ("internal error"), and the
        // group came up elsewhere: that says nothing about the router's channel.
        val askable = rf in 5150..5895 && !PhoneSwitch.isDfs(rf)
        if (askable && freq != rf && j.optInt("asked") != rf) {
            prefs().edit().remove("cd_$rf").apply()
            againAt = now() + 60_000
            upd(s, "later", "Wi-Fi Direct wasn't ready for channel ${chanOf(rf)} yet: checked again in a minute")
            return true
        }
        if (freq > 0) { prefs().edit().putInt("cd_any", freq).apply(); if (rf > 0) prefs().edit().putInt("cd_$rf", freq).apply() }
        var note = when {
            rf <= 0 -> "can host a group (${PhoneSwitch.bandText(freq)}); no router to compare with"
            freq == rf -> "yes, on the router's channel ${chanOf(rf)}"
            freq > 0 -> "not on the router's channel ${chanOf(rf)}: ${PhoneSwitch.bandText(freq)}"
            else -> "can host a group (channel unknown)"
        }
        if (rf > 0 && !KeepAlive.online()) note += " · Internet: down (provider), Velox doesn't need it"
        upd(s, "done", note)
        return true
    }

    /** "Try anyway" beside the skipped hotspot check (v0.2.5.6, the owner's idea): it's there while the band isn't known. */
    val canTry = MutableStateFlow(false)
    @Volatile private var anyway = false
    fun tryAnyway() {
        if (running.value) return
        canTry.value = false; running.value = true
        thread(isDaemon = true, name = "velox-try-anyway") {
            val s = steps.value.firstOrNull { it.key == "hotspot" } ?: Step("hotspot", "Hotspot: band and Wi-Fi").also { steps.value = steps.value + it }
            try {
                val until = now() + 60_000
                if (busyNow()) { upd(s, "running", "waits until Velox is free"); while (busyNow() && now() < until) Thread.sleep(500) }
                if (busyNow()) { upd(s, "later", "Velox was busy: try again in a moment"); canTry.value = true; return@thread }
                Dbg.log("prep", "the hotspot check, although this phone may lose its Wi-Fi · by you")
                anyway = true; stepHotspot(s, atSetup = false)
                if (Home.onRouter().not()) Home.again()
            } catch (e: Throwable) { Dbg.log("prep", e.toString()); upd(s, "failed", e.message ?: "it didn't work") }
            finally { anyway = false; running.value = false; tick.value = now(); announce() }
        }
    }

    /** Opens Android's local hotspot for a moment: its band, and whether this phone stays on its Wi-Fi meanwhile. */
    fun stepHotspot(s: Step, atSetup: Boolean): Boolean {
        if (!Radios.wifiOn()) { upd(s, "later", "Wi-Fi is off: checked once it's on"); return false }
        val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val keeps = Build.VERSION.SDK_INT >= 30 && try { wm.isStaApConcurrencySupported } catch (_: Throwable) { false }
        // Only on a phone that Android itself says keeps its Wi-Fi (v0.2.5.4): one that doesn't was off its router for 3 minutes on
        // 27 Dec, by a check nobody saw. Its hotspot's band is learned in a speed test.
        if (!keeps && !anyway) {
            prefs().edit().remove("prep_hs_due").putBoolean("hs_keeps", false).apply()
            canTry.value = hsBand().isEmpty()
            upd(s, "later", "learned in a speed test. Velox needs a private hotspot, and this phone may lose its Wi-Fi while that one is on. The hotspot you switch on yourself is another one.")
            return true
        }
        if (busyNow()) { upd(s, "later", "checked when Velox is free"); prefs().edit().putBoolean("prep_hs_due", true).apply(); return true }
        upd(s, "running", "")
        val linkedBefore = Platform.linkInfo().optInt("linkMbps") > 0
        Budget.start(15_000)
        val j: JSONObject? = try {
            val f = CompletableFuture<JSONObject>()
            PhoneHotspot.host("lohs") { f.complete(it) }
            f.getNow(null) ?: Budget.await(f, 12_000)
        } catch (e: Exception) { Proto.obj("t" to "lohs_failed", "reason" to (e.message ?: "error")) } finally { Budget.finish() }
        if (j?.optString("t") != "lohs_ready") {
            try { PhoneHotspot.stopHosting() } catch (_: Exception) {}
            upd(s, "failed", j?.optString("reason") ?: "Android didn't open it")
            prefs().edit().remove("prep_hs_due").apply()
            return true
        }
        val band = PhoneHotspot.lohsBand()
        // The safety net: if the router link drops anyway, close at once and save "no".
        var dropped = false
        if (linkedBefore) for (i in 0 until 6) { Thread.sleep(500); if (!Radios.routerLink()) { dropped = true; break } }
        try { PhoneHotspot.stopHosting() } catch (_: Exception) {}
        val e = prefs().edit().remove("prep_hs_due")
        if (band.isNotEmpty()) e.putString("hs_band", band)
        e.putBoolean("hs_keeps", linkedBefore && !dropped && keeps)
        e.apply()
        upd(s, "done", (if (band.isNotEmpty()) "opens on $band GHz" else "opens (band picked by Android)") +
            if (!linkedBefore) "" else if (dropped) " · Wi-Fi dropped while it was open: closed at once" else " · keeps Wi-Fi")
        return true
    }

    /** A group this phone really hosted (outside the check): its channel answers the router-channel question too. */
    fun sawGroup(routerFreq: Int, freq: Int) {
        if (routerFreq <= 0 || freq <= 0) return
        if (prefs().getInt("cd_$routerFreq", -1) == freq) return
        prefs().edit().putInt("cd_$routerFreq", freq).putInt("cd_any", freq).apply()
        Dbg.log("prep", "hosted a group on ${PhoneSwitch.bandText(freq)} with the router on channel ${chanOf(routerFreq)}: saved")
        announce()
    }

    /** The other phone joined this phone's hotspot and reported its channel. */
    fun sawHotspot(freq: Int) {
        if (freq <= 0) return
        val b = if (freq >= 4900) "5" else "2.4"
        if (prefs().getString("hs_band", "") == b) return
        prefs().edit().putString("hs_band", b).apply()
        Dbg.log("prep", "this phone's hotspot opened on $b GHz: saved")
        announce()
    }

    /** 1 can host on the router's channel, 0 can't, -1 unknown. */
    fun canHostOnRouter(rf: Int): Int {
        if (rf <= 0) return -1
        val v = prefs().getInt("cd_$rf", -1)
        return if (v < 0) -1 else if (v == rf) 1 else 0
    }
    fun hsBand(): String = prefs().getString("hs_band", "") ?: ""

    /** The hosting report card, sent in the hello and whenever it changes. */
    fun card(): JSONObject {
        val rf = Platform.linkInfo().optInt("freq")
        val keeps = if (prefs().contains("hs_keeps")) (if (prefs().getBoolean("hs_keeps", false)) 1 else 0) else -1
        return JSONObject().put("prep", state).put("rf", rf).put("dRouter", canHostOnRouter(rf)).put("dFreq", prefs().getInt("cd_any", 0))
            .put("hsBand", hsBand()).put("tdls", if (Tdls.supported()) 1 else 0).put("keeps", keeps).put("p2pKeeps", prefs().getInt("p2p_keeps", -1)).put("sdk", Build.VERSION.SDK_INT)
            // This phone never gets into another phone's group with Wi-Fi Direct: it has to be the host (v0.2.5).
            .put("noJoin", if (Routes.connectBroken()) 1 else 0)
            .put("noNew", if (Hosts.newLock(false)) 1 else 0).put("newLock", if (Hosts.newLock(true)) 1 else 0)
    }

    fun announce() {
        val c = card()
        for (p in Core.peers.value) if (p.control != null && p.plat == "android") Core.send(p, Proto.obj("t" to "card", "card" to c))
    }

    fun onCard(p: Peer, j: JSONObject?) {
        if (j == null) return
        val before = p.card?.toString()
        p.card = j
        if (before != j.toString()) Dbg.log("prep", "${p.name}'s card: " + describe(p.name, j))
    }

    fun describe(who: String, c: JSONObject): String {
        val rf = c.optInt("rf")
        val d = when (c.optInt("dRouter", -1)) { 1 -> "hosts Wi-Fi Direct on the router's channel ${chanOf(rf)}"; 0 -> "can't host on the router's channel ${chanOf(rf)}"; else -> "Wi-Fi Direct on this channel not checked" }
        val h = c.optString("hsBand").let { if (it.isEmpty()) "hotspot band unknown" else "hotspot on $it GHz" }
        val k = listOf(when (c.optInt("p2pKeeps", -1)) { 1 -> "keeps Wi-Fi while hosting Wi-Fi Direct"; 0 -> "loses Wi-Fi while hosting Wi-Fi Direct"; else -> "" }, when (c.optInt("keeps", -1)) { 1 -> "keeps Wi-Fi with its hotspot on"; 0 -> "loses Wi-Fi with its hotspot on"; else -> "" }).filter { it.isNotEmpty() }.joinToString(" · ")
        return listOf(d, h, k).filter { it.isNotEmpty() }.joinToString(" · ") + if (c.optString("prep") == "running") " · still checking" else ""
    }

    /** Sending waits until both phones have finished their checks (at most 90 s). */
    fun waitReady(p: Peer, ev: TransferEvent) {
        val until = now() + 90_000
        var waited = false
        while (now() < until && !ev.finished) {
            val mine = running.value
            val theirs = p.plat == "android" && p.card?.optString("prep") == "running"
            if (!mine && !theirs) break
            waited = true
            ev.status = if (mine) "Waiting for this phone to finish setting up…" else "Waiting for ${p.name} to finish setting up…"
            Thread.sleep(500)
        }
        if (waited && ev.status.endsWith("setting up…")) ev.status = "Queued"
    }

    /** A new router or channel with no answer yet: checked quietly when Velox is free (from the quiet loop). */
    @Volatile private var quietAt = 0L
    /** A check that couldn't be answered (Wi-Fi Direct not ready): when it runs again (0: not needed). */
    @Volatile private var againAt = 0L
    private var againN = 0
    @Volatile private var calmAt = 0L
    /** Something is being set up, or a file is on its way or waits to go on. */
    private fun changing() = PhoneSwitch.settingUp() || Home.going || Routes.waitingForUser() || RouteSwitch.hasLeftover() ||
        Core.peers.value.any { it.activeRoute != null || it.queue.isNotEmpty() || Mover.liveWith(it).isNotEmpty() }
    fun quietRecheck() {
        if (SpeedState.testingWith() != null) return
        if (running.value || busyNow() || Build.VERSION.SDK_INT < 29 || !Radios.wifiOn()) return
        // Never in the middle of a change of route, while a file waits, or away from the router (v0.2.5.2; seen 27 Dec: it took the
        // PC hotspot's channel for the router's and its own group for the hotspot).
        if (changing()) { calmAt = now(); return }
        if (now() - calmAt < 30_000 || !Home.isHome()) return
        val rf = Platform.linkInfo().optInt("freq")
        if (againAt > 0L) { if (now() < againAt) return; againAt = 0L; if (++againN > 5) return; Dbg.log("prep", "checking Wi-Fi Direct again (it wasn't ready before)") }
        else if (rf <= 0 || prefs().contains("cd_$rf") || now() - quietAt < 10 * 60_000L) return
        quietAt = now()
        Dbg.log("prep", "router channel ${chanOf(rf)}: checking Wi-Fi Direct quietly")
        stepDirect(Step("direct", "Wi-Fi Direct on the router's channel"))
        announce()
    }

    /** The hotspot check this phone deferred: run while the phone is idle (screen off, nothing going on, no call). */
    fun deferredHotspot() {
        if (!prefs().getBoolean("prep_hs_due", false) || running.value || busyNow() || Routes.screenOn() || Radios.inCall()) return
        Dbg.log("prep", "phone idle: running the hotspot check now")
        stepHotspot(Step("hotspot", "Hotspot: band and Wi-Fi"), atSetup = false)
        announce()
    }
}

/**
 * Who hosts (Wi-Fi Direct and the phone ↔ phone hotspot) and the per-host records: band, best speed each way, and
 * failures. A saved "can host on the router's channel" first, then a 5 GHz record, then the first try checks its band.
 */
object Hosts {
    private fun key(p: Peer) = "hr_${p.id}"
    fun all(p: Peer): JSONObject = try { JSONObject(prefs().getString(key(p), "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    fun rec(p: Peer, route: String, host: String): JSONObject? = all(p).optJSONObject(route)?.optJSONObject(host)
    fun other(h: String) = if (h == "us") "them" else "us"
    fun name(p: Peer, h: String) = if (h == "us") Core.myName else p.name
    private fun label(r: String) = if (r == "direct") "Wi-Fi Direct" else "hotspot"

    @Synchronized private fun put(p: Peer, route: String, host: String, f: (JSONObject) -> Unit) {
        val a = all(p); val r = a.optJSONObject(route) ?: JSONObject(); val h = r.optJSONObject(host) ?: JSONObject()
        f(h); r.put(host, h); a.put(route, r)
        prefs().edit().putString(key(p), a.toString()).apply()
    }

    /** A setup with [host] hosting worked: its band; failures start again from zero. */
    fun up(p: Peer, route: String, host: String, freq: Int) = put(p, route, host) {
        if (freq > 0) it.put("band", freq); it.put("fails", 0); it.put("at", now())
        if (route == "hotspot" && p.linkHow.endsWith("_group")) it.remove("lockAt")
        // How the other one got in: 1 with Wi-Fi Direct (no tap, both keep their router), 2 as ordinary Wi-Fi.
        if (route == "direct") { it.put("how", if (p.linkHow.endsWith("_group")) 2 else 1); it.remove("howUntil") }
        Bad.works(p, route)
    }
    /** With [host] hosting, somebody has to tap, or leaves the router: that one comes last (v0.2.5). It isn't a failure. */
    fun needsTap(p: Peer, route: String, host: String) { put(p, route, host) { if (it.optInt("how") != 1) it.put("how", 2) }; Dbg.log("route", "${label(route)} with ${name(p, host)} hosting needs a tap: the other way round first from now on") }
    /** Nobody was asked: Velox didn't want to take a phone off the router for a running file. For an hour the other way round is tried first (v0.2.5.3). */
    fun notByItself(p: Peer, route: String, host: String) {
        put(p, route, host) { if (it.optInt("how") == 0 || it.optLong("howUntil") > 0) { it.put("how", 2); it.put("howUntil", now() + 3_600_000L) } }
        Dbg.log("route", "${label(route)} with ${name(p, host)} hosting didn't come up by itself: the other way round first for an hour")
    }
    /** The guest can't open the lock of [host]'s group (v0.2.5.5). Kept for a month, or until it gets in after all. */
    fun lockRefused(p: Peer, host: String) {
        put(p, "hotspot", host) { it.put("lockAt", now()) }
        // It's about this kind of hotspot and its lock, not about the phone (v0.2.5.6): Android's own one there can work all the same.
        Dbg.log("route", "${name(p, other(host))} can't open the lock of ${name(p, host)}'s hotspot when it's made as a group: that kind is left out from now on")
        // Told to everybody in the card, so the same lock isn't tried again with others.
        prefs().edit().putString(if (host == "us") "my_new_lock" else "no_new_lock", Prep.stamp().substringAfter('|')).apply(); Prep.announce()
    }
    /** This phone's group has the new kind of lock ([mine]), or this phone can't open one. Asked again after an Android update. */
    fun newLock(mine: Boolean) = prefs().getString(if (mine) "my_new_lock" else "no_new_lock", "") == Prep.stamp().substringAfter('|')
    fun locked(p: Peer, h: String): Boolean {
        val at = rec(p, "hotspot", h)?.optLong("lockAt") ?: 0L
        // A test started by hand looks again after a week (v0.2.5.6): it could never correct itself.
        if (at > 0 && now() - at < (if (SpeedState.running.value) 7L else 30L) * 86_400_000L) return true
        return if (h == "us") newLock(true) && p.card?.optInt("noNew") == 1 else newLock(false) && p.card?.optInt("newLock") == 1
    }
    fun tapped(p: Peer, h: String) = how(p, h) == 2
    /** This setup is for a file going this way (true: from here). Null: for both ways. */
    val toward = object : InheritableThreadLocal<Boolean?>() { override fun initialValue(): Boolean? = null }
    /** 1: joined without a tap there, 2: not, 0: not known. */
    private fun how(p: Peer, h: String): Int {
        // Who never gets in as a guest has to be the host.
        if (h == "us" && p.card?.optInt("noJoin") == 1 || h == "them" && Routes.connectBroken()) return 2
        val r = rec(p, "direct", h) ?: return 0
        return if (r.optLong("howUntil").let { it in 1 until now() }) 0 else r.optInt("how")
    }
    /** How fast [h] as the host is for what's to be done: in the file's direction, else both ways together. */
    private fun fit(p: Peer, route: String, h: String): Double {
        val out = toward.get() ?: return speed(p, route, h)
        if (!usable(p, route, h)) return 0.0
        val r = rec(p, route, h) ?: return 0.0
        return if (now() - r.optLong("at") > 30 * 86_400_000L) 0.0 else r.optDouble(if (out) "lastFwd" else "lastBack", 0.0).takeIf { it > 0 } ?: r.optDouble(if (out) "fwd" else "back", 0.0)
    }

    /** The host Auto takes for a file, when nobody is asked to tap (v0.2.5.2): a test's result is what it does with this one. */
    fun auto(p: Peer, route: String): String {
        val q = Routes.quietJoin.get(); Routes.quietJoin.set(true)
        try { return order(p, route, say = false).first() } finally { Routes.quietJoin.set(q) }
    }

    fun failed(p: Peer, route: String, host: String) {
        var n = 0
        put(p, route, host) { n = it.optInt("fails") + 1; it.put("fails", n); it.put("failAt", now()) }
        Dbg.log("route", "${label(route)} with ${name(p, host)} hosting failed${if (n >= 2) " twice in a row: its record is stale and gets checked again" else ""}")
    }

    /** Measured with [host] hosting: [up] this phone → the other, [down] back. The best each way is kept. */
    fun measured(p: Peer, route: String, host: String, up: Double, down: Double, freq: Int, again: Boolean = false, odd: Pair<String, String> = "" to "") {
        if (up <= 0 && down <= 0) return
        put(p, route, host) { h ->
            h.put("fails", 0); if (freq > 0) h.put("band", freq); h.put("at", now())
            // Not steady: it counts half, as in Auto's own memory (v0.2.5.6, Milo; 30 Dec: a 0.4 stood here at full weight).
            fun fair(v: Double, k: String, why: String): Double { val was = h.optDouble(k, 0.0); return if (why.isNotEmpty() && v > 0 && was > 0) (v + was) / 2 else v }
            val u = fair(up, "lastFwd", odd.first); val d = fair(down, "lastBack", odd.second)
            if (up > h.optDouble("fwd", 0.0)) h.put("fwd", up)
            if (down > h.optDouble("back", 0.0)) h.put("back", down)
            h.put("lastFwd", u); h.put("lastBack", d); h.put("lastAt", now())
        }
        if (route == "direct") { if (odd.first.isEmpty()) Governor.note(p, host, true, up); if (odd.second.isEmpty()) Governor.note(p, host, false, down) }
        // Hypothesis (log only, not used to decide yet): data sent toward the host is faster.
        if (up > 0 && down > 0 && !again) {
            val toward = if (host == "them") up else down
            val away = if (host == "them") down else up
            val pr = prefs(); val n = pr.getInt("tw_n_${p.id}", 0) + 1; val y = pr.getInt("tw_y_${p.id}", 0) + if (toward > away) 1 else 0
            pr.edit().putInt("tw_n_${p.id}", n).putInt("tw_y_${p.id}", y).apply()
            Dbg.log("route", "toward the host: ${if (toward > away) "faster" else "not faster"} this time · faster $y of $n with ${p.name}")
        }
    }

    /** The other phone's records arrive from its point of view: its "us" is our "them", its "fwd" our "back". */
    fun adoptFrom(p: Peer, j: JSONObject?) {
        if (j == null) return
        for (route in listOf("direct", "hotspot")) {
            val r = j.optJSONObject(route) ?: continue
            for (theirHost in listOf("us", "them")) {
                val h = r.optJSONObject(theirHost) ?: continue
                val mine = other(theirHost)
                put(p, route, mine) { m ->
                    if (h.optInt("band") > 0) m.put("band", h.optInt("band"))
                    if (h.optDouble("back", 0.0) > m.optDouble("fwd", 0.0)) m.put("fwd", h.optDouble("back"))
                    if (h.optDouble("fwd", 0.0) > m.optDouble("back", 0.0)) m.put("back", h.optDouble("fwd"))
                    if (h.optDouble("lastFwd", 0.0) + h.optDouble("lastBack", 0.0) > 0) { m.put("lastFwd", h.optDouble("lastBack", 0.0)); m.put("lastBack", h.optDouble("lastFwd", 0.0)) }
                    if (h.optLong("at") > m.optLong("at")) { m.put("at", h.optLong("at")); m.put("fails", h.optInt("fails")) }
                }
            }
        }
    }

    /** Failed twice in a row: not counted on for an hour (v0.2.5: it was until the next success). */
    private fun usable(p: Peer, route: String, h: String) = rec(p, route, h)?.let { it.optInt("fails", 0) < 2 || now() - it.optLong("failAt") > 3_600_000L } ?: true
    fun band(p: Peer, route: String, h: String) = if (usable(p, route, h)) rec(p, route, h)?.optInt("band", 0) ?: 0 else 0
    fun speed(p: Peer, route: String, h: String): Double {
        if (!usable(p, route, h)) return 0.0
        val r = rec(p, route, h) ?: return 0.0
        if (now() - r.optLong("at") > 30 * 86_400_000L) return 0.0
        // What the last test said (v0.2.5.4): the best number ever made Auto's pick contradict the card's own FASTEST.
        val f = r.optDouble("lastFwd", 0.0); val b = r.optDouble("lastBack", 0.0)
        return if (f > 0 && b > 0) FastMetric.score(f, b) else FastMetric.score(r.optDouble("fwd", 0.0), r.optDouble("back", 0.0))
    }

    /** The order to try hosts in ("us" / "them"), with the reason in the log. Same rules in Auto and by hand. */
    fun order(p: Peer, route: String, say: Boolean = true): List<String> {
        val rf = Platform.linkInfo().optInt("freq")
        var first: String? = null; var why = ""
        val their = p.card
        if (route == "direct") {
            val mine = Prep.canHostOnRouter(rf)
            val theirs = their?.takeIf { rf > 0 && it.optInt("rf") == rf }?.optInt("dRouter", -1) ?: -1
            when {
                mine == 1 && theirs != 1 -> { first = "us"; why = "this phone can host on the router's channel ${chanOf(rf)}" + if (theirs == 0) ", ${p.name} can't" else "" }
                theirs == 1 && mine != 1 -> { first = "them"; why = "${p.name} can host on the router's channel ${chanOf(rf)}" + if (mine == 0) ", this phone can't" else "" }
                mine == 1 && theirs == 1 -> {
                    var su = fit(p, route, "us"); var st = fit(p, route, "them")
                    // Less than 15 % apart this way: the same, so the one that's better both ways together (v0.2.5.4).
                    if (toward.get() != null && su > 0 && st > 0 && maxOf(su, st) < minOf(su, st) * Auto.EQUAL) { su = speed(p, route, "us"); st = speed(p, route, "them") }
                    first = if (su > st) "us" else "them"
                    why = "both can host on the router's channel" + if (su > 0 || st > 0) "; ${name(p, first)} was faster" + (when (toward.get()) { true -> " from here"; false -> " to here"; null -> "" }) else ""
                }
            }
        } else {
            val mine = Prep.hsBand(); val theirs = their?.optString("hsBand") ?: ""
            if (mine == "5" && theirs != "5") { first = "us"; why = "this phone's hotspot comes up on 5 GHz" }
            else if (theirs == "5" && mine != "5") { first = "them"; why = "${p.name}'s hotspot comes up on 5 GHz" }
        }
        if (first == null) {
            val on5 = listOf("them", "us").filter { band(p, route, it) >= 4900 }
            if (on5.size == 1) { first = on5[0]; why = "its ${label(route)} came up on 5 GHz before" }
            else {
                val s = listOf("them", "us").maxByOrNull { speed(p, route, it) }!!
                if (speed(p, route, s) > 0) { first = s; why = "the faster host before (${SpeedState.mb(speed(p, route, s))})" }
            }
        }
        if (first == null) { first = "them"; why = "no record yet: the first try checks its band" }
        // The host that's joined without a tap goes first (v0.2.5), unless you're there to tap and the other one is much faster.
        if (route == "direct") {
            val o = other(first); val hf = how(p, first); val ho = how(p, o)
            if (hf == 2 && ho != 2 && (Routes.quietJoin.get() == true || fit(p, route, first) < fit(p, route, o) * 1.25 || fit(p, route, o) <= 0)) {
                why = "with ${name(p, first)} hosting ${if (first == "us") p.name else "this phone"} would need a tap or leave the router"; first = o
            }
        }
        if (route == "hotspot" && locked(p, first) && !locked(p, other(first))) { why = "${name(p, first)}'s hotspot would need a tap every time: ${if (first == "us") p.name else "this phone"} can't open the lock of the kind that needs none"; first = other(first) }
        // One failure in a row from the recorded host, in the last 10 minutes: the other device hosts this time.
        if (rec(p, route, first)?.let { it.optInt("fails", 0) == 1 && now() - it.optLong("failAt") < 600_000L } == true && how(p, other(first)) != 2) {
            why = "${name(p, first)} failed to host last time, so ${name(p, other(first))} hosts this time"
            first = other(first)
        }
        val text = "${if (route == "direct") "Wi-Fi Direct" else "Hotspot"} host: ${name(p, first)} first ($why)"
        if (say) { Dbg.log("route", text); if (SpeedState.running.value) SpeedState.line(text) }
        return listOf(first, other(first))
    }

    /**
     * The last measured speed in one direction ([mine]: this phone sends); 0 if unknown. With the host Velox would use by itself:
     * one that needs a tap only counts when there's no other (v0.2.5.2: its number was promised, and no file ever got it).
     */
    fun dir(p: Peer, route: String, mine: Boolean): Double {
        val v = listOf("us", "them").associateWith { one(p, route, it, mine) }.filterValues { it > 0 }
        return (v.filterKeys { route != "direct" || how(p, it) != 2 }.ifEmpty { v }).values.maxOrNull() ?: 0.0
    }
    private fun one(p: Peer, route: String, h: String, mine: Boolean): Double =
        if (!usable(p, route, h)) 0.0 else rec(p, route, h)?.let { it.optDouble(if (mine) "lastFwd" else "lastBack", 0.0).takeIf { v -> v > 0 } ?: it.optDouble(if (mine) "fwd" else "back", 0.0) } ?: 0.0

    fun forget(p: Peer) { prefs().edit().remove(key(p)).remove("tw_n_${p.id}").remove("tw_y_${p.id}").apply() }
}

/**
 * Per router: several devices stuck at the same low ceiling (seen: ~20 MB/s on the D-Link DWR-2000M for every PC)
 * is the router's limit, not theirs: Velox then prefers a direct link there.
 */
object RouterLimit {
    private fun key() = "rl_" + Beacon.wifiSsid().ifEmpty { "none" }
    private fun load() = try { JSONObject(prefs().getString(key(), "{}") ?: "{}") } catch (_: Exception) { JSONObject() }

    /** A router measurement with [p] ([mbps], Mbit/s) and the slower Wi-Fi link of the two ([linkMbps], 0 unknown). */
    fun note(p: Peer, mbps: Double, linkMbps: Int) {
        if (mbps <= 0) return
        val o = load()
        // Stuck: under ~30 MB/s while the links could carry well over 50 MB/s.
        if (mbps < 240 && (linkMbps == 0 || linkMbps >= 400)) o.put(p.id, JSONObject().put("m", mbps).put("at", now()))
        else o.remove(p.id)
        prefs().edit().putString(key(), o.toString()).apply()
    }

    /** The limit in Mbit/s (two or more devices within 30% of each other in the last 2 weeks), or 0. */
    fun limit(): Double {
        val o = load()
        val v = o.keys().asSequence().mapNotNull { o.optJSONObject(it) }.filter { now() - it.optLong("at") < 14 * 86_400_000L }.map { it.optDouble("m") }.toList()
        if (v.size < 2) return 0.0
        return if ((v.maxOrNull() ?: 0.0) <= (v.minOrNull() ?: 0.0) * 1.3) v.average() else 0.0
    }

    fun line(): String {
        val l = limit()
        return if (l > 0) "Router limit: about ${SpeedState.fmt(l / 8)} MB/s for this device here; Velox uses a direct link instead." else ""
    }
}

/**
 * A question on both devices (first meeting, a route that failed): no countdown, whoever answers first settles it for
 * both. Files wait; nothing is lost. A locked phone gets a quiet notification.
 */
object SharedAsk {
    fun ask(p: Peer, text: String, opts: List<AskOption>): String {
        val aid = java.util.UUID.randomUUID().toString()
        val e = RouteAskEvent(text, opts, aid = aid)
        p.add(e)
        Alerts.routeAsk(p)
        val oj = JSONArray()
        for (o in opts) oj.put(Proto.obj("key" to o.key, "label" to o.label, "detail" to o.detail, "enabled" to o.enabled, "star" to o.star))
        Core.send(p, Proto.obj("t" to "ask_show", "aid" to aid, "text" to text, "options" to oj))
        val choice = try { e.answer.get() } catch (_: Exception) { "cancel" } finally { Core.remove(p, e); Alerts.doneRouteAsk() }
        Core.send(p, Proto.obj("t" to "ask_done", "aid" to aid, "key" to choice))
        Dbg.log("route", "asked \"${text.take(60)}…\": $choice${if (e.answeredThere) " · answered on ${p.name}" else " · answered on ${Core.myName}"}")
        return choice
    }

    /** The other phone asks: show the same question here; an answer here goes back to it. */
    fun onShow(p: Peer, j: JSONObject) {
        val (text, opts) = RouteAsk.fromJson(j)
        val aid = j.optString("aid")
        val e = RouteAskEvent(text, opts, aid = aid, remote = true)
        p.add(e)
        Alerts.routeAsk(p)
        thread(isDaemon = true) {
            val key = try { e.answer.get() } catch (_: Exception) { "" }
            Core.remove(p, e); Alerts.doneRouteAsk()
            if (!e.closed && key.isNotEmpty()) Core.send(p, Proto.obj("t" to "ask_answer", "aid" to aid, "key" to key))
        }
    }

    fun onAnswer(p: Peer, j: JSONObject) {
        val e = p.events.value.filterIsInstance<RouteAskEvent>().firstOrNull { it.aid == j.optString("aid") && !it.remote } ?: return
        e.answeredThere = true
        e.answer.complete(j.optString("key"))
    }

    fun onDone(p: Peer, j: JSONObject) {
        val e = p.events.value.filterIsInstance<RouteAskEvent>().firstOrNull { it.aid == j.optString("aid") && it.remote } ?: return
        e.closed = true
        e.answer.complete("")
    }
}

/** Wi-Fi and Bluetooth: is it on, and Android's own one-tap prompts, shown just in time. */
object Radios {
    private fun wm() = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    fun locationOn(): Boolean = try { androidx.core.location.LocationManagerCompat.isLocationEnabled(Core.ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager) } catch (_: Exception) { true }
    fun wifiOn(): Boolean = try { wm().isWifiEnabled } catch (_: Exception) { true }

    fun btOn(): Boolean = try {
        (Core.ctx.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter?.isEnabled == true
    } catch (_: Exception) { false }

    /** Wi-Fi associated and the router answering (a refused connection counts: something answered). */
    fun routerLink(): Boolean {
        if (Platform.linkInfo().optInt("linkMbps") <= 0) return false
        val gw = try {
            @Suppress("DEPRECATION") val d = wm().dhcpInfo?.gateway ?: 0
            if (d == 0) null else "${d and 0xff}.${d shr 8 and 0xff}.${d shr 16 and 0xff}.${d shr 24 and 0xff}"
        } catch (_: Exception) { null } ?: return true
        return try {
            java.net.Socket().use { it.connect(java.net.InetSocketAddress(gw, 53), 800) }; true
        } catch (e: java.net.ConnectException) { true } catch (_: Exception) { false }
    }

    fun inCall(): Boolean = try {
        val am = Core.ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        am.mode == android.media.AudioManager.MODE_IN_CALL || am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION
    } catch (_: Exception) { false }

    @Volatile private var wifiAskedAt = 0L
    @Volatile private var btAskedAt = 0L

    /**
     * Wi-Fi is off: Android's Wi-Fi sheet over Velox (apps can't switch Wi-Fi on themselves). Waits up to [waitMs] for
     * Wi-Fi to come on. True if it's on.
     */
    fun needWifi(waitMs: Long = 45_000, forWhat: String = ""): Boolean {
        if (wifiOn()) return true
        if (now() - wifiAskedAt > 20_000) {
            wifiAskedAt = now()
            // v0.2.1: on screen (or allowed over other apps): the panel. Locked or in the background: a silent
            // notification that opens it.
            if (Alerts.foreground || Routes.canOverlay()) {
                Dbg.log("radio", "Wi-Fi is off: showing Android's Wi-Fi panel")
                Routes.openWifi()
            } else { Dbg.log("radio", "Wi-Fi is off: asking with a notification"); Alerts.wifiOff(forWhat) }
            if (forWhat.isNotEmpty()) SpeedState.line("Waiting for ${Core.myName} to turn Wi-Fi on (for $forWhat)…")
        }
        val until = now() + waitMs
        try {
            while (now() < until) { if (wifiOn()) { Thread.sleep(2500); return true }; Budget.hold(); Thread.sleep(400) }
        } finally { Alerts.wifiOffDone() }
        return wifiOn()
    }

    /** "Cancel" on the hint about Bluetooth counts for Android's own question too (v0.2.5.2): it isn't asked again until Bluetooth was on. */
    fun mayAskBt() = prefs().getString("bth_no", "") != Proto.VERSION && !prefs().getBoolean("bth_broken", false)

    /** Velox asked for this switch less than a minute ago (the log says who did what, v0.2.5.4). */
    fun asked(what: String) = now() - (if (what == "Wi-Fi") wifiAskedAt else if (what == "Bluetooth") btAskedAt else 0L) < 60_000
    /** Wi-Fi is off: asks for it, and nothing waits for the answer (v0.2.5.2). */
    fun askWifi() { if (!wifiOn()) thread(isDaemon = true, name = "velox-ask-wifi") { needWifi(30_000) } }

    /** Bluetooth is off: Android's one-tap "Allow" prompt (no silent switching on Android 13+). True if it's on. */
    @android.annotation.SuppressLint("MissingPermission")
    fun needBt(waitMs: Long = 30_000): Boolean {
        if (btOn()) return true
        if (now() - btAskedAt > 20_000) {
            btAskedAt = now()
            Dbg.log("radio", "Bluetooth is off: asking Android to turn it on")
            try {
                Core.ctx.startActivity(android.content.Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { Dbg.log("radio", "Bluetooth prompt: ${e.message}") }
        }
        val until = now() + waitMs
        while (now() < until) { if (btOn()) return true; Thread.sleep(400) }
        return btOn()
    }

    /** The honest home-screen line for Wi-Fi ("" when on a network). */
    fun wifiLine(): String = if (!wifiOn()) "Wi-Fi is off: turn it on to connect (no network needed)" else "not on a Wi-Fi network (Bluetooth still finds devices)"
}

/**
 * TDLS (Android pairs on the same router): a direct link between two clients of the router, on its channel. Tried
 * before plain router mode in a test; kept only if it's faster. Falls back silently.
 */
object Tdls {
    private fun wm() = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    fun supported(): Boolean = Build.VERSION.SDK_INT >= 30 && try { wm().isTdlsSupported } catch (_: Throwable) { false }

    @Suppress("DEPRECATION")
    fun set(ip: String, on: Boolean): Boolean = try { wm().setTdlsEnabled(java.net.InetAddress.getByName(ip), on); true }
        catch (e: Throwable) { Dbg.log("tdls", "${if (on) "on" else "off"} for $ip: ${e.message}"); false }

    /** The other device asks for a direct link towards it (or off). */
    fun onAsk(p: Peer, j: JSONObject) {
        val ip = j.optString("ip").ifEmpty { p.control?.remoteIp ?: "" }; if (ip.isEmpty()) return
        val ok = supported() && set(ip, j.optBoolean("on"))
        if (j.optBoolean("on") && now() - (lastSaid[p.id] ?: 0L) > 600_000) { lastSaid[p.id] = now(); Dbg.log("tdls", "direct link towards ${p.name} ($ip): ${if (ok) "asked Android for it" else "this phone doesn't support it"}") }
        if (j.optBoolean("say")) Core.send(p, Proto.obj("t" to "tdls_a", "ok" to ok))
    }
    private val lastSaid = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastOn = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun plainKey(p: Peer) = "tdlsplain_${p.id}_${Beacon.wifiSsid()}"
    /** The plain router was clearly faster with this device here (they were far apart): until Bluetooth sees them close. */
    private fun plain(p: Peer) = !p.btNearby && prefs().getBoolean(plainKey(p), false)

    /**
     * v0.2.3: between two Android devices on the same router the direct link (TDLS) is simply on: one hop beats two
     * when they're near each other, and if it isn't possible the data goes through the router as always. Asked for when
     * the chat opens and again before a send.
     */
    fun on(p: Peer, why: String, force: Boolean = false) {
        if (p.plat != "android" || !supported() || p.activeRoute != null || p.route != "router") return
        // Not in the middle of a test or a setup (v0.2.5.6; 30 Dec: asked for in the second the tablet's hotspot came up, and one way was dead).
        if (!force && (SpeedState.testingWith() != null || SpeedState.helping != null || PhoneSwitch.settingUp())) return
        val ip = p.control?.remoteIp ?: return
        if (Proto.routeOf(ip) != "router" || (!force && now() - (lastOn[p.id] ?: 0L) < 20_000)) return
        if (plain(p) && !force) { Dbg.log("tdls", "off with ${p.name} here: the plain router was faster"); return }
        val mine = myIpNear(ip) ?: return
        lastOn[p.id] = now()
        set(ip, true); Core.send(p, Proto.obj("t" to "tdls", "on" to true, "ip" to mine))
        Dbg.log("tdls", "direct link with ${p.name} asked for ($why)")
    }
    /** The way to [ip] doesn't work: a direct link of an older run could be in the way (v0.2.5.6). */
    fun off(p: Peer, ip: String) { if (p.plat == "android" && supported() && lastOn.remove(p.id) != null) { set(ip, false); Dbg.log("tdls", "off with ${p.name}: a call didn't get through") } }
    /** Before a test counts anything (v0.2.5.5): both ask Android for the direct link, and it gets time to come up (10 s at most). */
    fun before(p: Peer) {
        if (!supported()) { Dbg.log("tdls", "this phone can't talk straight to another one: through the router"); return }
        val ip = p.control?.remoteIp ?: return; val mine = myIpNear(ip) ?: return
        val f = java.util.concurrent.CompletableFuture<JSONObject>(); Core.pending["tdls:" + p.id] = f; val t0 = now()
        lastOn[p.id] = t0; set(ip, true); Core.send(p, Proto.obj("t" to "tdls", "on" to true, "ip" to mine, "say" to true))
        val a = try { f.get(7, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) { null } finally { Core.pending.remove("tdls:" + p.id, f) }
        val ok = a?.optBoolean("ok")
        Dbg.log("tdls", "direct link with ${p.name} for the test: ${if (ok == true) "both asked for it, 3 s to come up" else if (ok == false) "${p.name} can't do it" else "${p.name} didn't answer"}")
        if (ok != false) Budget.sleep((10_000 - (now() - t0)).coerceIn(0, 3_000))
    }
    private fun myIpNear(ip: String): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>().mapNotNull { it.hostAddress }.firstOrNull { Proto.net(it) == Proto.net(ip) }
    } catch (_: Exception) { null }

    /**
     * A router transfer that stays slow with the devices far apart (not seen over Bluetooth): about 5 s without the
     * direct link, once per transfer. The plain router stays only if it's more than 25 % faster.
     */
    fun checkFar(p: Peer, ev: TransferEvent) {
        if (p.plat != "android" || !supported()) return
        kotlin.concurrent.thread(isDaemon = true, name = "tdls-check") {
            try {
                val ip = p.control?.remoteIp ?: return@thread
                val k = "tdlschk_${p.id}_${Beacon.wifiSsid()}"
                if (plain(p) || now() - prefs().getLong(k, 0) < 7 * 86_400_000L) return@thread
                var slow = 0
                while (!ev.finished && slow < 15) {
                    Thread.sleep(1000)
                    if (ev.route != "router" || p.btNearby) return@thread
                    slow = if (!ev.paused && ev.startMs > 0 && Pace.avg(ev, 5_000).let { it > 0 && it < 120 }) slow + 1 else 0
                }
                if (ev.finished || Mover.busy(ev.xfer)) return@thread
                val with = Pace.avg(ev, 5_000); val mine = myIpNear(ip) ?: return@thread
                set(ip, false); Core.send(p, Proto.obj("t" to "tdls", "on" to false, "ip" to mine))
                Thread.sleep(7_000)
                val without = Pace.avg(ev, 5_000)
                val better = without > with * 1.25
                Dbg.log("tdls", "far apart and slow: ${SpeedState.mb(with)} with the direct link, ${SpeedState.mb(without)} without: ${if (better) "off" else "back on"}")
                prefs().edit().putLong(k, now()).putBoolean(plainKey(p), better).apply()
                if (!better) { set(ip, true); Core.send(p, Proto.obj("t" to "tdls", "on" to true, "ip" to mine)) }
            } catch (e: Throwable) { Dbg.log("tdls", e.toString()) }
        }
    }
}

/**
 * v0.2.2: what Velox uses while it waits in the background, measured before anything about it is changed: one log line
 * an hour, a daily total, and a short line on the self-check card. Velox's own share is an estimate from fixed figures;
 * the phone's total is Android's own battery counter.
 */
object Battery {
    val checks = java.util.concurrent.atomic.AtomicInteger(0)
    private const val MAH_CHECK = 0.005      // one "anyone there?" check over Wi-Fi
    private const val MA_BEACON = 1.2        // the Bluetooth beacon, low power
    private const val MA_AWAKE = 50.0        // while Velox keeps the CPU awake
    private var from = 0L; private var last = 0L
    private var checks0 = 0; private var beaconMs = 0L; private var awake0 = 0L; private var offMs = 0L
    private var fileMs = 0L; private var lockMs = 0L; private var linkMs = 0L
    /** How things stood at the last look: the time since then belongs to that, not to what woke the phone up (v0.2.5). */
    private class Was(val beacon: Boolean, val screen: Boolean, val files: Boolean, val lock: Boolean, val work: Boolean)
    private var was: Was? = null
    private fun look(screen: Boolean = Routes.screenOn()) = Was(Beacon.running(), screen, Core.activeBulk.get() > 0, WifiLocks.held, WifiLocks.work)

    /** Android says when the screen goes on or off: that's a look too. */
    fun start() {
        val f = android.content.IntentFilter().apply { addAction(android.content.Intent.ACTION_SCREEN_ON); addAction(android.content.Intent.ACTION_SCREEN_OFF) }
        try { Core.ctx.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) { val on = i.action == android.content.Intent.ACTION_SCREEN_ON; thread(isDaemon = true) { try { tick(on) } catch (_: Throwable) {} } }
        }, f) } catch (e: Exception) { Dbg.log("battery", "screen messages: ${e.message}") }
    }
    private var charge0 = 0; private var pct0 = 0; private var charged = false

    private fun day(t: Long = now()) = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date(t))
    private fun bm() = Core.ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
    private fun charge() = try { bm().getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) } catch (_: Exception) { 0 }
    private fun pct() = try { bm().getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (_: Exception) { 0 }
    private fun charging() = try { bm().isCharging } catch (_: Exception) { false }

    private fun begin() {
        from = now(); last = from; checks0 = checks.get(); beaconMs = 0; awake0 = Quiet.awakeToday(); offMs = 0; fileMs = 0; lockMs = 0; linkMs = 0
        charge0 = charge(); pct0 = pct(); charged = charging()
    }

    /** Called every few seconds from the quiet loop (the time between two calls counts, also when the phone slept). */
    @Synchronized fun tick(screen: Boolean = Routes.screenOn()) {
        val t = now(); val b = look(screen)
        if (from == 0L) { begin(); was = b; return }
        val dt = (t - last).coerceIn(0L, 24 * 3_600_000L); last = t
        val w = was ?: b; was = b
        if (w.beacon) beaconMs += dt
        if (!w.screen) offMs += dt
        if (charging()) charged = true
        if (w.files) fileMs += dt
        if (w.lock) { lockMs += dt; if (!w.work) linkMs += dt }
        if (t - from >= 3_600_000L) { hour(); begin() }
    }

    private fun mah(checks: Int, beaconMs: Long, awakeMs: Long) = checks * MAH_CHECK + beaconMs / 3_600_000.0 * MA_BEACON + awakeMs / 3_600_000.0 * MA_AWAKE

    private fun hour() {
        val n = checks.get() - checks0
        val awake = Quiet.awakeToday().let { if (it >= awake0) it - awake0 else it }     // midnight starts it from zero
        val mine = mah(n, beaconMs, awake)
        val c1 = charge(); val p1 = pct()
        val phone = when {
            charged -> "it was charging, so the phone's own use isn't known"
            charge0 > 0 && c1 in 1..charge0 -> "phone used ${(charge0 - c1) / 1000} mAh in total (Android's own counter)"
            else -> "phone went from $pct0 % to $p1 % (no battery counter on this phone)"
        }
        val mins = (now() - from) / 60_000
        Dbg.log("battery", "last ${if (mins in 58..65) "hour" else "$mins min"}: $n checks, beacon on ${beaconMs / 60_000} min, CPU awake ${awake / 60_000} min · files ${fileMs / 60_000} min, Wi-Fi lock ${lockMs / 60_000} min${if (lockMs >= 60_000) " (${(lockMs - linkMs) / 60_000} for work, ${linkMs / 60_000} for an open link)" else ""} · Velox's share about ${"%.1f".format(mine)} mAh (estimate, without files) · $phone · screen off ${offMs / 60_000} min")
        val pr = prefs(); val d = day(from); val k = "bat_$d"
        if (!pr.contains(k)) {
            // A new day: yesterday's total goes in the log, and older ones are dropped.
            pr.all.keys.filter { it.startsWith("bat_") }.maxOrNull()?.let { Dbg.log("battery", "yesterday (${it.removePrefix("bat_")}): " + text(it)) }
            val e = pr.edit(); pr.all.keys.filter { it.startsWith("bat_") }.sorted().dropLast(6).forEach { e.remove(it) }; e.apply()
        }
        val o = load(k)
        o.put("checks", o.optInt("checks") + n); o.put("beacon", o.optLong("beacon") + beaconMs); o.put("awake", o.optLong("awake") + awake)
        if (!charged && charge0 > 0 && c1 in 1..charge0) { o.put("phone", o.optInt("phone") + (charge0 - c1) / 1000); o.put("phoneH", o.optInt("phoneH") + 1) }
        pr.edit().putString(k, o.toString()).apply()
    }
    /** A log is being copied, or Velox closes: the hour that's running is written down too, as far as it is. */
    fun sofar() { if (from > 0 && now() - from > 5 * 60_000L) { tick(); if (now() - from > 5 * 60_000L) { hour(); begin() } } }
    /** For "last 12 hours": one row per hour, and the sum of the ones that weren't charging. */
    fun table(l: List<String>): String {
        val rows = l.filter { it.contains("[battery] last ") }.map { Dbg.plain(it).replace(" [battery] last ", "  ") }; if (rows.isEmpty()) return ""
        fun sum(re: String) = rows.filter { !it.contains("charging") }.sumOf { Regex(re).find(it)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0 }
        return "\nBattery, hour by hour:\n" + rows.joinToString("\n") + "\nNot charging: Velox about ${"%.1f".format(sum("share about ([0-9.,]+) mAh"))} mAh" + (sum("phone used ([0-9]+) mAh").let { u -> if (u > 0) " of ${"%.0f".format(u)} mAh" else (sum("went from ([0-9]+) %") - sum("% to ([0-9]+) %")).let { d -> " (the phone went down ${"%.0f".format(d)} %; it has no counter)" } }) + ", estimate, without files\n"
    }
    private fun load(k: String) = try { JSONObject(prefs().getString(k, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun text(k: String): String {
        val o = load(k)
        return "about ${"%.0f".format(mah(o.optInt("checks"), o.optLong("beacon"), o.optLong("awake")))} mAh (estimate) · beacon ${o.optLong("beacon") / 3_600_000} h · ${o.optInt("checks")} checks" +
            if (o.optInt("phone") > 0) " · phone ${o.optInt("phone")} mAh over ${o.optInt("phoneH")} h" else ""
    }
    /** "Velox today: about 25 mAh (estimate) · beacon 14 h · 1900 checks" ("" before the first full hour). */
    fun today(): String { val k = "bat_${day()}"; return if (prefs().contains(k)) "Velox today: " + text(k) else "" }
}

/**
 * Quiet mode (battery): the CPU and Wi-Fi locks only during transfers, tests and setups. After ~10 idle minutes with
 * Velox off screen: Bluetooth scans and adverts in low power, a discovery ping every 25 s, and no new links dialled.
 */
object WifiLocks {
    /** Set by the service: lets go of Velox's Wi-Fi locks at once. */
    @Volatile var release: (() -> Unit)? = null
    /** The service holds them right now. */
    @Volatile var held = false
    /** …for work (not just for an open link). */
    @Volatile var work = false
    private val searching = java.util.concurrent.atomic.AtomicInteger()
    /** When they were let go of last. */
    @Volatile var offAt = 0L
    /** A test's data moves right now: only then a test needs them (v0.2.5.8). */
    @Volatile var movedAt = 0L
    /** Being set up, and nothing moves yet: a search would suffer from them. */
    fun settingUp(why: String?) = (why == "a speed test" || why == "a route setup") && now() - movedAt > 3_000
    /** 1.5 s between letting go and searching. */
    fun settle() { val left = 1_500 - (now() - offAt); if (left > 0) { Dbg.log("quiet", "1.5 s for Android after the Wi-Fi locks"); Budget.sleep(left) } }
    /** For the log of a search. */
    fun about(): String { val pm = Core.ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager; return "Wi-Fi locks ${if (held) "ON" else if (offAt > 0) "off for ${(now() - offAt) / 1000} s" else "off"}, screen ${if (pm.isInteractive) "on" else "off"}, Velox ${if (Alerts.foreground) "in front" else "behind"}" }
    /** Someone is looking for a network: no Wi-Fi lock now (it makes Android scan less while Velox is on screen). */
    val off get() = searching.get() > 0

    fun <T> letGo(why: String, block: () -> T): T {
        if (searching.incrementAndGet() == 1) { Dbg.log("quiet", "Wi-Fi locks off while $why"); if (held) { held = false; offAt = now() }; try { release?.invoke() } catch (_: Exception) {} }
        try { return block() } finally { searching.decrementAndGet() }
    }
}

/** Quiet mode: see above. */
object Quiet {
    @Volatile var quiet = false
    @Volatile private var lastActive = now()

    /** Something happened (a message, an offer, Velox on screen): out of quiet mode. */
    fun touch() {
        lastActive = now()
        if (quiet) { quiet = false; Dbg.log("quiet", "awake"); Beacon.lowPower(false) }
    }

    /** Velox is doing real work now: transfers, a test, a setup, a link or the self-check. */
    fun busy(): Boolean = reason() != null || Core.peers.value.any { it.activeRoute != null }

    /** v0.2.1: why the CPU must stay awake right now (null: it needn't). An open link alone isn't a reason: only work is. */
    fun reason(): String? = when {
        Core.activeBulk.get() > 0 -> "a transfer"
        SpeedState.running.value -> "a speed test"
        Routes.manualJoin.value != null -> "waiting for you to join a network"
        Prep.running.value -> "the self-check"
        Core.peers.value.any { it.queue.isNotEmpty() } -> "files waiting to send"
        Budget.anyActive() -> "a route setup"
        else -> null
    }

    /** Today's total time Velox kept the CPU awake (shown in the self-check card). */
    fun addAwake(ms: Long) {
        val pr = Core.ctx.prefs(); val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        val k = "awake_$day"; pr.edit().putLong(k, pr.getLong(k, 0L) + ms).apply()
    }
    fun awakeToday(): Long { val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()); return Core.ctx.prefs().getLong("awake_$day", 0L) }

    fun start() = thread(isDaemon = true, name = "velox-quiet") {
        var n = 0; Battery.start()
        while (true) {
            Thread.sleep(3000)
            try {
                if (busy() || Alerts.foreground) lastActive = now()
                val idle = now() - lastActive
                if (!quiet && idle > 10 * 60_000L) {
                    quiet = true
                    Dbg.log("quiet", "idle for 10 minutes: low-power Bluetooth, slow discovery")
                    Beacon.lowPower(true)
                } else if (quiet && idle < 5000) touch()
                Battery.tick()
                if (++n % 10 == 0) { Prep.quietRecheck(); Prep.deferredHotspot() }
            } catch (e: Throwable) { Dbg.log("quiet", e.toString()) }
        }
    }
}
