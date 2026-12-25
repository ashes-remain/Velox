package com.ashesremain.velox.net

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ashesremain.velox.MainActivity
import com.ashesremain.velox.R
import com.ashesremain.velox.VeloxService
import java.util.WeakHashMap

/**
 * What tells you something happened while you weren't looking: badges and bold names in the device list,
 * a silent notification per device (with the count, red-tinted when a transfer stopped), and one live progress
 * notification with Pause / Resume while anything is sending or receiving. Those are silent. Only what needs an answer
 * from you makes a sound (v0.2.3); the phone's silent mode and Do Not Disturb decide as always.
 */
object Alerts {
    private const val CH_NEW = "velox_new"
    private const val CH_PROGRESS = "velox_progress"
    private const val ID_PROGRESS = 8
    private const val ID_ASK = 9
    /** v0.2.3: everything that needs something from you: on top, with sound. (A new one: Android never lets an app make an existing kind louder.) */
    private const val CH_ASK = "velox_questions"
    private const val RED = 0xFFE5322B.toInt()
    private const val YELLOW = 0xFFFFD21A.toInt()

    /** The app is on screen. */
    @Volatile var foreground = false
    /** Velox can still be seen, also behind one of Android's own questions (false: the user left it). */
    @Volatile var visible = false
    /** The device whose chat is open (null: the list or another screen). */
    @Volatile var openChat: String? = null

    private val seen = WeakHashMap<Event, Int>()
    private var primed = false
    private var progressShown = false
    private var lastProgress = 0L

    private val ctx get() = Core.ctx
    private fun nm() = NotificationManagerCompat.from(ctx)

