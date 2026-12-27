package com.ashesremain.velox.ui

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashesremain.velox.net.*
import com.ashesremain.velox.net.now
import com.ashesremain.velox.net.prefs

/**
 * Bluetooth is off (v0.2.5.2, the owner's wish): a yellow card when Velox is opened, a question when nobody is found, and a
 * glowing line for as long as it's off. Nothing waits for it, nothing covers a running file, and there's always a way out.
 */
object BtHint {
    private fun pr() = Core.ctx.prefs()
    private fun adapter() = try { (Core.ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter } catch (_: Throwable) { null }
    val there by lazy { adapter() != null }
    fun allowed() = Build.VERSION.SDK_INT < 31 || Core.ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
    /** When "Turn on" was tapped (0: not, or it's on). */
    private val triedAt = mutableLongStateOf(0L)
    /** Bumped when a button was tapped, so the screen is drawn again at once. */
    private val taps = mutableIntStateOf(0)

    fun off() = there && !Radios.btOn()
    /** Still off 10 s after "Turn on": it's probably broken. */
    fun failed() = triedAt.longValue > 0 && now() - triedAt.longValue > 10_000 && off()

    /** Once it's really on, everything starts from the beginning. */
    fun look() {
        if (!Radios.btOn()) return
        triedAt.longValue = 0L
        if (pr().contains("bth_no") || pr().contains("bth_broken")) pr().edit().remove("bth_no").remove("bth_broken").apply()
    }

    /** May the card or the question show? Cancel holds until Bluetooth was on again or Velox is updated; after a failed try only until it was on. */
    fun wanted(): Boolean {
        taps.intValue
        if (!there || pr().getBoolean("bth_broken", false) || pr().getString("bth_no", "") == Proto.VERSION) return false
        if (Core.peers.value.any { Mover.liveWith(it).isNotEmpty() }) return false
        return off() || !allowed()
    }
    fun cancel() {
        val e = pr().edit().putString("bth_no", Proto.VERSION); if (failed()) e.putBoolean("bth_broken", true); e.apply()
        Dbg.log("radio", "the hint about Bluetooth: cancelled" + if (failed()) " (it didn't turn on)" else ""); triedAt.longValue = 0L; taps.intValue++
    }

    val title get() = if (!allowed()) "Velox isn't allowed to use Bluetooth" else if (failed()) "Bluetooth didn't turn on" else "Bluetooth is off"
    val text get() = if (!allowed()) "Allow \"Nearby devices\" for Velox, and it finds your devices faster." else if (failed()) "Try it in the phone's settings. Velox also works without it, over the router or with a code." else "With it, Velox finds your devices faster."
    val yes get() = if (!allowed() || failed()) "Open settings" else "Turn on"

    fun go(c: Context) {
        val i = when {
            !allowed() -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))
            failed() -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            else -> { triedAt.longValue = now(); Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE) }
        }
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { try { c.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }
        Dbg.log("radio", "Bluetooth is off: you tapped \"$yes\""); taps.intValue++
    }
}

/** The yellow card at the top of the home screen, like the update's. */
@Composable
fun BtCard() {
    Core.tick.collectAsState().value
    if (!BtHint.wanted()) return
    val c = LocalContext.current; val sh = RoundedCornerShape(20.dp)
    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth().glass(sh).border(1.5.dp, Yellow, sh).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(BtHint.title, color = Yellow, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        Text(BtHint.text, color = TextHi, fontSize = 13.5.sp)
        Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigButton(BtHint.yes, Yellow, Modifier.weight(1f).height(46.dp), dark = true) { BtHint.go(c) }
            BigButton("Cancel", Surface2, Modifier.weight(1f).height(46.dp)) { BtHint.cancel() }
        }
    }
}

/** Nobody found for about 10 s: the stronger hint, once each time the home screen is opened. */
@Composable
fun BtAsk(nobody: Boolean) {
    var since by remember { mutableLongStateOf(0L) }; var closed by remember { mutableStateOf(false) }
    val t = Core.tick.collectAsState().value
    LaunchedEffect(nobody) { since = if (nobody) now() else 0L }
    if (closed || !nobody || since == 0L || maxOf(t, now()) - since < 10_000 || !BtHint.wanted()) return
    val c = LocalContext.current
    VAsk(if (BtHint.allowed() && !BtHint.failed()) "No device found, and Bluetooth is off" else BtHint.title, BtHint.text, BtHint.yes, "Cancel",
        { closed = true; BtHint.go(c) }, { closed = true; BtHint.cancel() }, { closed = true })
}

/** "Velox works better with Bluetooth": glows for as long as Bluetooth is off, in the place of the beacon's line. */
@Composable
fun BtLine(modifier: Modifier = Modifier) {
    val c = LocalContext.current; val d = LocalDensity.current
    val k = remember { Animatable(1f) }
    // Breathes for a few seconds, then stands still (the battery). With animations off in Android it never moves.
    LaunchedEffect(Unit) { if (Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f) repeat(3) { k.animateTo(0.45f, tween(1100)); k.animateTo(1f, tween(1100)) } }
    val base = TextStyle(fontSize = 16.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFE672))
    val words = "Velox works better with Bluetooth"
    Box(modifier.clickable(remember { MutableInteractionSource() }, null) { BtHint.go(c) }.padding(vertical = 6.dp)) {
        for ((blur, col) in listOf(34.dp to Color(1f, 130 / 255f, 0f, 0.5f), 20.dp to Color(1f, 160 / 255f, 10 / 255f, 0.85f), 9.dp to Color(1f, 200 / 255f, 20 / 255f, 0.95f), 3.dp to Color(0xFFFFD21A)))
            Text(words, style = base.copy(shadow = Shadow(col.copy(alpha = col.alpha * k.value), Offset.Zero, with(d) { blur.toPx() })))
        Text(words, style = base)
    }
}
