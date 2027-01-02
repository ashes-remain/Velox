package com.ashesremain.velox.ui

import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Dialog
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.composed
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashesremain.velox.MainActivity
import com.ashesremain.velox.net.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// v0.2.1: pure black, no grey anywhere. Surfaces are warm near-black, edges ember.
val Bg = Color(0xFF000000)
val Surface1 = Color(0xFF0A0403)
val Surface2 = Color(0xFF1E0B08)
val Line = Color(0x59FF6A3D)
val TextHi = Color(0xFFF4F2EC)
val TextLo = Color(0xFFB8ADA8)
val Red = Color(0xFFE5322B)
val Yellow = Color(0xFFFFD21A)
val Orange = Color(0xFFFF8A1F)
val Green = Color(0xFF34D27B)
/** v0.2.0 acrylic: frosted glass over the Ghost V background (a light veil, a bright top edge, a faint border). */
val Glass = Color(0x59000000)
val GlassLine = Ember
val Cream = Color(0xD9F4F2EC)
val BtCol = Color(0xFF5AA9FF)

/** v0.2.1: every former "acrylic" card is black glass now (see Glass.kt). */
fun Modifier.acrylic(shape: androidx.compose.ui.graphics.Shape, dim: Boolean = false): Modifier = this.glass(shape, dim = dim)

sealed class Screen {
    data object Home : Screen()
    data class Chat(val peerId: String) : Screen()
    data class Test(val peerId: String) : Screen()
    data object Prefs : Screen()
}

@Composable
fun VeloxUi(act: MainActivity) {
    // Every surface black (v0.2.4): the menus took Android's own grey from here.
    MaterialTheme(colorScheme = darkColorScheme(primary = Red, secondary = Yellow, background = Bg, surface = Surface1, surfaceContainer = Surface1, surfaceContainerHigh = Surface1,
        surfaceContainerHighest = Surface1, surfaceContainerLow = Surface1, surfaceContainerLowest = Bg, surfaceVariant = Surface1, onSurface = TextHi, onSurfaceVariant = TextLo, outline = Line, outlineVariant = Line)) {
        // Android may throw the screen away while another app is in front: an open visit is still open then (v0.2.5).
        var screen by remember { mutableStateOf<Screen>(Visit.inside?.takeIf { id -> Core.peers.value.any { it.id == id && (it.activeRoute != null || Mover.liveWith(it).isNotEmpty()) } }?.let { Screen.Chat(it) } ?: Screen.Home.also { Visit.inside = null }) }
        // Leaving a chat (v0.2.4): with a fast link of this phone's open it's asked first; else it just happens.
        var leaving by remember { mutableStateOf<Pair<Peer, Screen>?>(null) }
        fun chatOf(s: Screen) = (s as? Screen.Chat)?.peerId ?: (s as? Screen.Test)?.peerId
        fun leaveTo(p: Peer, to: Screen) {
            Alerts.openChat = null
            Visit.left(p)?.let { Toast.makeText(act, it, Toast.LENGTH_LONG).show() }
            screen = to
        }
        fun go(to: Screen) {
            val from = chatOf(screen)
            if (from == null || from == chatOf(to)) { screen = to; return }
            val p = Core.peerFor(from)
            if (Visit.asks(p)) leaving = p to to else leaveTo(p, to)
        }
        var setup by remember { mutableStateOf(!act.setupDone()) }
        val qrOpen by QrPair.open.collectAsState()
        LaunchedEffect(qrOpen) { qrOpen?.let { go(Screen.Chat(it)); QrPair.open.value = null } }
        val swaps by Core.swaps.collectAsState()
        val toHome by QrPair.goHome.collectAsState()
        LaunchedEffect(toHome) { if (now() - toHome < 3000) { QrPair.goHome.value = 0L; Alerts.openChat = null; Visit.inside = null; screen = Screen.Home } }
        val redirect by Beacon.redirect.collectAsState()
        LaunchedEffect(redirect) {
            val r = redirect ?: return@LaunchedEffect
            val s = screen
            if (s is Screen.Chat && s.peerId == r.first) { if (Visit.inside == r.first) Visit.inside = r.second }
            if (s is Screen.Chat && s.peerId == r.first) screen = Screen.Chat(r.second)
            Beacon.redirect.value = null
        }
        BackHandler(enabled = screen != Screen.Home && !setup) { go(Screen.Home) }
        leaving?.let { (p, to) ->
            // The link is gone, or a file is on its way now: nothing left to ask, and on to where you were going (v0.2.5.3).
            LaunchedEffect(p, to) { while (Visit.asks(p)) delay(400); if (leaving?.first === p) { leaving = null; leaveTo(p, to) } }
            VAsk("Leave ${p.name}?", Visit.question(p), "Send another file", "Disconnect",
                onYes = { leaving = null; Visit.pickNow.value = now() },
                onNo = { leaving = null; leaveTo(p, to) }, onDismiss = { leaving = null })
        }
        // A new device asks first, once (v0.2.4).
        val tq by Trust.question.collectAsState()
        tq?.let { q -> TrustAsk(q) }
        // Back on the home screen asks before quitting (Stop in the notification is the other way out).
        var askQuit by remember { mutableStateOf(false) }
        BackHandler(enabled = screen == Screen.Home && !setup) { askQuit = true }
        if (askQuit) AlertDialog(
            onDismissRequest = { askQuit = false },
            containerColor = Surface1,
            title = { Text("Quit Velox?", color = TextHi) },
            text = { Text("Quitting closes any fast link and puts Wi-Fi back as it was. Keep running to stay visible to nearby devices.", color = TextLo) },
            confirmButton = { TextButton(onClick = {
                askQuit = false
                try { act.startService(android.content.Intent(act, com.ashesremain.velox.VeloxService::class.java).setAction("stop")) } catch (_: Exception) {}
                act.finishAndRemoveTask()
            }) { Text("Quit", color = Red) } },
            dismissButton = { TextButton(onClick = { askQuit = false; act.moveTaskToBack(true) }) { Text("Keep running", color = Yellow) } }
        )
        // Which chat is open, so its messages don't count as unseen.
        LaunchedEffect(screen) { com.ashesremain.velox.net.Alerts.openChat = (screen as? Screen.Chat)?.peerId; Beacon.poke() }
        // The Ghost V, drawn sharp at this screen's size: brighter at home, dimmer in chats (user's pick, v0.2.1).
        LaunchedEffect(screen) { Wall.alpha.floatValue = if (screen == Screen.Home) 0.34f else 0.24f }
        // Velox needs the user to join a network: everything behind goes out of focus and one message is left (v0.2.3).
        val shared by ShareIn.now.collectAsState()
        LaunchedEffect(shared) { if (shared != null) askQuit = false }
        val joining by Routes.manualJoin.collectAsState()
        // The same on the device that waits for the other one, and behind Android's own small window (v0.2.5).
        val there by Routes.remoteJoin.collectAsState()
        val asking by Routes.asking.collectAsState()
        val soft = (joining != null || there != null || asking) && android.os.Build.VERSION.SDK_INT >= 31
        Box(Modifier.fillMaxSize().background(Bg)) {
            Box(Modifier.fillMaxSize().then(if (soft) Modifier.blur(22.dp) else Modifier)) {
            WallBackground()
            Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                if (setup) { Setup(act) { act.finishSetup(); setup = false; if (act.nearbyOk()) Prep.runIfDue() }; return@Box }
                shared?.let { sh ->
                    BackHandler { ShareIn.now.value = null }
                    SendTo(sh, chatOf(screen), onSent = {
                        // Choosing the device was the answer already: no question about the chat before it (v0.2.5).
                        val from = chatOf(screen); if (from != null && from != it.id) leaveTo(Core.peerFor(from), Screen.Chat(it.id)) else screen = Screen.Chat(it.id)
                        ShareIn.now.value = null }, onClose = { ShareIn.now.value = null })
                    return@Box
                }
                when (val s = screen) {
                    Screen.Home -> Home(onOpen = { screen = Screen.Chat(it) }, onPrefs = { screen = Screen.Prefs })
                    // The chat holds the device that's there now, never one that was forgotten meanwhile (v0.2.5.1).
                    is Screen.Chat -> key(swaps.let { Core.peerFor(s.peerId) }) { Chat(act, s.peerId, onBack = { go(Screen.Home) }) }
                    is Screen.Test -> key(swaps.let { Core.peerFor(s.peerId) }) { Chat(act, s.peerId, onBack = { go(Screen.Home) }, startTest = true) }
                    Screen.Prefs -> Prefs(act, onBack = { screen = Screen.Home })
                }
                // The join pop-up shows wherever you are in Velox (v0.2.2), not only in the chat.
                if (screen == Screen.Home || screen == Screen.Prefs) Box(Modifier.align(Alignment.TopCenter).padding(top = 60.dp).widthIn(max = 560.dp)) { ManualJoinBanner() }
            }
            }
            if (joining != null) joining?.let { (ssid, pass) -> JoinMessage(ssid, pass, soft) }
            else if (there != null) there?.let { (id, ssid) -> JoinThere(Core.peers.value.firstOrNull { it.id == id }?.name ?: "the other device", ssid, soft) }
            else if (asking) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (soft) 0.62f else 0.93f)))
        }
    }
}

/** A question in black glass (v0.2.4). The yellow button is the kind one; a tap beside it, or Back, changes nothing. */
@Composable
fun VAsk(title: String, text: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val sh = RoundedCornerShape(24.dp)
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(sh).background(Color(0xFF050101)).border(1.dp, EmberEdge.copy(alpha = 0.7f), sh).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = TextHi, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(text, color = Cream, fontSize = 14.5.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(4.dp))
            BigButton(yes, Yellow, Modifier.fillMaxWidth().height(50.dp), dark = true, onClick = onYes)
            BigButton(no, Surface2, Modifier.fillMaxWidth().height(48.dp), onClick = onNo)
        }
    }
}

/** "Sam's phone wants to connect", with the code to compare. Only its buttons close it. */
@Composable
fun TrustAsk(q: Trust.Question) {
    androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        val sh = RoundedCornerShape(24.dp)
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(sh).background(Color(0xFF050101)).border(1.dp, EmberEdge.copy(alpha = 0.7f), sh).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { DeviceGlyph(q.p.plat, true); Spacer(Modifier.width(12.dp)); Text(q.title, color = TextHi, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
            Text(q.text, color = Cream, fontSize = 14.5.sp, lineHeight = 20.sp)
            if (q.code.isNotEmpty()) Text(q.code, color = Yellow, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp))
            BigButton(if (q.kind == "old") "Yes" else "Accept", Yellow, Modifier.fillMaxWidth().height(50.dp), dark = true) { Trust.tap(q, "yes") }
            BigButton("Not now", Surface2, Modifier.fillMaxWidth().height(48.dp)) { Trust.tap(q, "no") }
            Text("Block", color = Red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(10.dp)).clickable { Trust.tap(q, "block") }.padding(horizontal = 18.dp, vertical = 8.dp))
        }
    }
}

/** A menu in black glass with an ember edge, like everything else (v0.2.4). */
@Composable
fun VMenu(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onClose, containerColor = Color(0xF2050101), shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, EmberEdge.copy(alpha = 0.55f)), tonalElevation = 0.dp, content = content)
}

// ---------------------------------------------------------------- icons
@Composable
fun HotspotIcon(size: Dp = 16.dp) {
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(Orange, radius = r * 0.82f, style = Stroke(width = r * 0.28f))
        drawCircle(Orange, radius = r * 0.28f, center = Offset(this.size.width / 2, this.size.height / 2))
    }
}

@Composable
fun DirectIcon(tint: Color = Yellow) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Wifi, "Wi-Fi Direct", tint = tint, modifier = Modifier.size(16.dp))
        Icon(Icons.Filled.SwapHoriz, null, tint = tint, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun PathIcons(paths: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if ("router" in paths) Icon(Icons.Filled.Router, "Router", tint = TextHi, modifier = Modifier.size(16.dp))
        if ("direct" in paths) DirectIcon()
        if ("hotspot" in paths) HotspotIcon()
        if ("bluetooth" in paths) Icon(Icons.Filled.Bluetooth, "Bluetooth", tint = Color(0xFF5AA9FF), modifier = Modifier.size(16.dp))
    }
}

@Composable
fun DeviceGlyph(plat: String, online: Boolean) {
    Box {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x1FFF6A3D)),
            contentAlignment = Alignment.Center
        ) {
            Icon(if (plat == "windows") Icons.Filled.Laptop else Icons.Filled.PhoneAndroid, null, tint = TextHi)
        }
        if (online) Box(
            Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(14.dp).clip(CircleShape).background(Bg).padding(3.dp)
                .clip(CircleShape).background(Green)
        )
    }
}

@Composable
fun RoundButton(icon: ImageVector, desc: String, tint: Color = TextHi, bg: Color = Surface1, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp).clip(CircleShape).background(bg)) {
        Icon(icon, desc, tint = tint)
    }
}

// ---------------------------------------------------------------- home
/**
 * Home (v0.1.25): the logo, one plain status line (nothing that looks like a button but isn't), the devices on
 * glass rows with their route, and a bottom bar: Scan code (camera), My code, Settings.
 */
