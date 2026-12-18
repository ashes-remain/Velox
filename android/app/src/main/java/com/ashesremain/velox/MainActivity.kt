package com.ashesremain.velox

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.ashesremain.velox.net.Alerts
import com.ashesremain.velox.net.Core
import com.ashesremain.velox.ui.VeloxUi

/** The update check runs once per app start. */
private var updateChecked = false

class MainActivity : ComponentActivity() {
    /** Bumped whenever the user comes back to the app, so permission states refresh. */
    val resumes = androidx.compose.runtime.mutableIntStateOf(0)
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { resumes.intValue++ }

    override fun onResume() { super.onResume(); resumes.intValue++; Alerts.foreground = true; com.ashesremain.velox.net.Routes.onAppResumed() }
    override fun onPause() { Alerts.foreground = false; super.onPause() }

    /** A notification was tapped: open that device's chat. */
    private fun openFrom(i: Intent?) { i?.getStringExtra("peer")?.let { com.ashesremain.velox.net.QrPair.open.value = it } }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openFrom(intent) }

    fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun nearbyOk() = granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
        (Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.NEARBY_WIFI_DEVICES))
    fun notifOk() = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    fun btOk() = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
    fun setupDone() = getSharedPreferences("velox", MODE_PRIVATE).getBoolean("setup_done", false)
    fun finishSetup() = getSharedPreferences("velox", MODE_PRIVATE).edit().putBoolean("setup_done", true).apply()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Core.start(this)
        if (!updateChecked) { updateChecked = true; com.ashesremain.velox.net.Logs.checkUpdate() }
        try { ContextCompat.startForegroundService(this, Intent(this, VeloxService::class.java)) } catch (_: Exception) {}
        if (setupDone()) requestRuntime()
        setContent { VeloxUi(this) }
        openFrom(intent)
    }

    fun requestRuntime() {
        val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) {
            list += Manifest.permission.NEARBY_WIFI_DEVICES
            list += Manifest.permission.POST_NOTIFICATIONS
        }
        if (Build.VERSION.SDK_INT >= 31) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_ADVERTISE
            list += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT <= 29) {
            list += Manifest.permission.READ_EXTERNAL_STORAGE
            list += Manifest.permission.WRITE_EXTERNAL_STORAGE
        }
        perms.launch(list.toTypedArray())
    }

    fun openAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else requestRuntime()
    }

    @SuppressLint("BatteryLife")
    fun openBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {}
    }

    /** "Display over other apps": lets Velox open the Wi-Fi pop-up while you're in another app. */
    fun overlayOk(): Boolean = com.ashesremain.velox.net.Routes.canOverlay()

    fun openOverlay() {
        try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
    }

    fun batteryFree(): Boolean = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    fun shareText(text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, "Export speed history"))
    }
}
