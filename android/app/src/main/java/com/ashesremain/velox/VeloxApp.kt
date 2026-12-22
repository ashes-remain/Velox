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
        Core.start(this)
        try {
            if (crashFile.exists()) {
                com.ashesremain.velox.net.Dbg.log("crash", "saved from before:\n" + crashFile.readText().takeLast(6000))
                crashFile.renameTo(java.io.File(filesDir, "crash-old.txt"))
            }
        } catch (_: Exception) {}
    }
}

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
            .setContentText("Visible to nearby devices · tap Stop to quit")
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
        if (intent?.action == "stop") {
            // Quit really ends Velox (v0.2.0): links closed, notifications gone, the process ends (no ghosts).
            com.ashesremain.velox.net.Dbg.log("service", "Quit: closing links and ending Velox")
            // v0.2.1: Quit means quit. The flag first (so Android restarting the service can't bring Velox back), then
            // the service stops, then the cleanup (3 s at most), then the process ends.
            getSharedPreferences("velox", MODE_PRIVATE).edit().putBoolean("quit", true).commit()
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
            stopSelf()
            kotlin.concurrent.thread(isDaemon = true) {
                val t = kotlin.concurrent.thread(isDaemon = true) {
                    try { com.ashesremain.velox.net.PhoneSwitch.closeAll() } catch (_: Exception) {}
                    try { for (p in Core.peers.value) p.control?.close() } catch (_: Exception) {}
                }
                t.join(3000)
                try { androidx.core.app.NotificationManagerCompat.from(this).cancelAll() } catch (_: Exception) {}
                Thread.sleep(300)
                android.os.Process.killProcess(android.os.Process.myPid())
            }
            return START_NOT_STICKY
        }
        // Android restarting the service after Quit (no intent): stop again at once, showing nothing.
        if (intent == null && getSharedPreferences("velox", MODE_PRIVATE).getBoolean("quit", false)) {
            com.ashesremain.velox.net.Dbg.log("service", "started: Android restarted the service (after Quit: stopped again)")
            stopSelf(); return START_NOT_STICKY
        }
        if (intent?.action == null) com.ashesremain.velox.net.Dbg.log("service", if (intent == null) "started: Android restarted the service" else "started: you opened Velox")
        if (intent?.action == "pause_all" || intent?.action == "resume_all") { Alerts.pauseAll(intent.action == "pause_all"); return START_STICKY }
        if (intent?.action == "cancel_all") { com.ashesremain.velox.net.Alerts.cancelAll(); return START_STICKY }
        if (intent?.action == "join_skip") { kotlin.concurrent.thread(isDaemon = true) { com.ashesremain.velox.net.Routes.skipJoin() }; return START_STICKY }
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
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velox:run").apply { setReferenceCounted(false) }
            // Quiet mode (v0.2.0): the CPU and Wi-Fi locks only while something real happens (a transfer, a test, a
            // setup, a link, or Velox on screen); released 30 s after it all ends.
            kotlin.concurrent.thread(isDaemon = true, name = "velox-locks") {
                // v0.2.1: the CPU lock only for real work (a transfer, a test, a setup), never just for being on screen
                // or for an idle open link; taken for 10 minutes at a time and renewed, so a missed release can't run
                // for hours. The Wi-Fi locks follow work, an open fast link, or Velox on screen. The log says why.
                var wifiHeld = false; var cpuWhy: String? = null; var idleSince = 0L; var cpuAt = 0L; var heldSince = 0L; var hourly = 0L
                val log = { m: String -> com.ashesremain.velox.net.Dbg.log("quiet", m) }
                while (true) {
                    try {
                        val why = com.ashesremain.velox.net.Quiet.reason()
                        val wantWifi = why != null || com.ashesremain.velox.net.Quiet.busy() || Alerts.foreground
                        val t = System.currentTimeMillis()
                        if (wantWifi) idleSince = 0L else if (idleSince == 0L) idleSince = t
                        if (wantWifi && !wifiHeld) { wifiLock?.acquire(); hpLock?.acquire(); wifiHeld = true; log("Wi-Fi locks on: " + (why ?: if (Alerts.foreground) "on screen" else "a fast link is open")) }
                        else if (!wantWifi && wifiHeld && t - idleSince > 30_000) {
                            try { wifiLock?.release() } catch (_: Exception) {}; try { hpLock?.release() } catch (_: Exception) {}
                            wifiHeld = false; log("nothing going on: Wi-Fi locks off")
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
                    Thread.sleep(2000)
                }
            }
        }
        return START_STICKY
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