@Composable
fun Home(onOpen: (String) -> Unit, onPrefs: () -> Unit) {
    val scan = rememberLauncherForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { r ->
        r.contents?.let { QrPair.handle(it) }
    }
    var showMine by remember { mutableStateOf(false) }
    if (showMine) MyQrDialog { showMine = false; QrPair.closeMine() }
    val qrStatus by QrPair.myStatus.collectAsState()
    val peers by Core.peers.collectAsState()
    val tick by Core.tick.collectAsState()
    Core.rev.collectAsState().value.hashCode()      // redrawn with every change (v0.2.2), also when it's the same devices
    val link = remember(tick / 5000) { Platform.linkInfo() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
            Image(painterResource(com.ashesremain.velox.R.drawable.vx_logo), "Velox", modifier = Modifier.height(58.dp))
            Spacer(Modifier.width(8.dp))
            Text("${Proto.VERSION} beta", color = Yellow, fontSize = 11.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        // One plain line: who we are and how we're connected (not a card: it has nothing to tap), with the rename pen.
        val band = link.optString("band")
        val bts by Beacon.status.collectAsState()
        var rename by remember { mutableStateOf(false) }
        if (rename) RenameDialog { rename = false }
        Row(Modifier.padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (band.isNotEmpty()) Green else Yellow))
            Spacer(Modifier.width(8.dp))
            Text("Ready as ${Core.myName}", color = Cream, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.Edit, "Rename this phone", tint = Yellow, modifier = Modifier.padding(start = 6.dp).size(16.dp).clickable { rename = true })
        }
        Text(
            if (band.isNotEmpty()) "${link.optString("standard", "Wi-Fi")} · $band" else Radios.wifiLine(),
            color = if (band.isNotEmpty()) TextLo else Yellow, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 34.dp, end = 18.dp)
        )
        remember(tick / 1000) { BtHint.look() }
        if (BtHint.off()) BtLine(Modifier.padding(start = 34.dp, end = 18.dp))
        else if (bts.isNotEmpty()) Text(bts, color = TextLo, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 34.dp, end = 18.dp))
        if (qrStatus.isNotEmpty() && !showMine) Text(qrStatus, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        val cleaning by Visit.status.collectAsState()
        if (cleaning.isNotEmpty()) Row(Modifier.padding(horizontal = 18.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (cleaning.endsWith("…")) CircularProgressIndicator(color = Yellow, strokeWidth = 2.dp, modifier = Modifier.size(13.dp)) else Icon(Icons.Filled.Check, null, tint = Green, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp)); Text(cleaning, color = Cream, fontSize = 13.sp)
        }
        val lostHome by com.ashesremain.velox.net.Home.stuck.collectAsState()
        lostHome?.let { n ->
            val ctx = LocalContext.current; val sh = RoundedCornerShape(16.dp)
            Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().glass(sh).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(notHomeText(n), color = Cream, fontSize = 13.sp, modifier = Modifier.weight(1f))
                SmallAction("Open Wi-Fi", Icons.Filled.Wifi) { Routes.openWifi(ctx, byYou = true) }
            }
        }
        Leftover(null)
        val fallback = remember(tick / 5000) { Platform.usingFallbackFolder() }
        if (fallback) Warn("Android won't let Velox write to Download/Velox yet. Allow all-files access in Settings so received files land there.")
        if (Core.portBusy) Warn("Velox can't listen on port ${Proto.PORT}. Another app is using it; close it and restart Velox.")
        // v0.2.0: a device Velox finds over Bluetooth only is online too (marked with the Bluetooth icon); Offline is
        // only for devices Velox can't see at all.
        val online = peers.filter { it.online || it.btShown }
        val offline = peers.filter { !it.online && !it.btShown }
        val prepOn by Prep.visible.collectAsState()
        var showOffline by remember { mutableStateOf(false) }
        BtAsk(online.isEmpty())
        // The device that's busy with this one stands first (v0.2.5.2), and goes back a few seconds after the end. The list never
        // moves while a finger is on it.
        val busy = remember { mutableMapOf<String, LongArray>() }; var held by remember { mutableStateOf(false) }; val order = remember { mutableStateOf(emptyList<String>()) }
        for (p in online) if (busyWith(p) != null) busy.getOrPut(p.id) { longArrayOf(now(), 0) }[1] = now() else busy[p.id]?.let { if (now() - it[1] > 4_000) busy.remove(p.id) }
        val first = busy.entries.sortedByDescending { it.value[0] }.map { it.key }
        SideEffect { if (!held && order.value != first) order.value = first }
        val rows = online.sortedBy { p -> order.value.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
        LazyColumn(Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial); held = true
                try { do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial) } while (e.changes.any { it.pressed }) } finally { held = false } } }.weight(1f).fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 720.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
            item { UpdateCard(peers) }
            item { BtCard() }
            item { OnceCards(act = LocalContext.current) }
            if (prepOn) item { PrepCard() }
            item { SectionLabel("Online now") }
            if (online.isEmpty()) item {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    Text("No devices online right now", color = Cream, fontSize = 14.sp)
                    if (offline.isEmpty()) Text("Open Velox on your PC or another phone, with Bluetooth on (or on the same Wi-Fi).", color = TextLo, fontSize = 12.5.sp,
                        modifier = Modifier.padding(top = 3.dp))
                }
            }
            items(rows, key = { it.id }) { Box(Modifier.animateItem()) { PeerRow(it) { onOpen(it.id) } } }
            // Offline devices fold away behind one plain line (always folded at first).
            if (offline.isNotEmpty()) {
                item {
                    val fresh = offline.sumOf { it.unread } + offline.count { it.unread == 0 && it.unreadStopped }
                    Row(Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp).clip(RoundedCornerShape(10.dp)).clickable { showOffline = !showOffline }
                        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${if (showOffline) "Hide" else "Show"} offline devices (${offline.size})", color = Color(0xFFC9BDB7), fontSize = 13.sp)
                        Icon(if (showOffline) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Color(0xFFC9BDB7), modifier = Modifier.padding(start = 2.dp).size(18.dp))
                        if (fresh > 0 && !showOffline) Text(" · $fresh new", color = EmberHot, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (showOffline) items(offline, key = { "off" + it.id }) { PeerRow(it) { onOpen(it.id) } }
            }
        }
        // Bottom bar, where the thumb is.
        Row(Modifier.fillMaxWidth().background(Color(0xB8080605)).padding(top = 6.dp, bottom = 8.dp)) {
            BarButton("Scan code", Icons.Filled.CameraAlt, Yellow, Modifier.weight(1f)) {
                scan.launch(com.journeyapps.barcodescanner.ScanOptions().setPrompt("Scan the Velox code on the other device")
                    .setBeepEnabled(false).setOrientationLocked(false).setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE))
            }
            BarButton("My code", Icons.Filled.QrCode, TextHi, Modifier.weight(1f)) { showMine = true; Thread { QrPair.showMine() }.start() }
            BarButton("Settings", Icons.Filled.Settings, TextHi, Modifier.weight(1f), onClick = onPrefs)
        }
    }
}

/**
 * A new Velox (v0.2.2): big, at the top of the home screen, until it's installed or put off with Later (it's back the
 * next time Velox is opened). When a connected device already runs it, that device can hand it over, no internet needed.
 */
@Composable
fun UpdateCard(peers: List<Peer>) {
    val gh by Logs.newer.collectAsState()
    val notes by Logs.newerNotes.collectAsState()
    val state by Logs.updating.collectAsState()
    val later by Logs.later.collectAsState()
    val from = peers.filter { it.control != null && it.version.isNotEmpty() && com.ashesremain.velox.net.Trust.accepted(it) && Logs.newerThan(it.version, Proto.VERSION) }.maxWithOrNull { a, b -> if (Logs.newerThan(a.version, b.version)) 1 else -1 }
    val v = gh?.takeIf { from == null || !Logs.newerThan(from.version, it) } ?: from?.version ?: return
    if (later == v) return
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth().glass(shape).border(1.5.dp, Yellow, shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Velox $v is out", color = Yellow, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
        Text("You have ${Proto.VERSION}", color = TextLo, fontSize = 12.5.sp)
        if (gh == v) for (n in notes.take(4)) Text("•  $n", color = TextHi, fontSize = 13.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val fromIt = from != null && from.version == v
        val pct by Logs.percent.collectAsState()
        if (pct < 0) BigButton(if (gh != v) "Get it from ${from?.name}" else if (Logs.isReady(v)) "Install now" else "Update now", Yellow, Modifier.fillMaxWidth().height(52.dp), dark = true) {
            if (gh == v) Logs.updateNow(ctx) else from?.let { d -> kotlin.concurrent.thread(isDaemon = true) { Core.requestApk(d, ctx) } }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)), color = Yellow, trackColor = Line)
            IconButton(onClick = { Logs.cancelUpdate() }) { Icon(Icons.Filled.Close, "Stop the download", tint = TextHi) }
        }
        if (state.isNotEmpty()) Text(state, color = Yellow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        val failed by Logs.failed.collectAsState()
        if (failed) SmallAction("Open the page", Icons.Filled.PlayArrow) { Logs.openReleasesPage(ctx) }
        val blocked by Logs.blocked.collectAsState()
        if (blocked) SmallAction("Open the setting", Icons.Filled.Settings) { Logs.askInstallPermission(ctx) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (fromIt && gh == v) Text("Get it from ${from!!.name} (no internet)", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { val d = from; kotlin.concurrent.thread(isDaemon = true) { Core.requestApk(d, ctx) } }.padding(8.dp))
            Spacer(Modifier.weight(1f))
            Text("Later", color = TextLo, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Logs.later.value = v }.padding(8.dp))
        }
    }
}

/** Two offers, each made once: old Velox downloads, and hotspots that older versions left saved in the phone's Wi-Fi. */
@Composable
fun OnceCards(act: android.content.Context) {
    val pr = remember { Core.ctx.prefs() }
    var old by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    var wifi by remember { mutableStateOf(pr.getBoolean("had_older", false) && !pr.getBoolean("old_wifi_done", false)) }
    LaunchedEffect(Unit) { if (pr.getString("old_asked", "") != Proto.VERSION) old = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Logs.oldDownloads() } }
    @Composable fun card(text: String, yes: String, icon: ImageVector, onYes: () -> Unit, onNo: () -> Unit) = Column(
        Modifier.padding(horizontal = 14.dp, vertical = 5.dp).fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, color = Cream, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SmallAction(yes, icon, onYes); SmallAction("Keep them", Icons.Filled.Close, onNo) }
    }
    if (old.isNotEmpty()) card("${old.size} older Velox file${if (old.size == 1) "" else "s"} in Download/Velox (${Platform.size(old.sumOf { it.length() })}). Velox ${Proto.VERSION} doesn't need ${if (old.size == 1) "it" else "them"}.", "Delete them", Icons.Outlined.Delete,
        { var n = 0; for (f in old) if (f.delete()) n++; Dbg.log("update", "deleted $n of ${old.size} old Velox downloads"); pr.edit().putString("old_asked", Proto.VERSION).apply(); old = emptyList() },
        { pr.edit().putString("old_asked", Proto.VERSION).apply(); old = emptyList() })
    else if (wifi) card("Older Velox versions left hotspots in this phone's Wi-Fi list (\"DIRECT-…\"). Only you can remove them there.", "Open Wi-Fi settings", Icons.Filled.Wifi,
        { pr.edit().putBoolean("old_wifi_done", true).apply(); wifi = false; Routes.openWifi(act, byYou = true) }, { pr.edit().putBoolean("old_wifi_done", true).apply(); wifi = false })
}

