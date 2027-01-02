package com.ashesremain.velox

import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ashesremain.velox.net.Alerts
import com.ashesremain.velox.net.Core

class VeloxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Crash catcher: an error in a background job is logged and Velox stays open; anything that still crashes
        // is saved to a file and shows up in the debug log ("Collect both logs") on the next start.
        val crashFile = java.io.File(filesDir, "crash.txt")
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { crashFile.appendText("${java.util.Date()} [${t.name}] ${android.util.Log.getStackTraceString(e)}\n") } catch (_: Throwable) {}
            try { com.ashesremain.velox.net.Dbg.log("crash", "${t.name}: $e") } catch (_: Throwable) {}
            if (t === android.os.Looper.getMainLooper().thread) prev?.uncaughtException(t, e)
        }
        // After Quit, something can still start this process (an old notification's button): then nothing of Velox runs.
        // Only opening Velox's screen ends a Quit (v0.2.2).
        if (quitFlag(this)) { Core.ctx = applicationContext; return }
        Core.start(this)
        try {
            if (crashFile.exists()) {
                com.ashesremain.velox.net.Dbg.log("crash", "saved from before:\n" + crashFile.readText().takeLast(6000))
                crashFile.renameTo(java.io.File(filesDir, "crash-old.txt"))
            }
        } catch (_: Exception) {}
    }
}

/** Quit was the last thing said: Velox stays closed until its screen is opened. */
fun quitFlag(c: Context) = c.getSharedPreferences("velox", Context.MODE_PRIVATE).getBoolean("quit", false)