    fun channels() {
        if (Build.VERSION.SDK_INT < 26) return
        val m = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        m.createNotificationChannel(NotificationChannel(CH_NEW, "New files and messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null); enableVibration(false); setShowBadge(true)
            description = "Silent: something arrived or a transfer stopped"
        })
        m.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Transfers in progress", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        })
        try { m.deleteNotificationChannel("velox_ask") } catch (_: Exception) {}
        m.createNotificationChannel(NotificationChannel(CH_ASK, "Questions", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); setShowBadge(false)
            description = "Velox needs an answer: a faster route, a hotspot to join, a transfer to continue. With sound."
        })
    }

    private const val ID_TRUST = 19
    /** "Sam's phone wants to connect": needs an answer, so it comes with sound, unless Velox is on screen (v0.2.4). */
    fun trustAsk(q: Trust.Question) {
        if (foreground) return
        try {
            val b = NotificationCompat.Builder(ctx, CH_ASK).setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle(q.title + if (q.code.isNotEmpty()) " · ${q.code}" else "").setContentText(q.text).setStyle(NotificationCompat.BigTextStyle().bigText(q.text))
                .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_CALL).setAutoCancel(true).setColor(YELLOW).setContentIntent(openIntent(q.p))
            for ((i, x) in listOf("yes" to (if (q.kind == "old") "Yes" else "Accept"), "no" to "Not now", "block" to "Block").withIndex())
                b.addAction(0, x.second, PendingIntent.getService(ctx, 50 + i, Intent(ctx, VeloxService::class.java).setAction("trust").putExtra("qid", q.id).putExtra("key", x.first), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            nm().notify("trust", ID_TRUST, b.build())
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }
    fun trustDone() { try { nm().cancel("trust", ID_TRUST) } catch (_: Exception) {} }

    /** "Continue sending …?" after an interruption: needs an answer too. */
    fun resumeAsk(p: Peer, text: String) {
        if (looking(p)) return
        try {
            nm().notify(p.id, 18, NotificationCompat.Builder(ctx, CH_ASK).setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle(text).setContentText("Tap to answer").setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true).setColor(YELLOW).setContentIntent(openIntent(p)).build())
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    private fun looking(p: Peer) = foreground && openChat == p.id

    /** Called about every 600 ms: notices new messages and transfers, keeps the progress notification current. */
    @Synchronized
    fun tick() {
        try {
            val peers = Core.peers.value
            for (p in peers) for (e in p.events.value) {
                val st = seen[e] ?: 0
                if (!primed) { seen[e] = 2; continue }   // history from before this run: nothing to announce
                when (e) {
                    is TextEvent -> if (!e.mine && st == 0) { seen[e] = 2; arrived(p, e.text) } else if (st == 0) seen[e] = 2
                    is TransferEvent -> {
                        if (st == 0 && e.startMs > 0 && !e.finished) seen[e] = 1
                        if ((seen[e] ?: 0) < 2 && e.finished) {
                            seen[e] = 2
                            if (e.ok && !e.mine && !e.status.startsWith("Already")) arrived(p, "sent ${e.title} (${Platform.size(e.total)})")
                            else if (!e.ok && !e.cancelled && e.startMs > 0) stopped(p, e)
                        }
                    }
                    else -> if (st == 0) seen[e] = 2
                }
            }
            primed = true
            openChat?.let { id -> if (foreground) peers.firstOrNull { it.id == id }?.let { clear(it) } }
            progress(peers)
        } catch (e: Exception) { Dbg.log("alerts", e.message ?: "error") }
    }

    private fun arrived(p: Peer, what: String) {
        if (looking(p)) return
        p.unread++
        Core.publish()
        notifyPeer(p, what, false)
    }

    private fun stopped(p: Peer, e: TransferEvent) {
        if (looking(p)) return
        p.unreadStopped = true
        Core.publish()
        val pct = if (e.total > 0) (e.shown() * 100 / e.total).toInt() else 0
        notifyPeer(p, "${if (e.mine) "Sending" else "Receiving"} ${e.title} stopped at $pct%", true)
    }

    /** You opened this device's chat: its badge, bold and notification go. */
    fun clear(p: Peer) {
        if (p.unread == 0 && !p.unreadStopped) return
        p.unread = 0; p.unreadStopped = false
        try { nm().cancel(p.id, 1) } catch (_: Exception) {}
        Core.publish()
    }

    private fun openIntent(p: Peer?): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (p != null) i.putExtra("peer", p.id)
        return PendingIntent.getActivity(ctx, p?.id?.hashCode() ?: 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notifyPeer(p: Peer, text: String, red: Boolean) {
        try {
            val n = NotificationCompat.Builder(ctx, CH_NEW)
                .setSmallIcon(if (red) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done)
                .setContentTitle(if (red) "⚠ ${p.name}" else p.name)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setColor(if (red) RED else YELLOW)
                .setNumber(p.unread.coerceAtLeast(if (red) 1 else 0))
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(openIntent(p))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm().notify(p.id, 1, n)
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    /** One notification for everything sending or receiving: a live bar with Pause / Resume. */
    private fun progress(peers: List<Peer>) {
        val live = peers.flatMap { p -> p.events.value.filterIsInstance<TransferEvent>().filter { it.startMs > 0 && !it.finished }.map { p to it } }
        if (live.isEmpty()) {
            if (progressShown) { try { nm().cancel(ID_PROGRESS) } catch (_: Exception) {}; progressShown = false }
            return
        }
        if (now() - lastProgress < 1000) return
        lastProgress = now()
        val total = live.sumOf { it.second.total }.coerceAtLeast(1)
        val done = live.sumOf { it.second.shown() }
        val pct = (done * 100 / total).toInt().coerceIn(0, 100)
        val allPaused = live.all { it.second.paused }
        // v0.2.0: a transfer with nothing moving for 10 s counts as stalled: its notification becomes swipeable too.
        val t = now()
        for ((_, e) in live) { val m = moved[e]; val sh = e.shown(); if (m == null || m.first != sh) moved[e] = sh to t }
        moved.keys.retainAll(live.map { it.second }.toSet())
        val stalled = live.filter { !it.second.paused && t - (moved[it.second]?.second ?: t) >= 10_000 }.map { it.first.name }.distinct()
        val gone = (live.filter { it.first.control == null }.map { it.first.name } + stalled).distinct()
        val title = if (live.size == 1) live[0].second.title else "${live.size} transfers"
        val who = live.map { it.first.name }.distinct().joinToString(", ")
        // Nothing moving (paused, or the other device is away): post it once, swipeable, and don't bring it back
        // until something changes (seen: a swiped "paused" notification came back every second).
        if (allPaused || gone.size == live.map { it.first.name }.distinct().size) {
            val line = if (gone.isNotEmpty()) "Waiting for ${gone.joinToString(", ")} · $pct%" else "Paused at ${Platform.size(done)} · $pct% · $who"
            val key = "$title|$line"
            if (key == idleKey) return
            idleKey = key
            idle(title, line, live.size == 1, live[0].first)
            return
        }
        idleKey = ""
        val speed = live.sumOf { if (it.second.paused) 0.0 else it.second.liveMbps() }
        val line = "$pct% · ${SpeedState.mb(speed)} · $who"
        val action = PendingIntent.getService(ctx, 3, Intent(ctx, VeloxService::class.java).setAction("pause_all"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            val b = NotificationCompat.Builder(ctx, CH_PROGRESS)
                .setSmallIcon(if (live.all { it.second.mine }) android.R.drawable.stat_sys_upload else android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(line)
                .setProgress(100, pct, false)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setColor(YELLOW)
                .setContentIntent(openIntent(if (live.size == 1) live[0].first else null))
                .addAction(0, "Pause", action)
            // Android 16: may show as a chip in the status bar that fills as it goes.
            b.extras.putBoolean("android.requestPromotedOngoing", true)
            nm().notify(ID_PROGRESS, b.build())
            progressShown = true
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    /** The other device runs a newer Velox: a silent notification that opens Releases here. */
    fun updatePlease(p: Peer, ver: String) {
        try {
            // Tapping opens Velox (the yellow bar there gets the app from the newer device itself).
            val i = Intent(ctx, com.ashesremain.velox.MainActivity::class.java).putExtra("peer", p.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val n = NotificationCompat.Builder(ctx, CH_NEW)
                .setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle("Velox $ver is out")
                .setContentText("${p.name} runs it · tap to get it from ${p.name}")
                .setAutoCancel(true).setColor(YELLOW).setSilent(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 14, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build()
            nm().notify(14, n)
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    /** A new Velox on GitHub: one silent notification per version; tapping it opens the card on the home screen. */
    fun updateOut(ver: String) {
        try {
            nm().notify(16, NotificationCompat.Builder(ctx, CH_NEW).setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle("Velox $ver is ready to install").setContentText("Tap to see what's new and update")
                .setAutoCancel(true).setColor(YELLOW).setSilent(true).setContentIntent(openIntent(null)).build())
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    private var idleKey = ""
    private val moved = java.util.WeakHashMap<TransferEvent, Pair<Long, Long>>()

    /** A paused or waiting transfer: not ongoing (you can swipe it away), with Resume and Stop. */
    private fun idle(title: String, line: String, one: Boolean, p: Peer) {
        fun act(code: Int, a: String) = PendingIntent.getService(ctx, code, Intent(ctx, VeloxService::class.java).setAction(a),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            val b = NotificationCompat.Builder(ctx, CH_PROGRESS)
                .setSmallIcon(android.R.drawable.ic_media_pause)
                .setContentTitle(title)
                .setContentText(line)
                .setStyle(NotificationCompat.BigTextStyle().bigText(line))
                .setOngoing(false)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setColor(YELLOW)
                .setContentIntent(openIntent(if (one) p else null))
                .addAction(0, "Resume", act(3, "resume_all"))
                .addAction(0, "Stop", act(4, "cancel_all"))
            nm().notify(ID_PROGRESS, b.build())
            progressShown = true
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    /** Stop from the notification: every transfer that isn't finished. */
    fun cancelAll() {
        for (p in Core.peers.value) for (e in p.events.value.filterIsInstance<TransferEvent>()) {
            if (e.finished || e.startMs == 0L) continue
            kotlin.concurrent.thread(isDaemon = true) { Sender.userCancel(p, e) }
        }
        idleKey = ""
        try { nm().cancel(ID_PROGRESS) } catch (_: Exception) {}
        progressShown = false
    }

    /** Velox must be on screen for Android's join prompt: a silent pop-up that opens it. */
    fun askToOpen(title: String, text: String) {
        try {
            val n = NotificationCompat.Builder(ctx, CH_ASK)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(title).setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true).setColor(YELLOW)
                .setContentIntent(openIntent(null))
                .setTimeoutAfter(25_000)
                .build()
            nm().notify(ID_ASK, n)
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    fun doneAsking() { try { nm().cancel(ID_ASK) } catch (_: Exception) {} }

    private const val ID_JOIN = 11

    /** Banner over any app: tap opens the Wi-Fi pop-up to join [ssid]; swiping it away is a "no". No countdown. */
    fun askToJoin(ssid: String, pc: Boolean) {
        try {
            // v0.2.1: tapping opens Velox (the join pop-up is there), with Skip right here. Swiping it away is not a "no".
            val open = PendingIntent.getActivity(ctx, 11, Intent(ctx, com.ashesremain.velox.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val skip = PendingIntent.getService(ctx, 12, Intent(ctx, VeloxService::class.java).setAction("join_skip"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(ctx, CH_ASK)
                .setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle("Connect to $ssid")
                .setContentText(if (com.ashesremain.velox.net.SpeedState.running.value) "The speed test waits for you. Tap for the password" else "For the faster link. Tap for the password")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                // With Velox on screen the message itself is there: then without sound.
                .setSilent(foreground).setOnlyAlertOnce(true).setOngoing(true).setColor(YELLOW)
                .setContentIntent(open)
                .addAction(0, if (com.ashesremain.velox.net.SpeedState.running.value) "Skip hotspot" else "Cancel", skip)
                .build()
            nm().notify(ID_JOIN, n)
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    private const val ID_WIFI_OFF = 15
    /** v0.2.1: the other device needs this phone's Wi-Fi and Velox can't show the panel here: a silent notification. */
    fun wifiOff(forWhat: String) {
        try {
            val open = PendingIntent.getActivity(ctx, 15, Routes.wifiPanelIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm().notify(ID_WIFI_OFF, NotificationCompat.Builder(ctx, CH_ASK).setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle("⚡ Turn on Wi-Fi" + if (forWhat.isNotEmpty()) " for $forWhat" else "")
                .setContentText("Tap to open Wi-Fi settings").setAutoCancel(true).setColor(YELLOW)
                .setPriority(NotificationCompat.PRIORITY_HIGH).setContentIntent(open).build())
        } catch (_: Exception) {}
    }
    fun wifiOffDone() { try { nm().cancel(ID_WIFI_OFF) } catch (_: Exception) {} }

    /** Joined by hand, and Velox may not come to the front by itself here. */
    fun joined() {
        try {
            val open = PendingIntent.getActivity(ctx, 11, Intent(ctx, com.ashesremain.velox.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm().notify(20, NotificationCompat.Builder(ctx, CH_ASK).setSmallIcon(R.drawable.ic_stat_velox).setContentTitle("Connected").setContentText("Tap to go back to Velox")
                .setPriority(NotificationCompat.PRIORITY_HIGH).setSilent(true).setAutoCancel(true).setTimeoutAfter(20_000).setColor(YELLOW).setContentIntent(open).build())
        } catch (_: SecurityException) {} catch (_: Exception) {}
    }
    fun doneJoining() { try { nm().cancel(ID_JOIN) } catch (_: Exception) {} }

    private const val ID_ROUTE_ASK = 13
    /** The route picked by hand couldn't be set up: a silent pop-up that opens the chat with the question. */
    fun routeAsk(p: Peer) {
        if (looking(p)) return
        try {
            val n = NotificationCompat.Builder(ctx, CH_ASK)
                .setSmallIcon(R.drawable.ic_stat_velox)
                .setContentTitle("⚡ ${p.name}: choose how to send")
                .setContentText("The route you picked couldn't be set up. Nothing is sent until you choose.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true).setColor(YELLOW)
                .setContentIntent(openIntent(p))
                .build()
            nm().notify(ID_ROUTE_ASK, n)
        } catch (_: SecurityException) {} catch (e: Exception) { Dbg.log("alerts", e.message ?: "") }
    }

    fun doneRouteAsk() { try { nm().cancel(ID_ROUTE_ASK) } catch (_: Exception) {} }

    /** Pause / Resume from the notification: every running transfer at once. */
    fun pauseAll(on: Boolean) {
        for (p in Core.peers.value) for (e in p.events.value.filterIsInstance<TransferEvent>()) {
            if (e.finished || e.startMs == 0L || e.paused == on) continue
            kotlin.concurrent.thread(isDaemon = true) { if (e.mine) Sender.userPause(p, e, on) else Receiver.userPause(p, e, on) }
        }
        lastProgress = 0
    }
}