@Composable
fun BarButton(label: String, icon: ImageVector, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = TextHi, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** A route as a small coloured capsule: icon + name. */
@Composable
fun RouteTag(r: String) {
    val col = routeCol(r)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(col.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(routeIcon(r), null, tint = col, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(if (r == "direct") "Direct" else Proto.routeLabel(r), color = col, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
    }
}

/** Found over Bluetooth only: a blue capsule, no route (nothing is connected yet). */
@Composable
fun BtTag() {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(BtCol.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Bluetooth, null, tint = BtCol, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text("Bluetooth", color = BtCol, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
    }
}

/** The rename pen: this device's name, changed here; the other devices update at once. */
@Composable
fun RenameDialog(onClose: () -> Unit) {
    var name by remember { mutableStateOf(Core.myName) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Surface1,
        title = { Text("Rename this phone", color = TextHi) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedBorderColor = Yellow, unfocusedBorderColor = Line))
        },
        confirmButton = { TextButton(onClick = { val n = name.trim(); if (n.isNotEmpty()) Thread { Core.setName(n) }.start(); onClose() }) { Text("Save", color = Yellow) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = TextHi) } }
    )
}

/** A checklist mark: green ✓ done, red ✕ failed, spinning yellow ring running, a clock for later, grey circle next. */
@Composable
fun Mark(state: String, size: Dp = 18.dp) {
    when (state) {
        "done" -> Icon(Icons.Filled.CheckCircle, "Done", tint = Green, modifier = Modifier.size(size))
        "failed" -> Icon(Icons.Filled.Cancel, "Failed", tint = Red, modifier = Modifier.size(size))
        "running" -> CircularProgressIndicator(color = Yellow, strokeWidth = 2.dp, modifier = Modifier.size(size - 2.dp))
        "later" -> Icon(Icons.Filled.Schedule, "Later", tint = Yellow, modifier = Modifier.size(size))
        else -> Icon(Icons.Filled.RadioButtonUnchecked, "Next", tint = Color(0x80FFC2A8), modifier = Modifier.size(size))
    }
}

/** "Preparing this phone": the self-check, shown openly as a checklist on the home screen. */
@Composable
fun PrepCard() {
    val steps by Prep.steps.collectAsState()
    val run by Prep.running.collectAsState()
    val tryIt by Prep.canTry.collectAsState()
    Prep.tick.collectAsState().value
    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().acrylic(RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (run) "Preparing this phone…" else "This phone is ready", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        if (run) Text("Checking what it can host, so the fastest way is picked without trial and error. Sending waits until this is done.", color = TextLo, fontSize = 12.sp)
        if (!run) Text("Velox kept this phone awake ${Quiet.awakeToday() / 60_000} min today", color = TextLo, fontSize = 12.sp)
        val used = remember(run) { Battery.today() }
        if (!run && used.isNotEmpty()) Text(used, color = TextLo, fontSize = 12.sp)
        for (st in steps) Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 1.dp)) { Mark(st.state) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(st.title, color = TextHi, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                if (st.note.isNotEmpty()) Text(st.note, color = if (st.state == "failed") Color(0xFFFF8F80) else TextLo, fontSize = 12.sp)
                if (st.key == "hotspot" && st.state == "later" && tryIt && !run) Column(Modifier.padding(top = 6.dp)) {
                    SmallAction("Try anyway", Icons.Filled.Refresh) { Prep.tryAnyway() }
                    Text("This phone may leave its Wi-Fi for about 10 seconds.", color = TextLo, fontSize = 11.5.sp, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

@Composable
fun Warn(s: String) = Text(
    s, color = Color(0xFF17140A), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(Yellow).padding(12.dp)
)

@Composable
fun SectionLabel(s: String) = Text(
    s.uppercase(), color = Cream, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
    modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp)
)

/** What this device is doing with [p] right now, as the route it goes over ("" not known yet); null: nothing (v0.2.5.2). */
fun busyWith(p: Peer): String? {
    val x = p.events.value.lastOrNull { it is TransferEvent && it.startMs > 0 && !it.finished && !it.byHand } as? TransferEvent
    if (x != null) return x.route
    return if (SpeedState.testingWith() == p.id) LiveTest.current ?: "" else null
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PeerRow(p: Peer, onClick: () -> Unit) {
    // The row reads the clock and the change counter itself: Compose skips a row whose parameters look the same.
    Core.tick.collectAsState().value
    Core.rev.collectAsState().value
    val events by p.events.collectAsState()
    // The latest file or message, or a question that holds something up. Never a speed test's result or a route question
    // (v0.2.3): the route is said in one place only, the badge.
    val last = events.lastOrNull { it is TextEvent || it is TransferEvent || it is ResumeEvent || it is RouteAskEvent }
    val testing = SpeedState.testingWith() == p.id
    val waits = Routes.waitingFor(p)
    // Long-press → Remove device (with a confirmation): its chat, records and results go.
    var askRemove by remember { mutableStateOf(false) }
    val blocked = remember(p.id, Core.rev.collectAsState().value) { Trust.blocked(p) }
    if (askRemove) {
        if (blocked) VAsk("Unblock ${p.name}?", "It may ask to connect again.", "Unblock", "Leave it blocked", { askRemove = false; Trust.unblock(p) }, { askRemove = false }, { askRemove = false })
        else VAsk("Forget ${p.name}?", "Its chat, transfer records and speed results on this phone are deleted, and it has to ask again before it can connect." +
            if (p.plat == "windows") " It may still know the hotspot password of a PC: that one is changed in Windows." else "", "Keep it", "Forget this device", { askRemove = false }, { askRemove = false; Trust.forget(p) }, { askRemove = false })
    }
    val here = p.online || p.btShown
    // Forgotten, or never met (v0.2.5.1): said in the row, so nobody wonders why it asks.
    val stranger = remember(p, Core.rev.collectAsState().value) { Trust.state(p) }
    val unseen = p.unread > 0 || p.unreadStopped
    // The transfer with this device fills its row from left to right, like the Windows taskbar during a copy.
    val x = events.lastOrNull { it is TransferEvent && it.startMs > 0 && (!it.finished || now() - it.endMs < 3_000) } as? TransferEvent
    val running = x != null && !x.finished
    val pct = if (x == null || x.total <= 0) 0f else (x.shown().toFloat() / x.total).coerceIn(0f, 1f)
    // A test fills the row too, and vanishes the moment it ends: no sweep, no glow.
    val test = testing && !running
    val fillTo by androidx.compose.animation.core.animateFloatAsState(if (x == null) 0f else if (x.finished && x.ok) 1f else pct, androidx.compose.animation.core.tween(350, easing = androidx.compose.animation.core.LinearEasing), label = "fill")
    val fillA by androidx.compose.animation.core.animateFloatAsState(when {
        x == null || x.cancelled -> 0f
        running -> if (x.paused) 0.13f else 0.28f
        x.ok -> if (now() - x.endMs < 700) 0.55f else 0f          // done: a short bright sweep, then it fades
        else -> if (now() - x.endMs < 2_000) 0.35f else 0f         // stopped: red for a moment
    }, androidx.compose.animation.core.tween(500), label = "fillAlpha")
    val fillCol = if (x != null && x.finished && !x.ok) Red else EmberHot
    // Something unseen: the ember edge glows, gently pulsing.
    val pulse = if (unseen) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "glow")
        t.animateFloat(0.45f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1300), androidx.compose.animation.core.RepeatMode.Reverse), label = "glow").value
    } else 0f
    val shape = RoundedCornerShape(16.dp)
    // Something is going on with it (v0.2.5.2): the whole edge glows strongly, in the colour of the route it goes over.
    val active = busyWith(p)
    val busyA by androidx.compose.animation.core.animateFloatAsState(if (active != null) 1f else 0f, androidx.compose.animation.core.tween(600), label = "busy")
    val busyCol by androidx.compose.animation.animateColorAsState(if (active.isNullOrEmpty()) Yellow else routeCol(active), androidx.compose.animation.core.tween(500), label = "busyCol")
    Row(
        Modifier.padding(horizontal = 14.dp + 4.dp * busyA, vertical = 5.dp + 9.dp * busyA).fillMaxWidth().busyGlow(busyA, busyCol).emberGlow(pulse * (1f - busyA)).acrylic(shape, dim = !here && !unseen)
            .drawBehind { if (test) drawRect(EmberHot.copy(alpha = 0.28f), size = androidx.compose.ui.geometry.Size(size.width * SpeedState.part(), size.height)) else if (fillA > 0.005f && fillTo > 0f) drawRect(fillCol.copy(alpha = fillA), size = androidx.compose.ui.geometry.Size(size.width * fillTo, size.height)) }
            .then(if (busyA > 0.02f) Modifier.border(2.4.dp, busyCol.copy(alpha = busyA), shape) else if (unseen) Modifier.border(1.8.dp, EmberEdge.copy(alpha = 0.55f + 0.45f * pulse), shape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = { if (blocked || Trust.something(p)) askRemove = true }).padding(horizontal = 12.dp, vertical = 10.dp)
            .alpha(if (here || unseen) 1f else 0.7f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DeviceGlyph(p.plat, here)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, color = TextHi, fontWeight = if (unseen) FontWeight.ExtraBold else FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            Text(
                if (blocked) "Blocked · hold to unblock" else if (running && x != null) rowText(x) else if (test) (if (SpeedState.remoteOn()) "Speed test running" else "Running a speed test") + SpeedState.leftText().let { if (it.isEmpty()) "" else " · $it" }
                else if (waits.isNotEmpty()) waits else if (stranger.isNotEmpty() && here && p.unread == 0) stranger else (if (p.unread > 1) "${p.unread} new · " else "") + when (last) {
                    is TextEvent -> (if (last.mine) "You: " else "") + last.text
                    is TransferEvent -> (if (last.mine) "You: " else "") + last.title + " · " + last.status
                    is ResumeEvent -> "Continue ${last.title}?"
                    is RouteAskEvent -> "Choose how to send"
                    else -> if (p.control != null) "Online · ${p.linkLabel}" else if (p.online) "Online"
                        else if (p.btShown) "Online · Bluetooth" else "Last seen ${ago(p.lastSeen)}"
                },
                color = if (unseen) Color(0xFFFFC2A8) else TextLo, fontWeight = if (unseen) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (!p.online && p.btShown) Text(if (Radios.wifiOn()) "Bluetooth · tap to connect" else "Bluetooth · turn on Wi-Fi to connect", color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp))
        }
        if (running) { Spacer(Modifier.width(8.dp)); Text("${(pct * 100).toInt()}%", color = Color(0xFFFFC2A8), fontWeight = FontWeight.Bold, fontSize = 13.sp) }
        if (unseen) {
            // How many you haven't seen (a stopped transfer keeps its red "!").
            Spacer(Modifier.width(8.dp))
            Box(Modifier.defaultMinSize(minWidth = 30.dp, minHeight = 23.dp).clip(RoundedCornerShape(12.dp))
                .background(if (p.unreadStopped) Red else EmberHot).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Text(if (p.unread > 99) "99+" else if (p.unread > 0) "${p.unread}" else "!", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        // A route tag only for a real link on that route; found over Bluetooth only: the Bluetooth mark.
        if (running || test) {}         // the row itself says it all while a transfer or a test runs
        else if (p.control != null) { Spacer(Modifier.width(8.dp)); RouteTag(p.shownRoute) }
        else if (p.btShown) { Spacer(Modifier.width(8.dp)); BtTag() }
    }
}

/** The running transfer in the device's row: "Sending 3 files · 62 % · 88 MB/s · 12 s left". */
private fun rowText(x: TransferEvent): String {
    val pct = if (x.total > 0) (x.shown() * 100 / x.total).toInt() else 0
    if (x.moving.isNotEmpty()) return "Moving to ${x.moving}…"
    if (x.paused) return "Paused · $pct % · ${x.title}"
    val v = x.liveMbps()
    val left = if (v > 0) " · ${SpeedState.dur(((x.total - x.shown()).coerceAtLeast(0) * 8.0 / (v * 1000)).toLong()).replace(Regex("\\.\\d s$"), " s")} left" else ""
    return "${if (x.mine) "Sending" else "Receiving"} ${if (x.files == 1) x.title else "${x.files} files"} · $pct % · ${SpeedState.mb(v)}$left"
}

fun ago(t: Long): String {
    if (t == 0L) return "a while ago"
    val s = (now() - t) / 1000
    return when { s < 60 -> "just now"; s < 3600 -> "${s / 60} min ago"; s < 86400 -> "${s / 3600} h ago"; else -> "${s / 86400} d ago" }
}

// ---------------------------------------------------------------- chat
/** The other device is running a speed test with this one: its log, live, with Stop. Tap for the full log. */
@Composable
fun RemoteTestCard(p: Peer, onOpen: () -> Unit) {
    Core.tick.collectAsState().value
    val remote by SpeedState.remote.collectAsState()
    val lines by SpeedState.lines.collectAsState()
    if (remote != p.id || !SpeedState.remoteOn()) return
    Column(
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .glass(RoundedCornerShape(16.dp)).clickable { onOpen() }.padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Speed test running on ${p.name}", color = Yellow, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("Stop", color = Red, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { kotlin.concurrent.thread(isDaemon = true) { SpeedState.stopRemote(p) } }.padding(8.dp))
        }
        for (l in lines.takeLast(4)) Text(l, color = TextLo, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** What the chat list shows: one event, or a run of status lines folded into one (v0.1.25). */
sealed class ChatItem {
    class One(val e: Event) : ChatItem()
    class Steps(val lines: List<InfoEvent>) : ChatItem()
}

/** Files, messages and cards stay as they are; each run of status lines between them becomes one folded line. */
fun chatItems(events: List<Event>): List<ChatItem> {
    val out = mutableListOf<ChatItem>()
    var run = mutableListOf<InfoEvent>()
    // What failed during a test is on its card; the red lines around the card only repeat it (v0.2.3).
    val tests = events.filterIsInstance<ResultEvent>().map { (it.time - (it.data?.optLong("secs") ?: 0L) * 1000 - 5_000)..(it.time + 10_000) }
    for (e in events) {
        if (e is InfoEvent && tests.any { e.time in it } && failedLine(e.text)) continue
        if (e is InfoEvent) { run += e; continue }
        if (run.isNotEmpty()) { out += ChatItem.Steps(run); run = mutableListOf() }
        out += ChatItem.One(e)
    }
    if (run.isNotEmpty()) out += ChatItem.Steps(run)
    return out
}

private val stepTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

private fun failedLine(s: String) = listOf("failed", "couldn't", "didn't", "error", "doesn't answer", "not in time", "ran out").any { s.contains(it, ignoreCase = true) }

/**
 * A folded run of status lines. While something is happening (the newest line is fresh and it's the end of the
 * chat) it's the one live line, updating in place; afterwards a small summary. Tap: the steps, in a see-through
 * pop-up; tap outside to close it.
 */
@Composable
fun StepsLine(lines: List<InfoEvent>, last: Boolean, tick: Long, p: Peer) {
    var open by remember { mutableStateOf(false) }
    val newest = lines.last()
    val live = last && tick - newest.time < 15_000
    val failed = !live && failedLine(newest.text)
    // The colour of the route the line is about (v0.2.5.2: it was violet for all of them).
    val col = LiveTest.routeOf(newest.text.removePrefix("${p.name}: ")).ifEmpty { lines.asReversed().firstNotNullOfOrNull { l -> LiveTest.routeOf(l.text).ifEmpty { null } } ?: "" }.let { if (it.isEmpty()) Cream else routeCol(it) }
    val text = newest.text + if (lines.size > 1 && !live) " · ${lines.size} steps" else ""
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 330.dp).clip(RoundedCornerShape(16.dp))
                .background(if (live) col.copy(alpha = 0.16f) else Color(0xA80E0806))
                .border(1.dp, if (live) col.copy(alpha = 0.5f) else GlassLine, RoundedCornerShape(16.dp))
                .clickable { open = true }.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (live) { Box(Modifier.size(8.dp).clip(CircleShape).background(col)); Spacer(Modifier.width(8.dp)) }
            Text(text, color = if (failed) Color(0xFFFF8F80) else if (live) androidx.compose.ui.graphics.lerp(col, Color.White, 0.6f) else Color(0xFFC9C4BC),
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (!live) Text("  ›", color = TextLo, fontSize = 13.sp)
        }
    }
    if (open) Dialog(onDismissRequest = { open = false }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).glass(RoundedCornerShape(20.dp))
                .border(1.dp, GlassLine, RoundedCornerShape(20.dp)).padding(16.dp)
        ) {
            val ctx = LocalContext.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("What happened", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { open = false }.semanticsText("Close"), contentAlignment = Alignment.Center) { Text("✕", color = TextHi, fontSize = 17.sp) }
                ItemMenu({ lines.joinToString("\n") { stepTime.format(Date(it.time)) + "  " + it.text } }, { open = false; for (l in lines) Core.remove(p, l) }, tint = TextHi)
            }
            Text("Long-press a line to copy it", color = TextLo, fontSize = 11.sp)
            ctx.hashCode()
            Spacer(Modifier.height(10.dp))
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (l in lines) Row(Modifier.copyOnLongPress(l.text)) {
                    Text(stepTime.format(Date(l.time)), color = Color(0xFF8E8A93), fontSize = 11.5.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(l.text, color = if (failedLine(l.text)) Color(0xFFFF8F80) else routeTextCol(LiveTest.routeOf(l.text)).let { if (it == TextLo) Color(0xFFC9C4BC) else it },
                        fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
fun Chat(act: MainActivity, peerId: String, onBack: () -> Unit, startTest: Boolean = false) {
    val p = remember(peerId) { Core.peerFor(peerId) }
    val events by p.events.collectAsState()
    val stranger = remember(p, Core.rev.collectAsState().value) { Trust.state(p) }
    val tick by Core.tick.collectAsState()
    var text by remember { mutableStateOf("") }
    // The speed test pops up from the bottom: 0 closed, 1 half the screen, 2 full height (the log open).
    var sheet by remember { mutableIntStateOf(if (startTest) 1 else 0) }
    BackHandler(enabled = sheet > 0) { sheet = 0 }
    val onTest = { sheet = 1 }
    // v0.2.0: any test with this device (started here or there) raises the sheet to full height at once; it stays
    // up after the test until you pull it down.
    val running by SpeedState.running.collectAsState()
    val remoteTest by SpeedState.remote.collectAsState()
    val testWith = remember(running, remoteTest, tick / 1000) { SpeedState.testingWith() }
    LaunchedEffect(testWith == p.id) { if (testWith == p.id) sheet = 2 }
    // Where the header ends: the full sheet stops below it (a strip stays visible above the handle).
    val density = androidx.compose.ui.platform.LocalDensity.current
    var headerBottom by remember { mutableStateOf(64.dp) }
    // Android's picker forgets its sorting every time; opening it in the folder used last is what an app can do about it.
    val prefs = remember { Core.ctx.prefs() }
    fun lastDir(k: String) = prefs.getString(k, null)?.let { try { android.net.Uri.parse(it) } catch (_: Exception) { null } }
    val pickFiles = rememberLauncherForActivityResult(object : ActivityResultContracts.OpenMultipleDocuments() {
        override fun createIntent(context: android.content.Context, input: Array<String>) = super.createIntent(context, input).also { i ->
            if (android.os.Build.VERSION.SDK_INT >= 26) lastDir("pick_file")?.let { i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
    }) { uris ->
        KeepAlive.pick(p, false, tell = true)
        uris.firstOrNull()?.let { prefs.edit().putString("pick_file", it.toString()).apply() }
        if (uris.isNotEmpty()) Thread {
            val items = Platform.fromUris(uris)
            if (items.isNotEmpty()) Sender.enqueue(p, if (items.size == 1) items[0].path else batchTitle(items.map { it.path }), items)
        }.start()
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        KeepAlive.pick(p, false, tell = true)
        if (uri != null) prefs.edit().putString("pick_dir", uri.toString()).apply()
        if (uri != null) Thread {
            try {
                p.add(InfoEvent("Reading folder…"))
                val items = Platform.fromTree(uri)
                if (items.none { !it.dir }) p.add(InfoEvent("That folder has no files Velox can read"))
                else Sender.enqueue(p, items.first().path + " (${items.count { !it.dir }} files)", items)
            } catch (e: Throwable) {
                Dbg.log("send", "folder: " + android.util.Log.getStackTraceString(e).take(3000))
                p.add(InfoEvent("Couldn't send the folder: ${e.message ?: e.javaClass.simpleName}"))
            }
        }.start()
    }
    LaunchedEffect(peerId) { Visit.entered(p) }
    val pickNow by Visit.pickNow.collectAsState()
    LaunchedEffect(pickNow) { if (now() - pickNow < 3000) { Visit.pickNow.value = 0L; KeepAlive.pick(p, true, tell = true); pickFiles.launch(arrayOf("*/*")) } }
    // Two phones on the same router: straight to each other (TDLS) from the moment the chat is open.
    LaunchedEffect(peerId, p.control != null) { if (p.control != null) kotlin.concurrent.thread(isDaemon = true) { try { Tdls.on(p, "the chat is open") } catch (_: Throwable) {} } }
    val listState = rememberLazyListState()
    val shown = remember(events) { chatItems(events) }
    LaunchedEffect(shown.size, events.size) { if (shown.isNotEmpty()) listState.animateScrollToItem(shown.size - 1) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Color(0x8C0A0605))
            .onGloballyPositioned { c -> headerBottom = with(density) { (c.positionInParent().y + c.size.height).toDp() } }
            .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = TextHi) }
            DeviceGlyph(p.plat, p.online)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(
                    // Plain words: the route in use, and whether it's your pick or Auto's.
                    if (p.switching.isNotEmpty()) p.switching
                    else if (stranger.isNotEmpty() && (p.online || p.btNearby)) stranger
                    else if (p.control != null) {
                        val m = p.manualRoute
                        if (m == null) "${p.linkLabel} · Auto"
                        else if (Visit.isKept(p)) (if (p.runs(m)) "${p.nameOf(m)} · kept" else "${p.linkLabel} now · ${p.nameOf(m)} kept")
                        else if (p.runs(m)) "${p.linkLabel} · chosen"
                        else "${p.linkLabel} now · ${p.nameOf(m)} chosen"
                    } else if (p.online) "Connecting…"
                    else if (p.btNearby) "Nearby via Bluetooth · " + Beacon.describe(p) else "Offline",
                    color = if (stranger.isNotEmpty()) Yellow else if (p.control != null) routeTextCol(p.shownRoute) else TextLo, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (p.control == null && p.btNearby) {
                Text("Connect", color = Color(0xFF17140A), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(12.dp)).background(Yellow)
                        .clickable { Thread {
                            // Just in time: Wi-Fi off → Android's Wi-Fi sheet; once it's on, the connect carries on.
                            if (!Radios.needWifi()) { p.add(InfoEvent(Radios.wifiLine())); return@Thread }
                            if (p.plat == "windows") Beacon.connectToPc(p, 0) else PhoneSwitch.activate(p)
                        }.start() }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            }
            RoutePicker(p)
            if (p.control != null || !p.btNearby) RoundButton(Icons.Filled.Speed, "Speed test", tint = Yellow, bg = Color(0x1FFF6A3D), onClick = onTest)      // beside "Connect" the name needs the room
            ChatMenu(p)
        }
        // Both devices should run the same Velox (the way they talk changes between versions).
        // The bar names the older device. On the newer one it tells the other to update (a phone gets this
        // phone's own installer); on the older one it opens Releases.
        if (p.version.isNotEmpty() && p.version != Proto.VERSION && com.ashesremain.velox.net.Trust.accepted(p)) {
            val theyOld = Logs.newerThan(Proto.VERSION, p.version)
            val c = ctxOf()
            Text(
                if (!theyOld) "${p.name} runs Velox ${p.version}, this phone ${Proto.VERSION}: update this phone · tap to get it from ${p.name}"
                else if (p.plat == "android") "${p.name} runs Velox ${p.version}, this phone ${Proto.VERSION}: ${p.name} needs the update · tap to send it Velox ${Proto.VERSION}"
                else "${p.name} runs Velox ${p.version}, this phone ${Proto.VERSION}: ${p.name} needs the update · tap to tell ${p.name}",
                color = Color(0xFF17140A), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Yellow)
                    .clickable {
                        // Older here: the newer device sends its app over Velox (no internet, no Releases page).
                        if (!theyOld) Thread { Core.requestApk(p, c) }.start()
                        else Thread { Core.askToUpdate(p) }.start()
                    }.padding(10.dp)
            )
        }
        // An open fast link stays open (like Feem/SHAREit); this is the way back.
        // Not while the route still is the router, or while a transfer is being moved onto the new link (v0.2.2).
        if (p.route != "router" && p.online && events.none { it is TransferEvent && it.moving.isNotEmpty() }) Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Glass).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text((if (p.plat == "windows" && p.route == "direct" && !p.cable) "${p.name} is offline while this phone's hotspot is open. " else "On ${p.linkLabel}. ") +
                "It closes when you leave this chat", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("Back to router", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    // With a route picked by hand, the router becomes the pick (the menu shows what's really used).
                    Thread {
                        if (p.manualRoute != null || Core.activeBulk.get() > 0) PhoneSwitch.setManual(p, "router")
                        else if (p.plat == "windows") Core.send(p, Proto.obj("t" to "route_close")) else PhoneSwitch.deactivate(p)
                    }.start()
                }.padding(6.dp))
        }
        ManualJoinBanner(); Leftover(p); NotHome(p)
        // A test with another device: only a small strip here (the panel belongs to the open chat).
        if (testWith != null && testWith != p.id) {
            val other = Core.peers.value.firstOrNull { it.id == testWith }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().acrylic(RoundedCornerShape(12.dp))
                .clickable { QrPair.open.value = testWith }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Yellow, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(8.dp))
                Text("Testing with ${other?.name ?: "another device"}…", color = TextHi, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Text("Open", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 760.dp), state = listState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown.size) { i ->
                when (val item = shown[i]) {
                    is ChatItem.One -> EventView(item.e, tick, p)
                    is ChatItem.Steps -> StepsLine(item.lines, i == shown.size - 1, tick, p)
                }
            }
        }
        RemoteTestCard(p, onTest)
        Row(Modifier.fillMaxWidth().background(Color(0xB30A0605)).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VChip("Files", Icons.Filled.AttachFile) { KeepAlive.pick(p, true, tell = true); pickFiles.launch(arrayOf("*/*")) }
            VChip("Folder", Icons.Filled.Folder) { KeepAlive.pick(p, true, tell = true); pickFolder.launch(lastDir("pick_dir")) }
            VChip("Speed test", Icons.Filled.Speed) { onTest() }
            Spacer(Modifier.weight(1f))
            // The log, one tap away in every chat (v0.2.5.5): both devices, the last hour. The rest is in the menu above.
            val lact = LocalContext.current as? MainActivity
            Box(Modifier.size(36.dp).glass(CircleShape).clip(CircleShape).clickable {
                Toast.makeText(lact, "Collecting both logs…", Toast.LENGTH_SHORT).show()
                kotlin.concurrent.thread(isDaemon = true) { val f = Logs.collect("hour2", p); lact?.runOnUiThread { Toast.makeText(lact, if (f != null) "Both logs, last hour: saved and copied" else "Couldn't collect the logs", Toast.LENGTH_LONG).show() } }
            }.semanticsText("Collect both logs: last hour"), contentAlignment = Alignment.Center) { Notepad(17.dp) }
        }
        Row(Modifier.fillMaxWidth().background(Color(0xB30A0605)).padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Message", color = TextLo) }, shape = RoundedCornerShape(22.dp), maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) { val t = text; text = ""; Thread { Core.sendText(p, t) }.start() } }),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedBorderColor = Yellow, unfocusedBorderColor = Line,
                    focusedContainerColor = Color(0xFF0A0403), unfocusedContainerColor = Color(0xCC0A0403))
            )
            Spacer(Modifier.width(8.dp))
            RoundButton(Icons.AutoMirrored.Filled.Send, "Send", tint = Color(0xFF17140A), bg = Yellow) {
                if (text.isNotBlank()) { val t = text; text = ""; Thread { Core.sendText(p, t) }.start() }
            }
        }
    }
    if (sheet > 0) SpeedSheet(act, p, size = sheet, top = headerBottom, onSize = { sheet = it })
    }
}

