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
import com.ashesremain.velox.net.fresh
import com.ashesremain.velox.ui.VeloxUi

/** The update check runs once per app start. */
private var updateChecked = false

class MainActivity : ComponentActivity() {
    /** Bumped whenever the user comes back to the app, so permission states refresh. */
    val resumes = androidx.compose.runtime.mutableIntStateOf(0)
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        resumes.intValue++
        if (chaining) window.decorView.postDelayed({ chainNext() }, 1600)
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) com.ashesremain.velox.net.Governor.screen(); return super.dispatchTouchEvent(e) }

    override fun onResume() {
        super.onResume(); resumes.intValue++; Alerts.foreground = true; com.ashesremain.velox.net.Beacon.poke(); com.ashesremain.velox.net.Routes.onAppResumed()
        com.ashesremain.velox.net.Logs.onResumed(this)
        com.ashesremain.velox.net.Quiet.touch()
        Core.announceNow("Velox is on screen")
        // "Preparing this phone": at setup and once after every Velox or Android update (permissions granted first).
        if (setupDone() && nearbyOk()) com.ashesremain.velox.net.Prep.runIfDue()
        if (chaining) window.decorView.postDelayed({ chainNext() }, 600)
    }

    // ---- "Grant everything": one tap asks for each missing permission in turn (v0.1.22) ----
    @Volatile private var chaining = false
    private val asked = mutableSetOf<String>()
    @Volatile private var chainAt = 0L

    /** Starts the chain: every missing permission, one screen after another; one you deny is skipped. */
    fun grantEverything() { asked.clear(); chaining = true; chainAt = 0; chainNext() }

    private fun chainNext() {
        if (!chaining) return
        // Only while Velox is on screen, and once per return (a result and onResume can both fire).
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val t = System.currentTimeMillis(); if (chainAt > 0 && t - chainAt < 1500) return
        val steps = listOf<Triple<String, () -> Boolean, () -> Unit>>(
            Triple("runtime", { nearbyOk() && notifOk() && btOk() }, { requestRuntime() }),
            Triple("files", { com.ashesremain.velox.net.Platform.hasAllFiles() }, { openAllFilesAccess() }),
            Triple("battery", { batteryFree() }, { openBattery() }),
            Triple("overlay", { overlayOk() }, { openOverlay() })
        )
        val next = steps.firstOrNull { (k, ok, _) -> k !in asked && !ok() }
        if (next == null) { chaining = false; resumes.intValue++; return }
        asked += next.first
        chainAt = t
        try { next.third() } catch (_: Exception) { chainNext() }
    }
    override fun onPause() { Alerts.foreground = false; super.onPause() }

    /** Android's "Save this network?" prompt (it must be opened by a screen, with a result). */
    private val saveNet = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Android's answer per network: 0 saved, 1 failed, 2 already saved; the prompt closed: -1.
        val code = if (it.resultCode == RESULT_OK)
            (if (Build.VERSION.SDK_INT >= 30) it.data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)?.firstOrNull() else null) ?: 0
        else -1
        com.ashesremain.velox.net.Routes.saveAnswer?.complete(code)
    }
    override fun onStart() {
        super.onStart()
        Alerts.visible = true
        if (Core.closing) { Core.closing = false; com.ashesremain.velox.net.Dbg.log("service", "opened again: not closing any more") }
        com.ashesremain.velox.net.Routes.saveNetworkHook = { i ->
            try { runOnUiThread { try { saveNet.launch(i) } catch (_: Exception) {} }; true } catch (_: Exception) { false }
        }
    }
    override fun onStop() { Alerts.visible = false; com.ashesremain.velox.net.Routes.saveNetworkHook = null; super.onStop() }

    /** A notification was tapped: open that device's chat. */
    private fun hook(i: Intent?) { val s = i?.getStringExtra("vx") ?: return; i.removeExtra("vx"); kotlin.concurrent.thread {
        val l = s.split("|"); val p = Core.peers.value.first { it.name == l[0] }
        when {
            l[1] == "test" -> { com.ashesremain.velox.net.SpeedState.startTest(p, l.getOrElse(2) { "all" }); return@thread }
            l[1] == "stop" -> { com.ashesremain.velox.net.SpeedState.stop(p); return@thread }
            l[1] == "fault" -> { Core.fault = l[2]; return@thread }
            // The group ends by itself, as Android would do it: not through Velox.
            l[1] == "kill" -> { val m = getSystemService(android.content.Context.WIFI_P2P_SERVICE) as android.net.wifi.p2p.WifiP2pManager; val c = m.initialize(this, mainLooper, null); m.removeGroup(c, null); com.ashesremain.velox.net.Dbg.log("hook", "GROUP KILLED"); return@thread }
            l[1] == "any" -> { com.ashesremain.velox.net.Prep.tryAnyway(); return@thread }
            l[1] == "pick" -> { com.ashesremain.velox.net.PhoneSwitch.setManual(p, l[2]); return@thread }
            l[1] == "left" -> { com.ashesremain.velox.net.PhoneHotspot.host(l[2]) { com.ashesremain.velox.net.Dbg.log("hook", "leftover ${l[2]}: " + it.optString("t")) }; return@thread }
            l[1] == "state" -> { com.ashesremain.velox.net.Dbg.log("hook", "state: open=" + com.ashesremain.velox.net.Clean.look().map { it.what + "/" + it.mine } + " queued=" + com.ashesremain.velox.net.SpeedState.queued.value + " live=" + com.ashesremain.velox.net.Turn.live()?.let { it.kind + " " + it.what } + " route=" + p.activeRoute); return@thread }
        }
        if (l[1] == "card") {
            fun w(h: String, u: Double, d: Double, tap: Boolean = false, why: String = "") = org.json.JSONObject().put("host", h).put("ok", true).put("up", u * 8).put("down", d * 8).put("tap", tap).put("why", why)
            fun r(r: String, x: org.json.JSONObject, vararg ways: org.json.JSONObject) = org.json.JSONObject(x.toString()).put("route", r).put("note", x.optString("why")).also { if (ways.isNotEmpty()) it.put("ways", org.json.JSONArray(ways.toList())) else it.remove("host") }
            val me = Core.myName; val o = p.name
            for (k in 0..1) { val f = 1.0 - k * 0.1; p.add(com.ashesremain.velox.net.ResultEvent.from(org.json.JSONObject().put("winner", "hotspot").put("secs", 160).put("routes", org.json.JSONArray(listOf(
                r("router", w("", 79.5 * f, 81.0, why = "direct between the phones")), r("direct", w(me, 66.3, 70.0, why = "5 GHz, channel 36"), w(o, 95.0, 90.0, true), w(me, 66.3, 70.0)), r("hotspot", w(o, 95.0 * f, 90.0, why = "Wi-Fi Direct group as a hotspot"), w(o, 95.0 * f, 90.0), w(me, 60.0, 0.0))))), listOf("log"), p)) }
            return@thread
        }
        val items = l[1].split(";").map { val f = java.io.File(it); com.ashesremain.velox.net.Src(f.name, f.length(), f.lastModified(), false, null, f) }
        com.ashesremain.velox.net.Sender.enqueue(p, "test ${items.size} files", items) } }
    private fun openFrom(i: Intent?) { hook(i); i?.getStringExtra("peer")?.let { com.ashesremain.velox.net.QrPair.open.value = it } }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); com.ashesremain.velox.net.ShareIn.take(this, intent); openFrom(intent) }

    fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun nearbyOk() = granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
        (Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.NEARBY_WIFI_DEVICES))
    fun notifOk() = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    fun btOk() = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
    fun setupDone() = getSharedPreferences("velox", MODE_PRIVATE).getBoolean("setup_done", false)
    fun finishSetup() = getSharedPreferences("velox", MODE_PRIVATE).edit().putBoolean("setup_done", true).apply()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // You opened Velox: a Quit before is over (first of all, before anything runs in the background).
        getSharedPreferences("velox", MODE_PRIVATE).edit().putBoolean("quit", false).commit()
        // No chat is open yet. (An old value here cleared a device's unseen count before you could see it.)
        Alerts.openChat = null
        com.ashesremain.velox.net.Logs.later.value = ""
        Core.start(this)
        if (!updateChecked) { updateChecked = true; com.ashesremain.velox.net.Logs.checkUpdate() }
        try { ContextCompat.startForegroundService(this, Intent(this, VeloxService::class.java)) } catch (_: Exception) {}
        if (setupDone()) requestRuntime()
        setContent { VeloxUi(this) }
        if (savedInstanceState == null) com.ashesremain.velox.net.ShareIn.take(this, intent)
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
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")).fresh())
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).fresh())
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
        try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")).fresh()) } catch (_: Exception) {}
    }

    fun batteryFree(): Boolean = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    fun shareText(text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, "Export speed history"))
    }
}
