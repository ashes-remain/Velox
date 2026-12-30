package com.ashesremain.velox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashesremain.velox.net.*

/**
 * "Send to" (v0.2.3), from Android's Share menu. Tapping a device never sends: it opens that device's routes right under
 * it, each with its last speed in this direction. The yellow button names the route and is the only thing that sends.
 */
@Composable
fun SendTo(sh: ShareIn.Shared, chat: String?, onSent: (Peer) -> Unit, onClose: () -> Unit) {
    val peers by Core.peers.collectAsState()
    Core.tick.collectAsState().value
    // The device with an open fast link stands first and is chosen, else the one whose chat is open (v0.2.5).
    val first = remember(sh) { Core.peers.value.let { l -> l.firstOrNull { it.activeRoute != null } ?: l.firstOrNull { it.id == chat && (it.online || it.btShown) } } }
    var dev by remember(sh) { mutableStateOf(first?.id) }
    var route by remember(sh) { mutableStateOf(first?.manualRoute ?: "auto") }
    val text = sh.text.isNotEmpty()
    val p = peers.firstOrNull { it.id == dev }
    Column(Modifier.fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
        Row(Modifier.padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Send to", color = TextHi, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    if (text) sh.text.lineSequence().first()
                    else (if (sh.count == 1) sh.first.ifEmpty { "1 file" } else "${sh.count} files") + if (sh.bytes > 0) " · ${Platform.size(sh.bytes)}" else "",
                    color = TextLo, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Don't send", tint = TextHi) }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 10.dp)) {
            if (peers.isEmpty()) item { Text("No devices yet. Open Velox on the other device.", color = Cream, fontSize = 14.sp, modifier = Modifier.padding(6.dp)) }
            items(peers.sortedBy { if (it.id == first?.id) 0 else if (it.online || it.btShown) 1 else 2 }, key = { it.id }) { d ->
                val sel = d.id == dev; val here = d.online || d.btShown
                val shape = RoundedCornerShape(16.dp)
                Column(Modifier.fillMaxWidth().glass(shape, mine = false, dim = !here).then(if (sel) Modifier.border(1.5.dp, Yellow, shape) else Modifier)) {
                    Row(Modifier.fillMaxWidth().clickable { if (!sel) { dev = d.id; route = d.manualRoute ?: "auto" } }.padding(12.dp).alpha(if (here) 1f else 0.75f), verticalAlignment = Alignment.CenterVertically) {
                        DeviceGlyph(d.plat, here)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, color = TextHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (d.activeRoute != null) "Connected · ${d.linkLabel}" else if (d.online) "Online" else if (d.btShown) "Online · Bluetooth" else "Last seen ${ago(d.lastSeen)} · ${if (text) "it waits" else "the files wait"} until it's back",
                                color = if (here) Green else TextLo, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (sel && !text) Routes4(d, route) { route = it }
                }
            }
        }
        BigButton(if (p == null) "Pick a device" else if (text || route == "auto") "Send" else "Send over ${p.nameOf(route)}", Yellow,
            Modifier.fillMaxWidth().padding(bottom = 14.dp).height(54.dp), dark = true, enabled = p != null) {
            p?.let { ShareIn.send(it, sh, route); onSent(it) }
        }
    }
}

@Composable
private fun Routes4(d: Peer, route: String, pick: (String) -> Unit) {
    val known = remember(d.id) { Mover.known(d, true).toMap() }
    val top = known.values.maxOrNull() ?: 0.0
    val best = known.maxByOrNull { it.value }?.key
    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (r in listOf("auto", "router", Wfd.KEY, "direct", "hotspot")) {
            if (r == Wfd.KEY && !Wfd.with(d)) continue
            if (r == "direct" && d.plat != "windows" && android.os.Build.VERSION.SDK_INT < 29) continue
            val on = r == route; val v = known[r] ?: 0.0
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { pick(r) }.padding(horizontal = 6.dp, vertical = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(18.dp).border(2.dp, if (on) Yellow else TextLo, CircleShape), contentAlignment = Alignment.Center) { if (on) Box(Modifier.size(9.dp).background(Yellow, CircleShape)) }
                    Spacer(Modifier.width(10.dp))
                    Text(if (r == "auto") "Auto" else d.nameOf(r), color = TextHi, fontSize = 14.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.width(if (d.plat == "windows") 168.dp else 92.dp), maxLines = 1)
                    if (r == "auto") Text(if (best == null) "the fastest way for each file" else "takes the fastest: ${d.nameOf(best)} last time", color = TextLo, fontSize = 12.sp, maxLines = 2, modifier = Modifier.weight(1f))
                    else {
                        Box(Modifier.weight(1f).height(8.dp)) { if (v > 0) Box(Modifier.fillMaxHeight().fillMaxWidth((v / top).toFloat().coerceIn(0.02f, 1f)).clip(RoundedCornerShape(4.dp)).background(routeCol(d.shown(r)))) }
                        Spacer(Modifier.width(10.dp))
                        Text(if (v > 0) SpeedState.mb(v) else if (r == Wfd.KEY) "being tested" else "not tested yet", color = if (v > 0) TextHi else TextLo, fontSize = 13.sp, fontWeight = if (v > 0) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                if (on && r != "auto" && Mover.costsInternet(d, r)) Text("${d.name} is offline while it's on", color = Color(0xFFFF8F4D), fontSize = 12.sp, modifier = Modifier.padding(start = 28.dp, top = 3.dp))
            }
        }
    }
}