/**
 * The speed test sheet (v0.2.0): half the screen when opened, full height when a test starts (the log open). Full
 * height stops below the chat's header, so a strip of it stays visible; tapping it (or the dimmed chat) closes the
 * sheet. Drag the handle down to make it smaller or close it, up for full height.
 */
@Composable
fun SpeedSheet(act: MainActivity, p: Peer, size: Int, top: Dp, onSize: (Int) -> Unit) {
    val quiet = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().background(Color(0x8C000000)).clickable(interactionSource = quiet, indication = null) { onSize(0) })
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val full = size == 2
        val h = if (full) (maxHeight - top - 6.dp).coerceAtLeast(240.dp) else maxHeight * 0.56f
        var drag by remember { mutableFloatStateOf(0f) }
        val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
        Column(
            Modifier.fillMaxWidth().widthIn(max = 760.dp).height(h).glass(shape)
                .border(1.dp, GlassLine, shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        ) {
            // The handle and title: drag here.
            Column(
                Modifier.fillMaxWidth().pointerInput(full) {
                    detectVerticalDragGestures(
                        onDragStart = { drag = 0f },
                        onDragEnd = {
                            if (drag < -40f) onSize(2)
                            else if (drag > 40f) onSize(if (full) 1 else 0)
                            drag = 0f
                        }
                    ) { _, dy -> drag += dy }
                }.padding(top = 8.dp)
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x66FF6A3D)))
                Row(Modifier.padding(start = 18.dp, end = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Column { Text("Speed test", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text("The numbers are approximate.", color = TextLo, fontSize = 12.sp) }
                        Text("with ${p.name}" + if (!full) " · drag up for the full log" else " · drag down to shrink", color = TextLo, fontSize = 12.sp)
                    }
                    IconButton(onClick = { onSize(0) }) { Icon(Icons.Filled.Close, "Close", tint = TextHi) }
                }
            }
            SpeedBody(act, p, full)
        }
    }
}