/** Keeps Velox reachable and Wi-Fi at full power while the app is open or transferring. */
class VeloxService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wake: PowerManager.WakeLock? = null
    private var hpLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * "Velox is running": silent, with Stop. Its own channel at default importance, so the ⚡ shows in the status
     * bar the whole time Velox runs (Android hides icons of low-importance notifications there).
     */
    private fun note(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) for (old in listOf("velox", "velox_run")) try { nm.deleteNotificationChannel(old) } catch (_: Exception) {}
        // v0.2.1: the lowest importance: no icon in the status bar; it sits folded at the bottom of the shade, with Stop.
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel("velox_run2", "Velox is running", NotificationManager.IMPORTANCE_MIN).apply {
                setSound(null, null); enableVibration(false); setShowBadge(false)
                description = "Shows while Velox runs (with Stop). Silent."
            }
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, VeloxService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val repost = PendingIntent.getService(this, 2, Intent(this, VeloxService::class.java).setAction("repost"), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "velox_run2")
            // The bolt, not an upload arrow: nothing is being sent (arrows show only on real transfers).
            .setSmallIcon(com.ashesremain.velox.R.drawable.ic_stat_velox)
            .setContentTitle("Velox is running")
            .setContentText(if (Core.closing) "Velox closes when this transfer is done" else "Visible to nearby devices · tap Stop to quit")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setDeleteIntent(repost)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // v0.2.2: every start looks at the Quit flag first, also a notification button that lands just after Quit.
        if (quitFlag(this)) {
            com.ashesremain.velox.net.Dbg.log("service", "after Quit: ignored ${intent?.action ?: if (intent == null) "Android's restart" else "a start"}")
            stopSelf()
            try { androidx.core.app.NotificationManagerCompat.from(this).cancelAll() } catch (_: Exception) {}
            // Nothing of Velox may linger, unless its screen is being opened right now (that clears the flag).
            kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(1500); if (quitFlag(applicationContext)) android.os.Process.killProcess(android.os.Process.myPid()) }
            return START_NOT_STICKY
        }
        if (intent?.action == "stop") { quit("Quit: closing links and ending Velox"); return START_NOT_STICKY }
        if (intent?.action == null) com.ashesremain.velox.net.Dbg.log("service", if (intent == null) "started: Android restarted the service" else "started: you opened Velox")
        if (intent?.action == "pause_all" || intent?.action == "resume_all") { Alerts.pauseAll(intent.action == "pause_all"); return START_STICKY }
        if (intent?.action == "cancel_all") { com.ashesremain.velox.net.Alerts.cancelAll(); return START_STICKY }
        if (intent?.action == "join_skip") { kotlin.concurrent.thread(isDaemon = true) { com.ashesremain.velox.net.Routes.skipJoin() }; return START_STICKY }
        if (intent?.action == "hold") com.ashesremain.velox.net.Dbg.log("service", "keeps the permission for shared files")     // the permission came with this start
        if (intent?.action == "trust") { com.ashesremain.velox.net.Trust.tapById(intent.getStringExtra("qid") ?: "", intent.getStringExtra("key") ?: "no"); return START_STICKY }
        if (intent?.action == "repost") {
            // The service notification was swiped away (Android 14+ allows it): it comes straight back. Stop is the
            // only way to end Velox from here.
            try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(7, note()) } catch (_: Exception) {}
            return START_STICKY
        }
        val n = note()
        // "Connected device", not "data sync": Android 15+ stops data-sync services after 6 hours a day and
        // ends the app if they don't stop in time. Velox stays open for nearby devices, so it's a connected device.
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try { ServiceCompat.startForeground(this, 7, n, type) } catch (_: Exception) {}
        Core.start(this)
        try { Alerts.channels() } catch (_: Exception) {}
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "velox").apply { setReferenceCounted(false) }
            hpLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "velox-hp").apply { setReferenceCounted(false) }
            com.ashesremain.velox.net.WifiLocks.release = { try { wifiLock?.release() } catch (_: Exception) {}; try { hpLock?.release() } catch (_: Exception) {} }
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velox:run").apply { setReferenceCounted(false) }
            // Quiet mode (v0.2.0): the CPU and Wi-Fi locks only while something real happens (a transfer, a test, a
            // setup, a link, or Velox on screen); released 30 s after it all ends.
            kotlin.concurrent.thread(isDaemon = true, name = "velox-locks") {
                // v0.2.1: the CPU lock only for real work (a transfer, a test, a setup), never just for being on screen
                // or for an idle open link; taken for 10 minutes at a time and renewed, so a missed release can't run
                // for hours. The Wi-Fi locks follow work, an open fast link, or Velox on screen. The log says why.
                var wifiHeld = false; var cpuWhy: String? = null; var idleSince = 0L; var cpuAt = 0L; var heldSince = 0L; var hourly = 0L; var wifiWhy = ""
                val log = { m: String -> com.ashesremain.velox.net.Dbg.log("quiet", m) }
                while (true) {
                    try {
                        val why = com.ashesremain.velox.net.Quiet.reason()
                        val searching = com.ashesremain.velox.net.WifiLocks.off
                        if (searching && wifiHeld) wifiHeld = false      // already released by the search itself
                        val setting = com.ashesremain.velox.net.WifiLocks.settingUp(why) && com.ashesremain.velox.net.Core.peers.value.none { it.activeRoute != null }
                        val wantWifi = !searching && !setting && (why != null || com.ashesremain.velox.net.Quiet.busy())      // not for being on screen any more (v0.2.5)
                        val now = why ?: "a fast link is open"
                        com.ashesremain.velox.net.WifiLocks.work = why != null
                        val t = System.currentTimeMillis()
                        if (wantWifi) idleSince = 0L else if (idleSince == 0L) idleSince = t
                        if (wantWifi && !wifiHeld) { wifiLock?.acquire(); hpLock?.acquire(); wifiHeld = true; com.ashesremain.velox.net.WifiLocks.held = true; wifiWhy = now; log("Wi-Fi locks on: $now") }
                        else if (wantWifi && wifiHeld && now != wifiWhy) { wifiWhy = now; log("Wi-Fi locks stay on: $now") }
                        else if (!wantWifi && wifiHeld && (setting || t - idleSince > 30_000)) {
                            com.ashesremain.velox.net.WifiLocks.held = false; com.ashesremain.velox.net.WifiLocks.offAt = t
                            try { wifiLock?.release() } catch (_: Exception) {}; try { hpLock?.release() } catch (_: Exception) {}
                            wifiHeld = false; log(if (setting) "a link is being set up: Wi-Fi locks off until it's there" else "nothing going on: Wi-Fi locks off")
                        }
                        if (why != null) {
                            if (cpuWhy == null || t - cpuAt > 9 * 60_000L) { wake?.acquire(10 * 60_000L); cpuAt = t; if (cpuWhy == null) { heldSince = t; hourly = t; log("CPU awake: $why") } }
                            if (cpuWhy != null && why != cpuWhy) log("CPU awake: $why")
                            cpuWhy = why
                            if (t - hourly > 3_600_000L) { hourly = t; log("CPU still awake ($why, for ${(t - heldSince) / 60_000} min)") }
                        } else if (cpuWhy != null) {
                            try { wake?.release() } catch (_: Exception) {}
                            val mins = (t - heldSince) / 60_000
                            com.ashesremain.velox.net.Quiet.addAwake(t - heldSince)
                            cpuWhy = null; log("CPU lock off (it was on ${mins} min)")
                        }
                    } catch (_: Throwable) {}
                    Thread.sleep(if (com.ashesremain.velox.net.SpeedState.running.value || com.ashesremain.velox.net.Budget.anyActive()) 400 else 2000)
                }
            }
        }
        return START_STICKY
    }

    /**
     * Quit really ends Velox: the flag first (so nothing can bring it back), then the service, then the links (3 s at
     * most), then the process.
     */
    private fun quit(why: String) {
        try { com.ashesremain.velox.net.Battery.sofar() } catch (_: Throwable) {}
        com.ashesremain.velox.net.Dbg.log("service", why)
        getSharedPreferences("velox", MODE_PRIVATE).edit().putBoolean("quit", true).commit()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
        val app = applicationContext
        kotlin.concurrent.thread(isDaemon = true) {
            val t = kotlin.concurrent.thread(isDaemon = true) {
                try { com.ashesremain.velox.net.PhoneSwitch.closeAll() } catch (_: Exception) {}
                try { for (p in Core.peers.value) p.control?.close() } catch (_: Exception) {}
            }
            t.join(3000)
            try { androidx.core.app.NotificationManagerCompat.from(app).cancelAll() } catch (_: Exception) {}
            Thread.sleep(300)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /** What Velox must finish before a swipe-away may end it (null: nothing). */
    private fun unfinished(): String? = when {
        Core.activeBulk.get() > 0 -> "the transfer"
        com.ashesremain.velox.net.SpeedState.testingWith() != null -> "the speed test"
        com.ashesremain.velox.net.Routes.manualJoin.value != null -> "the network join"
        com.ashesremain.velox.net.Sender.waitingFor() != null -> "the files waiting for ${com.ashesremain.velox.net.Sender.waitingFor()}"
        else -> null
    }

    /** Velox swiped out of the recent apps (v0.2.2): that's Quit. If something is running, it finishes first. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (quitFlag(this) || Core.closing) return
        val busy = unfinished()
        if (busy == null) { quit("Removed from recents: quitting"); return }
        com.ashesremain.velox.net.Dbg.log("service", "Removed from recents: finishing $busy first, then quitting")
        Core.closing = true
        fun post() { try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(7, note()) } catch (_: Exception) {} }
        post()
        kotlin.concurrent.thread(isDaemon = true, name = "velox-closing") {
            var free = 0
            while (Core.closing) {
                Thread.sleep(1000)
                if (unfinished() != null) free = 0 else if (++free >= 3) { quit("Done: quitting, as asked by the swipe"); break }
            }
            // Opened again meanwhile: Velox stays.
            if (!Core.closing) post()
        }
    }

    /** Android asked a time-limited service to stop: stop properly (never let Android end the app for it). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        com.ashesremain.velox.net.Dbg.log("service", "Android asked the service to stop (type $fgsType)")
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) {}
        try { if (hpLock?.isHeld == true) hpLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
