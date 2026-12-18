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
        Core.start(this)
    }
}

/** Keeps Velox reachable and Wi-Fi at full power while the app is open or transferring. */
class VeloxService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wake: PowerManager.WakeLock? = null
    private var hpLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            // Closing Velox closes its links properly: everything goes back to how it was.
            kotlin.concurrent.thread(isDaemon = true) {
                try { com.ashesremain.velox.net.PhoneSwitch.closeAll() } catch (_: Exception) {}
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == "pause_all" || intent?.action == "resume_all") { Alerts.pauseAll(intent.action == "pause_all"); return START_STICKY }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel("velox", "Velox", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, VeloxService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, "velox")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Velox is ready")
            .setContentText("Visible to devices on this network")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try { ServiceCompat.startForeground(this, 7, n, type) } catch (_: Exception) {}
        Core.start(this)
        try { Alerts.channels() } catch (_: Exception) {}
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "velox").apply { setReferenceCounted(false); acquire() }
            hpLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "velox-hp").apply { setReferenceCounted(false); acquire() }
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velox:run").apply { acquire() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try { wifiLock?.release() } catch (_: Exception) {}
        try { wake?.release() } catch (_: Exception) {}
        try { hpLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