@Composable
fun VChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.glass(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = TextHi, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

/** Opens the GitHub Releases page (and nothing more). */
fun openReleases(ctx: android.content.Context) {
    try {
        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/ashes-remain/Velox/releases"))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}
fun ctxOf(): android.content.Context = Core.ctx

/** Long-press copies the text (with a short "Copied" note where Android doesn't show its own). */
/** A quick tap (no long-press, no drag) anywhere on this, even over selectable text: nothing is consumed. */
fun Modifier.onQuickTap(onTap: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
        var moved = false
        while (true) {
            val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
            if (!c.pressed) {
                if (!moved && c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) onTap()
                break
            }
        }
    }
}

/** Puts [text] on the clipboard (with a short "Copied" where Android doesn't show its own). */
fun copyText(ctx: android.content.Context, text: String) {
    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("Velox", text))
    if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

/** The ⋮ on a chat item: Copy (the whole item) and Delete (this device only; only Clear chat affects both). */
@Composable
fun ItemMenu(copy: () -> String, onDelete: () -> Unit, tint: Color = TextLo) {
    var open by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Box {
        Box(Modifier.size(28.dp).clip(CircleShape).clickable { open = true }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MoreVert, "More", tint = tint, modifier = Modifier.size(18.dp))
        }
        VMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Copy", color = TextHi) }, onClick = { open = false; copyText(ctx, copy()) })
            DropdownMenuItem(text = { Text("Delete", color = Red) }, onClick = { open = false; onDelete() })
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.copyOnLongPress(text: String): Modifier = composed {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    combinedClickable(onClick = {}, onLongClick = {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Velox", text))
        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
    })
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun EventView(e: Event, tick: Long, p: Peer) {
    when (e) {
        is TextEvent -> Row(Modifier.fillMaxWidth(), horizontalArrangement = if (e.mine) Arrangement.End else Arrangement.Start) {
            // Long-press a word: just that word, with Android's handles and Copy bar. A tap: the menu for a short message; a
            // long one opens and closes with one tap anywhere on it (v0.2.4). ⋮ stands at the top right.
            var menu by remember(e) { mutableStateOf(false) }
            var expanded by remember(e) { mutableStateOf(false) }
            val body = remember(e) { e.text.trimEnd() }
            val lines = remember(e) { body.count { it == '\n' } + 1 }
            // Folded only when that hides something worth it.
            val long = lines >= 15 || body.length > 1200
            val folded = remember(e) { body.lineSequence().take(10).joinToString("\n").take(900).trimEnd() }
            val hidden = lines - folded.count { it == '\n' } - 1
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val top = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
            val scope = rememberCoroutineScope()
            fun fold() { expanded = !expanded; if (!expanded) scope.launch { delay(60); top.bringIntoView() } }
            Box {
                Column(
                    Modifier.widthIn(max = 300.dp).glass(RoundedCornerShape(18.dp), mine = e.mine, dim = e.pending)
                        .then(if (long) Modifier else Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { menu = true })
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 10.dp)
                ) {
                    Box(Modifier.size(1.dp).bringIntoViewRequester(top))
                    Row {
                        // The width is given to a box around it: a selection takes all there is, and pushed the ⋮ out (v0.2.5).
                        Box(Modifier.weight(1f, fill = false)) { androidx.compose.foundation.text.selection.SelectionContainer((if (long) Modifier.onQuickTap { fold() } else Modifier).padding(top = 6.dp)) {
                            Text(if (!long || expanded) body else "$folded …", color = if (e.mine) Color.White else TextHi, fontSize = 15.sp)
                        } }
                        Box(Modifier.size(30.dp).clip(CircleShape).clickable { menu = true }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.MoreVert, "More", tint = if (e.mine) Color(0xFFFFD6D3) else TextLo, modifier = Modifier.size(17.dp))
                            VMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Copy all", color = TextHi) }, onClick = { menu = false; copyText(ctx, e.text) })
                                DropdownMenuItem(text = { Text("Delete (this device)", color = Red) }, onClick = { menu = false; Thread { Core.deleteText(p, e) }.start() })
                            }
                        }
                    }
                    if (long) Text(if (expanded) "Show less" else if (hidden > 0) "Show $hidden more line${if (hidden == 1) "" else "s"}" else "Show more", color = if (e.mine) Color.White else Yellow, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().clickable { fold() }.padding(top = 6.dp))
                    Text(timeFmt.format(Date(e.time)) + if (e.pending) "  ·  waiting to send" else "", color = if (e.mine) Color(0xFFFFD6D3) else TextLo, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        is InfoEvent -> Text(e.text, color = TextLo, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().copyOnLongPress(e.text).padding(4.dp))
        is ResultEvent -> ResultEventCard(e, p)
        is SetupEvent -> Column(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(12.dp)
        ) {
            tick.hashCode()     // redraw with the clock
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (e.popup) "${e.title}: waiting for you to join" else e.text, color = TextHi, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (!e.popup) Text("${(e.leftMs + 999) / 1000} s", color = Yellow, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
                if (!e.skipped) SmallAction(e.button, Icons.Filled.Close) { Thread { RouteAsk.skip(e) }.start() }
            }
            if (!e.popup) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (1f - e.leftMs.toFloat() / e.limitMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Yellow, trackColor = Line
                )
            }
        }
        is RouteAskEvent -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF221D0A))
                .border(1.dp, Yellow, RoundedCornerShape(16.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(e.text, color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            for (o in e.options) Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (o.star) Color(0xFF3A3110) else Surface2)
                    .then(if (o.enabled) Modifier.clickable { RouteAsk.answer(e, o.key) } else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text((if (o.star) "⭐ " else "") + o.label, color = if (o.enabled) TextHi else TextLo, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (o.detail.isNotEmpty()) Text(o.detail, color = TextLo, fontSize = 12.sp)
            }
        }
        is ResumeEvent -> {
            Core.tick.collectAsState().value
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF221D0A))
                    .border(1.dp, Yellow, RoundedCornerShape(16.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(e.text, color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("Continue", Icons.Filled.PlayArrow) { Thread {
                        try { Resume.answer(p, e, true) } catch (x: Throwable) {
                            Dbg.log("resume", android.util.Log.getStackTraceString(x).take(3000))
                            p.add(InfoEvent("Couldn't continue: ${x.message ?: x.javaClass.simpleName}"))
                        }
                    }.start() }
                    SmallAction("Discard", Icons.Filled.Close) { Thread { Resume.answer(p, e, false) }.start() }
                }
            }
        }
        is TransferEvent -> TransferCard(e, p)
    }
}

/** Reads the global tick itself, so the card redraws live while a transfer runs. */
@Composable
fun TransferCard(e: TransferEvent, p: Peer) {
    val t = Core.tick.collectAsState().value
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    // Check the saved files now and then: a record stays, even if the files were moved.
    val gone = remember(e.finished, t / 5000) {
        try { val ps = e.paths; e.finished && e.ok && ps.isNotEmpty() && Platform.exists(ps[0]).not() && !java.io.File(e.folder).exists() } catch (_: Throwable) { false }
    }
    fun say(m: String?) { e.note = m ?: ""; if (m != null) Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show() }
    val target = if (e.files == 1 || e.folder.isEmpty()) e.paths.firstOrNull() else null
    val shown = e.shown()
    val pct = if (e.total > 0) (shown.toFloat() / e.total).coerceIn(0f, 1f) else if (e.finished) 1f else 0f
    val speed = e.liveMbps()       // the last ~5 s while it runs, the average once it's done
    val moving = e.moving.isNotEmpty() && !e.finished
    var showNames by remember { mutableStateOf(false) }
    // A file wears the colour of the way it goes, and changes it when it moves (v0.2.5.3).
    val way = if (e.route.isEmpty()) Yellow else routeCol(e.shownRoute)
    val waiting = !e.finished && e.startMs == 0L && (e.status.startsWith("Waiting for") || e.status.startsWith("Connecting"))

    fun x() {
        when {
            !e.finished && e.startMs > 0 -> confirm = true                 // running: ask first
            !e.finished -> { Thread { Sender.userCancel(p, e) }.start(); Core.remove(p, e) }  // waiting or queued
            else -> { if (!e.ok) Resume.discard(e.xfer); Core.remove(p, e) } // finished: only the card goes
        }
    }
    // Delete from ⋮ (v0.2.0): a file Velox received may also be deleted from the phone; anything else leaves the chat.
    var askFiles by remember { mutableStateOf(false) }
    fun del() { if (e.finished && e.ok && !e.mine && e.paths.isNotEmpty() && !gone) askFiles = true else x() }
    if (askFiles) AlertDialog(
        onDismissRequest = { askFiles = false },
        containerColor = Surface1,
        title = { Text("Delete ${e.title}?", color = TextHi) },
        text = { Text("Remove it from this chat only, or also delete the ${if (e.files == 1) "file" else "${e.files} files"} Velox received (from this phone).", color = TextLo) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { askFiles = false; Core.remove(p, e) }) { Text("Remove from chat", color = TextHi) }
                TextButton(onClick = {
                    askFiles = false
                    val ps = e.paths; val folder = e.folder
                    Thread {
                        var n = 0; for (f in ps) if (Platform.delete(f)) n++
                        if (folder.isNotEmpty()) try { java.io.File(folder).walkBottomUp().forEach { if (it.isDirectory && (it.listFiles()?.isEmpty() == true)) it.delete() } } catch (_: Exception) {}
                        Dbg.log("files", "deleted $n of ${ps.size} received files (${e.title})")
                    }.start()
                    Core.remove(p, e)
                }) { Text("Also delete the files", color = Red) }
                TextButton(onClick = { askFiles = false }) { Text("Cancel", color = Yellow) }
            }
        }
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        containerColor = Surface1,
        title = { Text(if (e.mine) "Stop sending?" else "Stop receiving?", color = TextHi) },
        text = { Text("${e.title}\n${Platform.size(shown)} of ${Platform.size(e.total)} done. The half-received file is deleted.", color = TextLo) },
        confirmButton = { TextButton(onClick = { confirm = false; Thread { Sender.userCancel(p, e) }.start(); Core.remove(p, e) }) { Text("Stop", color = Red) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep going", color = Yellow) } }
    )

    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (e.mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.width(300.dp).acrylic(RoundedCornerShape(18.dp)).padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(e.title, color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                ItemMenu({ listOf(e.title, "${e.files} file${if (e.files == 1) "" else "s"} · ${Platform.size(e.total)} · ${e.status}", e.detail,
                    if (e.route.isNotEmpty()) "via ${e.via}" else "", e.names.take(50).joinToString("\n"), e.paths.take(50).joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n") }, { del() })
                Box(Modifier.size(28.dp).clip(CircleShape).clickable { x() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Remove", tint = TextLo, modifier = Modifier.size(18.dp))
                }
            }
            Text("${e.files} file${if (e.files == 1) "" else "s"} · ${Platform.size(e.total)} · ${if (moving) "Moving" else e.status}", color = TextLo, fontSize = 12.sp)
            if (e.files > 1 && e.names.isNotEmpty()) {
                Text(if (showNames) "Hide the files" else "Show the files", color = Yellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { showNames = !showNames }.padding(vertical = 2.dp))
                if (showNames) {
                    for (n in e.names.take(30)) Text("•  " + n.substringAfterLast('/'), color = TextHi, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (e.files > 30) Text("and ${e.files - minOf(30, e.names.size)} more", color = TextLo, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { pct }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (e.finished && !e.ok) Red else way, trackColor = Line
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (e.finished && e.ok && e.startMs > 0 && e.activeMs() < 1000) "100% · instant" else buildString {
                    append("${(pct * 100).toInt()}%")
                    if (moving) append(" · Moving to ${e.moving}… (about 10 s)")
                    else if (!e.finished && e.paused) append(" · Paused at ${Platform.size(shown)}")
                    else if (e.startMs > 0) append(" · ${SpeedState.mb(speed)}")
                    if (e.finished && e.startMs > 0) append(" · ${SpeedState.dur(e.activeMs())}")
                },
                color = way, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
            )
            if (waiting && e.mine && BtHint.off() && p.control == null) SmallAction("Turn on Bluetooth", Icons.Filled.Bluetooth) { BtHint.go(ctx) }
            if (!e.finished && !e.paused && e.startMs > 0 && speed > 0) {
                val left = (e.total - shown).coerceAtLeast(0)
                val eta = left * 8.0 / (speed * 1_000_000)
                Text("${Platform.size(left)} left · ~${SpeedState.dur((eta * 1000).toLong())}", color = TextLo, fontSize = 12.sp)
            }
            if (e.detail.isNotEmpty() && !moving) Text(e.detail, color = TextLo, fontSize = 12.sp)
            if (e.route.isNotEmpty()) Text("via ${e.via}", color = TextLo, fontSize = 12.sp)
            // One line about the link it moves to (v0.2.3), with one button while it still means something.
            if (e.moveNote.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(e.moveNote, color = TextHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                val act = if (e.finished && e.moveAct != "test") "" else e.moveAct
                val word = when { act == "skip" -> "Skip"; act == "test" -> "Test"; act == "back" -> "Back to router"; act.startsWith("now:") -> "Try now"; act.startsWith("again:") -> "Try ${p.nameOf(act.substringAfter(':'))} again"; else -> "" }
                if (word.isNotEmpty() && e.mine) SmallAction(word, if (act == "skip") Icons.Filled.Close else if (act == "back") Icons.Filled.Router else if (act == "test") Icons.Filled.Bolt else Icons.Filled.Refresh) { Thread { try { Mover.act(p, e) } catch (x: Throwable) { Dbg.log("mover", x.toString()) } }.start() }
            }
            // A question about this file: silent, and the file goes on either way (v0.2.4).
            e.offer?.takeIf { !e.finished }?.let { o ->
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(o.text, color = Yellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((k, l) in o.options) SmallAction(l, if (k == "no") Icons.Filled.Close else if (k == "always") Icons.Filled.Check else Icons.Filled.Bolt) { Thread { MidSwitch.tap(p, e, k) }.start() }
                    }
                }
            }
            if (gone) Text("Moved or deleted", color = Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            else if (e.note.isNotEmpty()) Text(e.note, color = Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (e.finished && e.ok && e.paths.isNotEmpty() && !gone) {
                    if (target != null) SmallAction("Open", Icons.Filled.PlayArrow) { say(Platform.open(ctx, target)) }
                    if (!e.paths.first().startsWith("content://") || e.folder.isNotEmpty())
                        SmallAction("Folder", Icons.Filled.Folder) { say(Platform.showFolder(ctx, e.folder.ifEmpty { e.paths.first() })) }
                    SmallAction("Share", Icons.AutoMirrored.Filled.Send) { say(Platform.share(ctx, e.paths)) }
                }
                // Pause / Resume while it runs or is paused; Resume on an interrupted card with something kept.
                val kept = remember(e.finished, t / 3000) { try { e.finished && !e.ok && Resume.canContinue(e.xfer) } catch (_: Throwable) { false } }
                val canResume = kept && !e.cancelled && !e.status.startsWith("Cancel")
                if (moving) {}      // Velox's own short pause: nothing to resume by hand
                else if (!e.finished && (e.startMs > 0 || e.paused)) SmallAction(if (e.paused) "Resume" else "Pause", if (e.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause) {
                    val on = !e.paused; Thread { Sender.userPause(p, e, on) }.start()
                } else if (canResume) SmallAction("Resume", Icons.Filled.PlayArrow) { Thread { Sender.userPause(p, e, false) }.start() }
                if (waiting && e.mine && !e.status.contains("to accept")) SmallAction("Retry", Icons.Filled.Bluetooth) { e.wantRetry = true }
            }
        }
    }
}

@Composable
fun SmallAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(Surface2).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = TextHi, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = TextHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------------------------------------------------------------- speed test
/**
 * The sheet's body (v0.2.0). Fixed at the top: the route choice, Test/Stop and the clock; then one checklist card per
 * route (finished ones fold to one line, the running one shows its steps). At full height the timeline log fills the
 * rest and is the only part that scrolls: it follows the newest step until you scroll up ("↓ Latest" brings it back).
 */
@Composable
fun SpeedBody(act: MainActivity, p: Peer, full: Boolean) {
    val running by SpeedState.running.collectAsState()
    val remote by SpeedState.remote.collectAsState()
    val result by SpeedState.result.collectAsState()
    val tk by Core.tick.collectAsState()
    val testWith = SpeedState.testingWith().also { tk.hashCode(); running.hashCode(); remote.hashCode() }   // v0.2.1: read live, not cached
    val mine = testWith == p.id
    val other = testWith != null && !mine
    val here = running && mine
    val there = !running && remote == p.id && mine
    val queued by SpeedState.queued.collectAsState()
    var route by remember { mutableStateOf("all") }
    var more by remember { mutableStateOf(false) }
    val pc = p.plat == "windows"
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in listOf("all", "current") + Rows.ORDER.flatMap { if (it != Wfd.KEY) listOf(it) else if (Wfd.with(p)) listOf("wfd:them", "wfd:us") else emptyList() }) {
                    val off = r == "direct" && !pc && android.os.Build.VERSION.SDK_INT < 29
                    val sel = route == r
                    Text(if (r.startsWith("wfd:")) "Wi-Fi Direct · ${if (r == "wfd:us") Core.myName else p.name} hosts" else if (r == "current" && pc && p.activeRoute != null) "Current link (${if (p.activeRoute == Wfd.KEY) Wfd.label(p) else p.nameOf(p.activeRoute!!)})" else if (r in Rows.ORDER) p.nameOf(r) else routeName(r), color = if (sel) Color(0xFF17140A) else if (off) TextLo else TextHi, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) Yellow else Color(0x14FF6A3D))
                            .border(1.dp, if (sel) Yellow else Line, RoundedCornerShape(50))
                            .then(if (off || here || there) Modifier else Modifier.clickable { route = r }).padding(horizontal = 13.dp, vertical = 8.dp))
                }
            }
            val hint = when (route) {
                "current" -> "Whatever connects you now, about 20 s, nothing set up"
                "wfd:us", "wfd:them" -> "Opens it with this host, measures it, and leaves it open"
                "direct" -> if (pc) "It stays open: the PC is offline until you pick another route" else "Both phones keep their Wi-Fi"
                "hotspot" -> if (!pc) "One phone opens a private Velox hotspot" else ""
                else -> if (!here && !there) "Tests every route. Takes about 4 minutes." else ""
            }
            if (SpeedState.tooOld(p)) Text("Update Velox on the other device first (${p.name} has ${p.version}).", color = Yellow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            else if (hint.isNotEmpty()) Text(hint, color = TextLo, fontSize = 11.5.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (here) BigButton("Stop", Red, Modifier.weight(1f).height(50.dp)) { Thread { SpeedState.stop(p) }.start() }
                else if (there) BigButton("Stop the test on ${p.name}", Red, Modifier.weight(1f).height(50.dp)) { Thread { SpeedState.stopRemote(p) }.start() }
                else if (SpeedState.tooOld(p)) BigButton(if (Logs.newerThan(Proto.VERSION, p.version)) "Send ${p.name} the update" else "Update", Yellow, Modifier.weight(1f).height(50.dp), dark = true) { Thread { Core.askToUpdate(p) }.start() }
                // One thing at a time (v0.2.5.4): it can always be asked for, and waits for its turn.
                else if (queued?.first == p.id) BigButton("Cancel", Red, Modifier.weight(1f).height(50.dp)) { SpeedState.stop(p) }
                else BigButton("Test", Yellow, Modifier.weight(1f).height(50.dp), dark = true, enabled = !(pc && other) && queued == null) { if (route.startsWith("wfd:")) { val us = route == "wfd:us"; Thread { Wfd.want(p, us); SpeedState.startTest(p, Wfd.KEY) }.start() } else SpeedState.startTest(p, route) }
                Box {
                    RoundButton(Icons.Filled.MoreVert, "More") { more = true }
                    VMenu(more, { more = false }) { LogItems(p) { more = false } }
                }
            }
            queued?.takeIf { it.first == p.id }?.let { q -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Yellow, strokeWidth = 2.dp, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(8.dp))
                Text(q.second.ifEmpty { "Asking ${p.name}…" }, color = Cream, fontSize = 13.sp)
            } }
            // The copy that runs now (v0.2.5.5): 0 to 100 % over its 20 seconds, like copying a file. Setting up and joining stay in words, below.
            val copy by Copy.bar.collectAsState()
            val cb = remember(copy, tk) { Copy.barOf(copy, p.id) }
            if ((here || there) && cb != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(cb.way, color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(if (cb.mbps > 0) SpeedState.whole(cb.mbps) else "…", color = Yellow, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                val at by androidx.compose.animation.core.animateFloatAsState(cb.part, androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.LinearEasing), label = "copy")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { at }, modifier = Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)), color = Yellow, trackColor = Line)
                    Text("${(at * 100).toInt()} %", color = TextHi, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.width(44.dp))
                }
                Text((if (there) "Running on ${p.name}" else "Running") + SpeedState.leftText().let { if (it.isEmpty()) "" else " · whole test: $it" }, color = TextLo, fontSize = 12.sp)
            } else if (here || there) {
                val secs = if (here) ((tk - SpeedState.startedAt) / 1000).coerceIn(0, 9999) else -1L
                Text((if (there) "Running on ${p.name}" else "Running") + SpeedState.leftText().let { if (it.isEmpty()) "" else " · $it" } + if (secs >= 0) " · ${SpeedState.dur(secs * 1000)}" else "",
                    color = TextLo, fontSize = 12.sp)
            }
            ManualJoinBanner(); Leftover(p); NotHome(p)
        }
        // The route cards: fixed at full height (only the log scrolls); scrollable when the sheet is half open.
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).then(if (full) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RouteChecklist(p, mine)
            result?.let { if (it.optString("peer") == p.name) ResultCard(it) }
        }
        if (full) TimelineLog(p, Modifier.weight(1f))
    }
}

/** One route in the checklist: its state, its best host, its numbers each way (named), and its steps while running. */
private data class CheckRow(val route: String, val state: String, val host: String, val up: Double, val down: Double, val why: String, val lines: List<String>, val cost: String = "", val key: String = "")

@Composable
fun RouteChecklist(p: Peer, mine: Boolean) {
    val lt by LiveTest.tick.collectAsState()
    val tables by SpeedState.tables.collectAsState()
    val race by SpeedState.race.collectAsState()
    val fm by FastMetric.changed.collectAsState()
    val pc = p.plat == "windows"
    val ours = LiveTest.peerId == p.id
    val live = LiveTest.active && ours && mine
    // Who measured decides what "up" means; the rows always say this phone → the other first (v0.2.3).
    val measuredThere = pc || (ours && LiveTest.remoteMeasured)
    val rows = remember(lt, tables, race, fm, live, p.id, measuredThere) {
        val justRan = ours && !LiveTest.active && LiveTest.legs.values.any { it.state != "next" } && now() - LiveTest.endedAt < 30 * 60_000L
        val t = SpeedState.table(p)
        val byRoute = (0 until t.length()).map { t.getJSONObject(it) }.associateBy { it.optString("route") }
        synchronized(LiveTest.legs) {
            Rows.ORDER.flatMap { r ->
                val leg = LiveTest.legs[r]
                if ((live || justRan) && leg != null) {
                    if (justRan && leg.state == "next") return@flatMap emptyList()
                    // Every host is a row of its own (v0.2.5.3); the one being measured comes after those that are done.
                    val done = leg.hosts.map { h -> CheckRow(r, if (h.ok) "done" else "failed", h.host, if (measuredThere) h.down else h.up, if (measuredThere) h.up else h.down, h.why, emptyList()) }
                    if (done.isNotEmpty() && leg.state != "running") return@flatMap done
                    return@flatMap done + CheckRow(r, leg.state, leg.host, if (measuredThere) leg.down else leg.up, if (measuredThere) leg.up else leg.down, leg.why, leg.lines.toList())
                }
                val o = byRoute[r] ?: return@flatMap emptyList()
                var up = o.optDouble("phoneToPc", o.optDouble("out", 0.0)) / 8; var down = o.optDouble("pcToPhone", o.optDouble("in", 0.0)) / 8
                if (up <= 0 && down <= 0) { up = o.optDouble("mbps", 0.0) / 8; down = -1.0 }
                listOf(CheckRow(r, if (o.optBoolean("ok")) "done" else "failed", "", up, down, if (o.optBoolean("ok")) "" else "didn't work last time", emptyList()))
            }
        }
    }
    if (rows.isEmpty()) { Text("No test with this device yet." + if (SpeedState.tooOld(p)) "" else " Press Test.", color = TextLo, fontSize = 13.sp); return }
    val (a, b) = Core.myName to p.name
    // After a test: exactly what its card says, FASTEST and AUTO'S PICK once each. Before: the saved speeds, by route.
    val evs by p.events.collectAsState()
    val card = remember(evs, live) { if (live) null else evs.asReversed().firstNotNullOfOrNull { (it as? ResultEvent)?.data } }
    val res = remember(card, rows) {
        val a = org.json.JSONArray()
        val fresh = rows.any { it.host.isNotEmpty() } && card != null
        if (fresh) card!!.optJSONArray("routes")?.let { l -> for (i in 0 until l.length()) a.put(l.getJSONObject(i)) }
        else for (r in rows) if (r.state == "done" && (r.up > 0 || r.down > 0)) a.put(org.json.JSONObject().put("route", r.route).put("ok", true).put("out", r.up * 8).put("in", (if (r.down < 0) r.up else r.down) * 8))
        val l = Rows.of(p, a); val v = Auto.verdict(p, a); val host = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("route") == v.winner }?.optString("host") ?: ""
        val bad = card?.optString("unclean").orEmpty().isNotEmpty()       // not kept: Auto doesn't know them
        Triple(l, Rows.fastest(l), Rows.pick(l, v.winner, host).takeIf { !bad && l.count { x -> x.ok } > 1 }) to (if (bad) "Not measured cleanly, so Auto keeps what it knew before." else v.line)
    }
    val (links, top, pick) = res.first
    if (!live && res.second.isNotEmpty()) Text(res.second, color = Cream, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    fun link(r: CheckRow) = links.firstOrNull { it.route == r.route && (r.host.isEmpty() || it.host == r.host) }
    // One bubble per route, its hosts as sections in it (v0.2.5.4).
    for ((r, hs) in rows.groupBy { it.route }) {
        val col = routeCol(p.shown(r)); val next = hs.all { it.state == "next" }; val run = live && hs.any { it.state == "running" }
        RouteBox(p.shown(r), routeTitle(p, r), dim = next, state = {
            if (run) { Text("measuring…", color = col, fontSize = 12.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp)); Mark("running", 15.dp) } else if (next) Text("next", color = TextLo, fontSize = 12.sp)
        }) {
            for (row in hs) {
                val lk = if (live) null else link(row); val on = live && row.state == "running"
                if (row.state == "done" && (row.up > 0 || row.down > 0)) HostLines(row.host, listOfNotNull(if (lk != null && lk === top) "FASTEST" else null, if (lk != null && lk === pick) "AUTO'S PICK" else null),
                    if (row.down < 0) 0.0 else row.up, if (row.down < 0) 0.0 else row.down, a, b, col,
                    if (row.down < 0) "about ${SpeedState.short(row.up)} MB/s (an older test, one number only)" else lk?.cost ?: "", lk?.let { oddWords(it, a, b) } ?: emptyList())
                if (row.state == "failed") HostLines(row.host, emptyList(), 0.0, 0.0, a, b, col, "", why = row.why)
                // The running route's steps, as a small checklist (the newest one spinning).
                if (on && row.lines.isNotEmpty()) Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.lines.forEachIndexed { i, l ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Mark(if (i == row.lines.size - 1) "running" else if (failedLine(l)) "failed" else "done", 13.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(LiveTest.under(l), color = if (failedLine(l)) Color(0xFFFF8F80) else routeTextCol(r), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** The full log as a timeline (time, a dot in the route's colour, the step). Follows the newest line until you scroll up. */
@Composable
fun TimelineLog(p: Peer, modifier: Modifier) {
    val st by SpeedState.stamped.collectAsState()
    val allItems = remember(st, p.id) { if (SpeedState.linesFor == p.id) st.mapNotNull { (t, l) -> LiveTest.clean(l)?.let { t to it } } else emptyList() }
    // v0.2.1: this test only (from its divider on); earlier lines fold into "Show previous logs". Copy follows what's shown.
    var showOld by remember(p.id) { mutableStateOf(false) }
    val cut = remember(allItems) { allItems.indexOfLast { it.second.contains("${Logs.DIVIDER} Test ") }.coerceAtLeast(0) }
    LaunchedEffect(cut) { showOld = false }
    val logItems = if (showOld) allItems else allItems.drop(cut)
    val logRoutes = remember(logItems) { LiveTest.routesOf(logItems.map { it.second }) }
    val state = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val atEnd by remember { derivedStateOf { val li = state.layoutInfo; li.totalItemsCount == 0 || (li.visibleItemsInfo.lastOrNull()?.index ?: 0) >= li.totalItemsCount - 1 } }
    LaunchedEffect(state.isScrollInProgress, atEnd) { if (state.isScrollInProgress) follow = atEnd else if (atEnd) follow = true }
    LaunchedEffect(logItems.size, follow) { if (follow && logItems.isNotEmpty()) state.scrollToItem(logItems.size - 1 + if (cut > 0 && !showOld) 1 else 0) }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Full log", color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (logItems.isNotEmpty()) Icon(Icons.Filled.ContentCopy, "Copy the log", tint = TextLo, modifier = Modifier.size(18.dp).clickable {
                val cm = ctxOf().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Velox test log", logItems.joinToString("\n") { fmt.format(Date(it.first)) + "  " + it.second }))
                if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(ctxOf(), "Copied", Toast.LENGTH_SHORT).show()
            })
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.weight(1f).fillMaxWidth().acrylic(RoundedCornerShape(14.dp), dim = true)) {
            if (logItems.isEmpty()) Text("The log of the next test shows here.", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
            LazyColumn(state = state, contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (cut > 0 && !showOld) item {
                    Text("Show previous logs ($cut lines)", color = Yellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showOld = true }.padding(vertical = 4.dp))
                }
                items(logItems.size) { i ->
                    val (t, l) = logItems[i]
                    val r = logRoutes.getOrElse(i) { "" }
                    val c = when {
                        failedLine(l) -> Color(0xFFFF8F80)
                        l.contains("Fastest") || l.startsWith("Best:") -> Yellow
                        l.contains("━") -> TextLo
                        else -> routeTextCol(r).let { if (it == TextLo) Color(0xFFC9C4BC) else it }
                    }
                    Row(Modifier.copyOnLongPress(l), verticalAlignment = Alignment.Top) {
                        Text(fmt.format(Date(t)), color = Color(0xFF8E8A93), fontSize = 11.sp)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.padding(top = 5.dp).size(6.dp).clip(CircleShape).background(if (r.isEmpty()) Color(0x80FFC2A8) else routeCol(r)))
                        Spacer(Modifier.width(8.dp))
                        Text(l, color = c, fontSize = 12.sp)
                    }
                }
            }
            if (!follow && logItems.isNotEmpty()) Row(
                Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(50)).background(Yellow)
                    .clickable { follow = true }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.ArrowDownward, null, tint = Color(0xFF17140A), modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Latest", color = Color(0xFF17140A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

fun routeName(r: String) = when (r) { "all" -> "All routes"; "current" -> "Current link"; "router" -> "Router"; "hotspot" -> "Hotspot"; "direct", Wfd.KEY -> "Wi-Fi Direct"; else -> r }

@Composable
fun VCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), content = content
    )
}

@Composable
fun BigButton(label: String, color: Color, modifier: Modifier, dark: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.height(52.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = color, contentColor = if (dark) Color(0xFF17140A) else Color.White,
            // Greyed out but still readable while a test runs.
            disabledContainerColor = color.copy(alpha = 0.35f),
            disabledContentColor = (if (dark) Color(0xFF17140A) else Color.White).copy(alpha = 0.75f)
        )
    ) { Text(label, fontWeight = FontWeight.Bold) }
}

@Composable
fun ResultCard(r: JSONObject) {
    VCard {
        Text("Results · via ${Proto.routeLabel(r.optString("route", "router"))}", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        val rtt = r.optDouble("rttMs", -1.0)
        if (rtt >= 0) Text("Latency: %.1f ms".format(rtt), color = TextLo, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text("Streams", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${Core.myName} → ${r.optString("peer")}", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("${r.optString("peer")} → ${Core.myName}", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f))
        }
        val up = r.optJSONObject("up"); val down = r.optJSONObject("down")
        for (s in listOf("1", "2", "4", "8")) {
            if (up?.has(s) != true && down?.has(s) != true) continue
            Row(Modifier.fillMaxWidth()) {
                Text(s, color = TextHi, modifier = Modifier.weight(1f))
                Text(if (up?.has(s) == true) SpeedState.mb(up.optDouble(s)) else "…", color = Yellow, modifier = Modifier.weight(1f))
                Text(if (down?.has(s) == true) SpeedState.mb(down.optDouble(s)) else "…", color = Yellow, modifier = Modifier.weight(1f))
            }
        }
        if (r.has("diskWrite")) Text(
            "This phone's storage: write %.0f MB/s · read %.0f MB/s".format(r.optDouble("diskWrite"), r.optDouble("diskRead")),
            color = TextLo, fontSize = 13.sp
        )
        r.optJSONObject("myLink")?.let { LinkLine("This phone", it) }
        r.optJSONObject("peerLink")?.let { LinkLine("Other side", it) }
        if (r.has("verdict")) Text(r.optString("verdict"), color = TextHi, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun LinkLine(who: String, l: JSONObject) {
    if (l.length() == 0) { Text("$who: not on Wi-Fi (wired or unknown)", color = TextLo, fontSize = 13.sp); return }
    Text(
        "$who: ${l.optString("standard", "Wi-Fi")} · ${l.optString("band")} · ${SpeedState.link(l.optInt("linkMbps"))}",
        color = TextLo, fontSize = 13.sp
    )
}

// ---------------------------------------------------------------- settings
@Composable
fun Prefs(act: MainActivity, onBack: () -> Unit) {
    val prefs = remember { act.getSharedPreferences("velox", 0) }
    var name by remember { mutableStateOf(Core.myName) }
    var autoBuf by remember { mutableStateOf(prefs.getBoolean("lab_auto_buf", false)) }
    var autoRoute by remember { mutableStateOf(prefs.getBoolean("auto_route", true)) }
    val tick by Core.tick.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = TextHi) }
            Text("Settings", color = TextHi, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            VCard {
                Text("Device name", color = TextHi, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = name, onValueChange = { name = it; if (it.isNotBlank()) Core.setName(it.trim()) }, singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextHi, unfocusedTextColor = TextHi, focusedBorderColor = Yellow, unfocusedBorderColor = Line)
                )
            }
            VCard {
                Text("Receive folder", color = TextHi, fontWeight = FontWeight.SemiBold)
                Text(remember(tick / 2000) { Platform.receiveRoot().absolutePath }, color = TextLo, fontSize = 13.sp)
                val all = remember(tick / 2000) { Platform.hasAllFiles() }
                if (!all) {
                    Text("Allow all-files access to save into Download/Velox and keep original dates reliably.", color = Yellow, fontSize = 13.sp)
                    BigButton("Allow all-files access", Red, Modifier.fillMaxWidth()) { act.openAllFilesAccess() }
                } else Text("All-files access: on", color = Green, fontSize = 13.sp)
            }
            VCard {
                Text("Background", color = TextHi, fontWeight = FontWeight.SemiBold)
                val free = remember(tick / 2000) { act.batteryFree() }
                if (!free) BigButton("Stop battery saver from pausing Velox", Surface2, Modifier.fillMaxWidth()) { act.openBattery() }
                else Text("Battery optimization: off for Velox", color = Green, fontSize = 13.sp)
                val over = remember(tick / 2000) { act.overlayOk() }
                if (!over) BigButton("Allow the Wi-Fi pop-up over other apps", Surface2, Modifier.fillMaxWidth()) { act.openOverlay() }
                else Text("Wi-Fi pop-up over other apps: allowed", color = Green, fontSize = 13.sp)
            }
            VCard {
                Text("Automatic route switch", color = TextHi, fontWeight = FontWeight.SemiBold)
                Text("Velox takes the fastest way it knows for each file, and asks first when a device would lose its internet. A fast link closes when you leave the chat.", color = TextLo, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("On", autoRoute) { autoRoute = true; prefs.edit().putBoolean("auto_route", true).apply() }
                    Pill("Off", !autoRoute) { autoRoute = false; prefs.edit().putBoolean("auto_route", false).apply() }
                }
            }
            VCard {
                var gv by remember { mutableStateOf(prefs.getBoolean("governor", true)) }
                Text("New rules between two phones (being tested)", color = TextHi, fontWeight = FontWeight.SemiBold)
                Text("On: Auto works out whether Wi-Fi Direct saves at least 15 seconds, tries it, and goes back when it's slower. After 5 minutes without anything both phones are back on Auto. Off on one of the two brings the rules of before back for both. Counts from the next start of Velox.", color = TextLo, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("On", gv) { gv = true; prefs.edit().putBoolean("governor", true).apply() }
                    Pill("Off", !gv) { gv = false; prefs.edit().putBoolean("governor", false).apply() }
                }
            }
            if (Wfd.can) VCard {
                var wfd by remember { mutableStateOf(Wfd.on) }
                Text("Wi-Fi Direct with a PC (being tested)", color = TextHi, fontWeight = FontWeight.SemiBold)
                Text("On: it's the second route in a whole speed test with a PC, and you can pick it by hand. Auto doesn't use it yet. Off on one of two devices is enough to switch it off between them.", color = TextLo, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pill("On", wfd) { wfd = true; Wfd.on = true }; Pill("Off", !wfd) { wfd = false; Wfd.on = false } }
            }
            VCard {
                val fmTick by FastMetric.changed.collectAsState()
                Text("Speed tests: the fastest route means", color = TextHi, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    fmTick.hashCode()
                    for ((label, v) in listOf("Most stable" to "stable", "Average" to "avg", "Highest speed" to "max"))
                        Pill(label, FastMetric.mode == v) { FastMetric.set(v) }
                }
                Text("Most stable: the route whose slower direction is best. Average: both directions together. Highest speed: the fastest number, in the direction the files go. Your other device follows this choice.",
                    color = TextLo, fontSize = 12.sp)
            }
            VCard {
                Text("Lab (for testing)", color = TextHi, fontWeight = FontWeight.SemiBold)
                Text("Streams and piece sizes are picked by Velox from its own tests.", color = TextLo, fontSize = 12.sp)
                Text("Socket buffers (applies to new connections)", color = TextLo, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Fixed 4 MB", !autoBuf) { autoBuf = false; Proto.autoBuffers = false; prefs.edit().putBoolean("lab_auto_buf", false).apply() }
                    Pill("System auto", autoBuf) { autoBuf = true; Proto.autoBuffers = true; prefs.edit().putBoolean("lab_auto_buf", true).apply() }
                }
            }
            VCard {
                Text("Share Velox", color = TextHi, fontWeight = FontWeight.SemiBold)
                Text("Give Velox to a phone that doesn't have it: it downloads straight from this phone, no internet.", color = TextLo, fontSize = 13.sp)
                var share by remember { mutableStateOf(false) }
                BigButton("Share Velox", Yellow, Modifier.fillMaxWidth(), dark = true) { share = true }
                if (share) ShareVeloxDialog(act) { share = false }
            }
            VCard {
                Text("Updates", color = TextHi, fontWeight = FontWeight.SemiBold)
                BigButton("Open Velox releases", Surface2, Modifier.fillMaxWidth()) {
                    try { act.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/ashes-remain/Velox/releases"))) } catch (_: Exception) {}
                }
            }
            Text("Velox ${Proto.VERSION} beta · protocol v1", color = TextLo, fontSize = 12.sp)
        }
    }
}

@Composable
fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, color = if (selected) Color(0xFF17140A) else TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (selected) Yellow else Surface2).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

// ---------------------------------------------------------------- first-run setup
@Composable
fun Setup(act: MainActivity, onDone: () -> Unit) {
    val r = act.resumes.intValue
    val nearby = remember(r) { act.nearbyOk() }
    val notif = remember(r) { act.notifOk() }
    val bt = remember(r) { act.btOk() }
    val files = remember(r) { Platform.hasAllFiles() }
    val battery = remember(r) { act.batteryFree() }
    val overlay = remember(r) { act.overlayOk() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = Yellow, modifier = Modifier.size(34.dp))
            Spacer(Modifier.width(8.dp))
            Text("Set up Velox", color = TextHi, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Text("Velox needs these to find devices and move files at full speed. Grant them once and you're done.", color = TextLo, fontSize = 14.sp)
        SetupRow("Nearby devices & location", "Find devices and use Wi-Fi Direct", nearby) { act.requestRuntime() }
        SetupRow("Notifications", "Show progress while sending in the background", notif) { act.requestRuntime() }
        SetupRow("Bluetooth", "Find devices nearby and connect without a shared Wi-Fi", bt) { act.requestRuntime() }
        SetupRow("All-files access", "Save to Download/Velox and keep original dates", files) { act.openAllFilesAccess() }
        SetupRow("No battery limits", "Stop Android pausing transfers", battery) { act.openBattery() }
        SetupRow("Display over other apps", "Show the Wi-Fi pop-up while you're in another app", overlay) { act.openOverlay() }
        Spacer(Modifier.height(4.dp))
        val all = nearby && notif && bt && files && battery && overlay
        if (!all) BigButton("Grant everything", Red, Modifier.fillMaxWidth()) { act.grantEverything() }
        BigButton(if (all) "Start" else "Continue anyway", if (all) Yellow else Surface2, Modifier.fillMaxWidth(), dark = all, onClick = onDone)
        if (!all) Text("Grant everything opens each screen in turn: allow it and come back, the next one opens by itself.", color = TextLo, fontSize = 12.sp)
    }
}

@Composable
fun SetupRow(title: String, sub: String, ok: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(14.dp))
            .clickable(enabled = !ok, onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null, tint = if (ok) Green else TextLo)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(sub, color = TextLo, fontSize = 12.sp)
        }
        if (!ok) Text("Allow", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------- route picked by hand
@Composable
fun RoutePicker(p: Peer) {
    var open by remember { mutableStateOf(false) }
    Core.tick.collectAsState().value
    val mode = p.manualRoute ?: "auto"
    Box(Modifier.padding(end = 6.dp)) {
        Row(
            Modifier.glass(RoundedCornerShape(12.dp))
                .clickable { open = true }.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(if (mode == "auto") (if (Governor.soon(p)) "Auto · link closes in 1 min" else "Auto") else (if (mode == Wfd.KEY) Wfd.label(p) else p.nameOf(mode)) + if (Governor.soon(p)) " · back to Auto in 1 min" else if (Visit.isKept(p)) " · kept" else "", color = Yellow, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Icon(Icons.Filled.ArrowDropDown, null, tint = Yellow, modifier = Modifier.size(18.dp))
        }
        VMenu(open, { open = false }) {
            val pc = p.plat == "windows"
            for (r0 in listOf("auto") + Rows.ORDER.flatMap { if (it != Wfd.KEY) listOf(it) else if (Wfd.with(p) || mode == it) listOf("wfd:them", "wfd:us") else emptyList() }) {
                val host = if (r0 == "wfd:us") Core.myName else p.name; val r = if (!r0.startsWith("wfd:")) r0 else if (mode == Wfd.KEY && Wfd.label(p) == "Wi-Fi Direct · $host hosts") Wfd.KEY else r0
                val why = when {
                    r == "direct" && !pc && android.os.Build.VERSION.SDK_INT < 29 -> "needs Android 10+"
                    else -> ""
                }
                DropdownMenuItem(
                    enabled = why.isEmpty(),
                    text = {
                        Column {
                            Text((if (r == mode) "✓ " else "") + if (r == "auto") "Auto" else if (r0.startsWith("wfd:")) "Wi-Fi Direct · $host hosts" else p.nameOf(r), fontWeight = FontWeight.SemiBold)
                            Text(
                                why.ifEmpty {
                                    when (r) {
                                        "auto" -> "Finds the fastest way for each file"
                                        "router" -> "Always the shared Wi-Fi"
                                        Wfd.KEY, "wfd:us", "wfd:them" -> "Both keep their router and their internet"
                                        "hotspot" -> if (pc) "The PC hotspot; the PC keeps its internet" else "A private Velox hotspot on one phone; the other may drop its Wi-Fi while on it"
                                        else -> if (pc) "The PC goes offline while it's on" else "Both phones keep their Wi-Fi"
                                    }
                                }, fontSize = 11.sp, color = TextLo
                            )
                        }
                    },
                    onClick = { open = false; if (r != mode) Thread { if (r == "auto" && Visit.kept(p) != null) Visit.keep(p, null); if (r.startsWith("wfd:")) { Wfd.want(p, r == "wfd:us"); PhoneSwitch.setManual(p, Wfd.KEY) } else PhoneSwitch.setManual(p, r) }.start() }
                )
            }
            // Only after a pick by hand (v0.2.4): every visit starts on it, instead of on Auto.
            if (mode != "auto") {
                HorizontalDivider(color = Line)
                val on = Visit.isKept(p)
                DropdownMenuItem(
                    text = { Text("Keep for ${p.name}", fontWeight = FontWeight.SemiBold) },
                    trailingIcon = { Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF17140A), checkedTrackColor = Yellow, uncheckedThumbColor = TextLo, uncheckedTrackColor = Surface2, uncheckedBorderColor = Line)) },
                    onClick = { val r = if (on) null else mode; Thread { Visit.keep(p, r) }.start() }
                )
            }
        }
    }
}

// ---------------------------------------------------------------- this phone's QR code
@Composable
fun MyQrDialog(onClose: () -> Unit) {
    val code by QrPair.myCode.collectAsState()
    val status by QrPair.myStatus.collectAsState()
    val bmp = remember(code) {
        code?.let { try { com.journeyapps.barcodescanner.BarcodeEncoder().encodeBitmap(it, com.google.zxing.BarcodeFormat.QR_CODE, 720, 720) } catch (_: Exception) { null } }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = Yellow) } },
        title = { Text("This phone's code", color = TextHi) },
        containerColor = Surface1,
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (bmp != null) Image(bmp.asImageBitmap(), "QR code", Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp))
                else CircularProgressIndicator(color = Yellow)
                Text(status, color = TextLo, fontSize = 13.sp)
            }
        }
    )
}

// ---------------------------------------------------------------- giving Velox to another phone
/**
 * Same Wi-Fi: one QR (the download address). No shared Wi-Fi: this phone opens a small hotspot; first a QR that
 * joins it, then the address. Or Android's share sheet (Quick Share, Bluetooth, any app).
 */
@Composable
fun ShareVeloxDialog(act: MainActivity, onClose: () -> Unit) {
    var step by remember { mutableStateOf(if (ApkShare.wifiIp() != null) "wifi" else "start") }
    var ssid by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var hostIp by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var hotspotOn by remember { mutableStateOf(false) }
    fun esc(x: String) = x.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
    fun startHotspot() {
        step = "starting"; note = "Opening a small hotspot on this phone…"
        Thread {
            PhoneHotspot.host("lohs") { j ->
                if (j.optString("t") == "lohs_ready") {
                    ssid = j.optString("ssid"); pass = j.optString("pass"); hostIp = j.optString("ip"); hotspotOn = true; step = "join"
                } else { note = "The hotspot couldn't start: ${j.optString("reason")}"; step = "failed" }
            }
        }.start()
    }
    LaunchedEffect(Unit) { if (step == "start") startHotspot() }
    DisposableEffect(Unit) { onDispose { if (hotspotOn) Thread { try { PhoneHotspot.stopHosting() } catch (_: Exception) {} }.start() } }
    val payload = when (step) {
        "wifi" -> ApkShare.wifiIp()?.let { ApkShare.url(it) }
        "join" -> "WIFI:T:WPA;S:${esc(ssid)};P:${esc(pass)};;"
        "download" -> ApkShare.url(hostIp.ifEmpty { "192.168.49.1" })
        else -> null
    }
    val bmp = remember(payload) {
        payload?.let { try { com.journeyapps.barcodescanner.BarcodeEncoder().encodeBitmap(it, com.google.zxing.BarcodeFormat.QR_CODE, 720, 720) } catch (_: Exception) { null } }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = Yellow) } },
        dismissButton = { TextButton(onClick = { ApkShare.shareIntent()?.let { try { act.startActivity(it) } catch (_: Exception) {} } }) { Text("Share via…", color = TextHi) } },
        title = { Text("Share Velox ${Proto.VERSION}", color = TextHi) },
        containerColor = Surface1,
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (bmp != null) Image(bmp.asImageBitmap(), "QR code", Modifier.size(240.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp))
                else if (step == "starting") CircularProgressIndicator(color = Yellow)
                Text(when (step) {
                    "wifi" -> "Scan with the other phone's camera (it must be on the same Wi-Fi). Then open the file and allow installing from this source."
                    "join" -> "Step 1 of 2: scan to join this phone's hotspot ($ssid). Then tap Next."
                    "download" -> "Step 2 of 2: scan to download Velox. Then open the file and allow installing from this source."
                    else -> note
                }, color = TextLo, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (step) {
                        "wifi" -> SmallAction("No shared Wi-Fi?", Icons.Filled.Wifi) { startHotspot() }
                        "join" -> SmallAction("Next: download", Icons.Filled.PlayArrow) { step = "download" }
                        "download" -> SmallAction("Back", Icons.AutoMirrored.Filled.ArrowBack) { step = "join" }
                        "failed" -> SmallAction("Try again", Icons.Filled.Refresh) { startHotspot() }
                    }
                }
            }
        }
    )
}

// ---------------------------------------------------------------- joining a network by hand
/**
 * The join message (v0.2.3, owner's design): the whole screen, one thing to do. The network's name, its password, one
 * yellow button that copies the password and opens the phone's normal Wi-Fi settings, and Cancel. Tapping beside it
 * does nothing; Back is Cancel. It closes by itself once the phone is on the network. No countdown.
 */
@Composable
fun JoinMessage(ssid: String, pass: String, soft: Boolean) {
    val note by Routes.joinNote.collectAsState()
    val test by SpeedState.running.collectAsState()
    val inTest = test || SpeedState.helping != null
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(24.dp)
    fun cancel() { kotlin.concurrent.thread(isDaemon = true) { Routes.skipJoin() } }
    fun copy() {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("password", pass))
    }
    BackHandler { cancel() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (soft) 0.62f else 0.95f))
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .systemBarsPadding().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().emberGlow(0.8f, 24.dp).glass(shape).border(1.5.dp, EmberEdge.copy(alpha = 0.7f), shape)
                .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Connect to this hotspot", color = TextHi, fontSize = 16.sp)
            Text(ssid, color = Yellow, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 31.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text("Password", color = TextLo, fontSize = 13.sp)
            Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable { copy(); Toast.makeText(ctx, "Password copied", Toast.LENGTH_SHORT).show() }.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                // A typeface where 0 and O, 1 and l can't be mixed up.
                Text(pass, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 25.sp, letterSpacing = 1.5.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(12.dp))
                Icon(Icons.Filled.ContentCopy, "Copy the password", tint = Yellow, modifier = Modifier.size(22.dp))
            }
            if (note.isNotEmpty()) Text(note, color = Orange, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(14.dp))
            BigButton("Copy password and open Wi-Fi", Yellow, Modifier.fillMaxWidth().height(54.dp), dark = true) { copy(); Routes.byHand(); Routes.openWifi(ctx, byYou = true) }
            Text("Saved already? Just tap it in the list.", color = Cream.copy(alpha = 0.8f), fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            BigButton(if (inTest) "Skip hotspot" else "Cancel", Surface2, Modifier.fillMaxWidth().height(48.dp)) { cancel() }
        }
    }
}

/** The other device's user has to join this phone's network: the same message here, so whoever looks at this one knows (v0.2.5). */
@Composable
fun JoinThere(who: String, ssid: String, soft: Boolean) {
    val test by SpeedState.running.collectAsState()
    val inTest = test || SpeedState.testingWith() != null
    val shape = RoundedCornerShape(24.dp); val pass = Routes.nets[ssid] ?: ""
    fun cancel() { kotlin.concurrent.thread(isDaemon = true) { Routes.skipJoin() } }
    BackHandler { cancel() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (soft) 0.62f else 0.95f))
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .systemBarsPadding().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().emberGlow(0.8f, 24.dp).glass(shape).border(1.5.dp, EmberEdge.copy(alpha = 0.7f), shape)
                .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("On $who, connect to this hotspot", color = TextHi, fontSize = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(ssid, color = Yellow, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 31.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (pass.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Password", color = TextLo, fontSize = 13.sp)
                Text(pass, color = TextHi, fontWeight = FontWeight.Bold, fontSize = 25.sp, letterSpacing = 1.5.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.padding(vertical = 6.dp))
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Yellow, strokeWidth = 2.dp, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(9.dp))
                Text("Waiting for $who. This closes by itself.", color = Cream.copy(alpha = 0.8f), fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            BigButton(if (inTest) "Skip hotspot" else "Cancel", Surface2, Modifier.fillMaxWidth().height(48.dp)) { cancel() }
        }
    }
}

/** This phone is still on a network of Velox's: the way back. */
@Composable
fun ManualJoinBanner() {
    val tk by Core.tick.collectAsState()
    val still = remember(tk / 3000) { try { Routes.stillOn() } catch (_: Exception) { null } }
    if (still != null) {
        val ctx = LocalContext.current; val sh = RoundedCornerShape(16.dp)
        Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().glass(sh).border(1.dp, Yellow.copy(alpha = 0.5f), sh).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("You're still on ${still.first}." + if (still.second.isNotEmpty()) " Back to ${still.second}?" else "", color = Cream, fontSize = 13.sp, modifier = Modifier.weight(1f))
            SmallAction("Open Wi-Fi", Icons.Filled.Wifi) { Routes.openWifi(ctx, byYou = true) }
        }
    }
}

/** Not on its router: on none, or on another one that Android picked (v0.2.5.2). */
@Composable
private fun notHomeText(n: String): String {
    val on = com.ashesremain.velox.net.Home.elsewhere.collectAsState().value
    val back = if (n.isEmpty()) "your own network in the list" else n
    return if (on != null) "This phone went to ${on.ifEmpty { "another Wi-Fi" }}. Tap $back to get back" else if (n.isEmpty()) "Not back on your Wi-Fi yet. Tap it in the list to get back" else "Not back on Wi-Fi yet. Tap $n to get back"
}

/** Something of Velox's is still open and Velox can't close it (v0.2.5.4): said on the phone it's about, with one button. */
@Composable
fun Leftover(p: Peer?) {
    val s = com.ashesremain.velox.net.Clean.stuck.collectAsState().value ?: return
    val sh = RoundedCornerShape(16.dp); val ctx = LocalContext.current
    Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().glass(sh).border(1.dp, Yellow.copy(alpha = 0.5f), sh).padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp)) {
        Text(s.text, color = Cream, fontSize = 13.sp)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallAction(s.button, Icons.Filled.Wifi) { com.ashesremain.velox.net.Clean.openPage(ctx) }
            SmallAction("Not now", Icons.Filled.Close) { com.ashesremain.velox.net.Clean.stuck.value = null }
        }
    }
}

/** The way home didn't work by itself: here, or on the other phone (v0.2.5: in the chat and over the speed test too). */
@Composable
fun NotHome(p: Peer?) {
    val here by com.ashesremain.velox.net.Home.stuck.collectAsState()
    Core.tick.collectAsState().value
    val sh = RoundedCornerShape(16.dp); val ctx = LocalContext.current
    val m = Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().glass(sh).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
    val n = here
    if (n != null) Row(m, verticalAlignment = Alignment.CenterVertically) {
        Text(notHomeText(n), color = Cream, fontSize = 13.sp, modifier = Modifier.weight(1f))
        SmallAction("Open Wi-Fi", Icons.Filled.Wifi) { Routes.openWifi(ctx, byYou = true) }
    } else if (p != null && p.notHome) Row(m, verticalAlignment = Alignment.CenterVertically) {
        Text("${p.name} isn't back on its Wi-Fi yet. Tap its network there; a file goes over Wi-Fi Direct meanwhile", color = Cream, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(vertical = 4.dp))
    }
}

/** A sheet with lines, like Notepad's. */
@Composable
fun Notepad(size: Dp = 18.dp, tint: Color = Yellow) = Canvas(Modifier.size(size)) {
    val w = this.size.width; val h = this.size.height; val s = Stroke(width = w * 0.09f)
    drawRoundRect(tint, topLeft = Offset(w * 0.17f, h * 0.12f), size = androidx.compose.ui.geometry.Size(w * 0.66f, h * 0.8f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.1f), style = s)
    for (x in listOf(0.34f, 0.5f, 0.66f)) drawLine(tint, Offset(w * x, h * 0.03f), Offset(w * x, h * 0.2f), w * 0.09f)
    for (y in listOf(0.4f, 0.56f, 0.72f)) drawLine(tint, Offset(w * 0.32f, h * y), Offset(w * (if (y > 0.7f) 0.54f else 0.68f), h * y), w * 0.08f)
}

/** The one log menu (v0.2.4): the same four lines in the chat's ⋮ and in the speed test. */
@Composable
fun LogItems(p: Peer?, onClose: () -> Unit) {
    val act = LocalContext.current as? MainActivity
    for ((k, l) in Logs.KINDS) if (p != null || k == "hour" || k == "half") DropdownMenuItem(text = { Text(l, color = TextHi, fontSize = 14.5.sp) }, onClick = {
        onClose()
        Toast.makeText(act, "Collecting…", Toast.LENGTH_SHORT).show()
        kotlin.concurrent.thread(isDaemon = true) {
            val f = Logs.collect(k, p)
            act?.runOnUiThread { Toast.makeText(act, if (f != null) "Saved and copied: ${f.name}" else "Couldn't collect the logs", Toast.LENGTH_LONG).show() }
        }
    })
}

/** ⋮ at the top of a chat (v0.2.4): logs, what was chosen and measured, forgetting the device, and in red the bin. */
@Composable
fun ChatMenu(p: Peer) {
    var open by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf("") }
    Box {
        RoundButton(Icons.Filled.MoreVert, "More") { open = true }
        VMenu(open, { open = false }) {
            @Composable fun line() = HorizontalDivider(color = EmberEdge.copy(alpha = 0.35f), modifier = Modifier.padding(vertical = 4.dp))
            Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Notepad(); Spacer(Modifier.width(8.dp))
                Text("Logs", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            LogItems(p) { open = false }
            line()
            DropdownMenuItem(text = { Column { Text("Clear preferences", color = TextHi, fontSize = 14.5.sp); Text("Your choices and speeds with ${p.name}", color = Cream.copy(alpha = 0.75f), fontSize = 12.sp) } }, onClick = { open = false; ask = "prefs" })
            if (Trust.something(p)) DropdownMenuItem(text = { Text("Forget this device", color = TextHi, fontSize = 14.5.sp) }, onClick = { open = false; ask = "forget" })
            line()
            DropdownMenuItem(text = { Text("Clear chat", color = Red, fontSize = 14.5.sp) }, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = Red) }, onClick = { open = false; ask = "chat" })
        }
    }
    val close = { ask = "" }
    when (ask) {
        "chat" -> VAsk("Clear chat with ${p.name}?", "Clears it on both devices. Files you received stay where they are, and so do the speeds. This can't be undone.", "Keep it", "Clear chat", close,
            { close(); kotlin.concurrent.thread(isDaemon = true) { Core.clearChat(p, false) } }, close)
        "prefs" -> VAsk("Clear preferences with ${p.name}?", "The picked and kept route, \"Always\" and the speeds from tests and files are forgotten on both devices. The chat stays.", "Keep them", "Clear preferences", close,
            { close(); kotlin.concurrent.thread(isDaemon = true) { Visit.clearPrefs(p) } }, close)
        "forget" -> VAsk("Forget ${p.name}?", "Its chat, transfer records and speed results on this phone are deleted, and it has to ask again before it can connect.", "Keep it", "Forget this device", close,
            { close(); Trust.forget(p) { QrPair.goHome.value = now() } }, close)       // first it's gone, then home (v0.2.5.1)
    }
}


// ---------------------------------------------------------------- speed panel (v0.1.24)
/** The owner's three (v0.2.5.3): one shade each, for signs, bars, words and logs. */
val RouterCol = Color(0xFFFFD21A)
val DirectCol = Color(0xFFA07AFF)
val HotspotCol = Color(0xFFFF8A1F)
fun routeCol(r: String) = when (r) { "router" -> RouterCol; "direct", Wfd.KEY -> DirectCol; else -> HotspotCol }
fun routeTextCol(r: String) = if (r in Rows.ORDER) routeCol(r) else TextLo
fun routeIcon(r: String): ImageVector = when (r) { "router" -> Icons.Filled.Router; "direct", Wfd.KEY -> Icons.Filled.SwapHoriz; else -> Icons.Filled.Wifi }

/** "Router (this phone's hotspot)" when the PC is connected to this phone's own hotspot. */
fun routeTitle(p: Peer, r: String): String {
    if (r != "router") return p.nameOf(r)
    val ap = Routes.ownApIp() ?: return "Router"
    val rip = p.control?.remoteIp ?: return "Router"
    return if (Proto.net(rip) == Proto.net(ap)) "Router (this phone's hotspot)" else "Router"
}


/** What a button without words is called, for TalkBack. */
private fun Modifier.semanticsText(s: String) = this.then(Modifier.semantics { contentDescription = s })
