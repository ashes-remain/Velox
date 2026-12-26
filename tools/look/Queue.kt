package com.ashesremain.velox.ui
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*

/** Preview only: the files of one transfer. st: done, now, paused, next, skipped */
/** The order can be changed by hand: only files that wait. */
class QOrder { val list = androidx.compose.runtime.mutableStateListOf<QF>(); val h = HashMap<String, Int>(); var held by mutableStateOf<String?>(null); var dy by mutableFloatStateOf(0f)
    fun can(f: QF) = f.st == "next"
    var log = StringBuilder(); fun drag(d: Float) { val n = held ?: return; dy += d; log.append("%.0f>%.0f h=%s ".format(d, dy, h.values.toString())); val i = list.indexOfFirst { it.name == n }; val up = list.getOrNull(i - 1); val dn = list.getOrNull(i + 1)
        if (dy < 0 && up != null && can(up) && -dy > (h[up.name] ?: 0) / 2f) { list.add(i - 1, list.removeAt(i)); dy += h[up.name] ?: 0 }
        else if (dy > 0 && dn != null && can(dn) && dy > (h[dn.name] ?: 0) / 2f) { list.add(i + 1, list.removeAt(i)); dy -= h[dn.name] ?: 0 } }
    fun drop() { held = null; dy = 0f } }
class QF(val name: String, val size: String, val st: String, val pct: Float = 0f)
object QPrev { var grab = ""; var order = QOrder(); var look = "A"; var files = listOf<QF>(); var mine = true; var wide = false; var open = -1; var head = "5 files · 6.20 GB · Sending"; var total = .52f; var line = "52% · 44.3 MB/s · about 1 min left" }
private val V = Color(0xFFA07AFF); private val Bad = Color(0xFFFF8F80)

@Composable private fun Sign(f: QF, s: Dp = 18.dp) = when (f.st) {
    "done" -> Icon(Icons.Filled.CheckCircle, null, tint = Green, modifier = Modifier.size(s))
    "now" -> CircularProgressIndicator(progress = { f.pct }, color = V, trackColor = V.copy(alpha = .25f), strokeWidth = 2.5.dp, modifier = Modifier.size(s - 2.dp))
    "paused" -> Icon(Icons.Filled.PauseCircle, null, tint = Yellow, modifier = Modifier.size(s))
    "skipped" -> Icon(Icons.Filled.RemoveCircleOutline, null, tint = TextLo, modifier = Modifier.size(s))
    else -> Icon(Icons.Filled.RadioButtonUnchecked, null, tint = Color(0x80FFC2A8), modifier = Modifier.size(s))
}
@Composable private fun Btn(i: ImageVector, tint: Color = TextHi) = Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0x14FFFFFF)), contentAlignment = Alignment.Center) { Icon(i, null, tint = tint, modifier = Modifier.size(19.dp)) }
@Composable private fun Pill(i: ImageVector, t: String, tint: Color = TextHi) = Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x1AFFFFFF)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(i, null, tint = tint, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text(t, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
@Composable private fun Tag(i: ImageVector, t: String, tint: Color = TextHi) = Row(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x1AFFFFFF)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(i, null, tint = tint, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)); Text(t, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
@Composable private fun Mini(t: String, i: ImageVector?, on: Boolean = true, tint: Color = TextHi, w: Dp) = Row(Modifier.width(w).height(30.dp).clip(RoundedCornerShape(9.dp)).background(if (on) Color(0x20FFFFFF) else Color(0x0CFFFFFF)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
    val c = if (on) tint else tint.copy(alpha = .30f); if (i != null) { Icon(i, null, tint = c, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }; Text(t, color = c, fontSize = 11.5.sp, letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false) }
@Composable private fun Bar(p: Float, h: Dp = 6.dp, c: Color = V) = LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(h / 2)), color = c, trackColor = Color(0x26FFFFFF), gapSize = 0.dp, drawStopIndicator = {})
private fun sub(f: QF) = when (f.st) { "done" -> f.size; "now" -> "${(f.pct * 100).toInt()}% of ${f.size}"; "paused" -> "Paused at ${(f.pct * 100).toInt()}% · ${f.size}"; "skipped" -> "Skipped · ${f.size}"; else -> "Waiting · ${f.size}" }
@Composable private fun Name(f: QF, m: Modifier = Modifier, s: TextUnit = 13.5.sp) = Text(f.name, color = if (f.st == "skipped") TextLo else TextHi, fontSize = s, fontWeight = if (f.st == "now") FontWeight.Bold else FontWeight.Medium, maxLines = if (QPrev.look in listOf("P1","O1","O2","F")) 2 else 1, lineHeight = 17.sp, overflow = TextOverflow.Ellipsis,
    textDecoration = if (f.st == "skipped") TextDecoration.LineThrough else null, modifier = m)
@Composable private fun Acts(f: QF) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { when (f.st) {
    "now", "next" -> { Btn(Icons.Filled.Pause); Btn(Icons.Filled.SkipNext) }
    "paused" -> { Btn(Icons.Filled.PlayArrow, Yellow); Btn(Icons.Filled.SkipNext) }
    "skipped" -> Btn(Icons.Filled.Undo, Yellow) } }

@Composable fun QueueCard() {
    val fs = QPrev.files
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (QPrev.mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.width(if (QPrev.wide) 640.dp else if (QPrev.look in listOf("P1","O1","O2","F")) 368.dp else 352.dp).acrylic(RoundedCornerShape(18.dp)).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(QPrev.head.substringBefore(" ·") + QPrev.head.substringAfter(" files", "").let { "" }, color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); Text(QPrev.head.substringAfter("· "), color = TextLo, fontSize = 12.sp) }
                Icon(Icons.Filled.MoreVert, null, tint = TextLo, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Icon(Icons.Filled.Close, null, tint = TextLo, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp)); Bar(QPrev.total); Spacer(Modifier.height(6.dp))
            Text(QPrev.line, color = V, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) { Text("via ", color = TextLo, fontSize = 12.sp); Text("Wi-Fi Direct", color = V, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); if (QPrev.look.length > 1 || QPrev.look == "F") Pill(Icons.Filled.Pause, "Pause") }
            Spacer(Modifier.height(10.dp)); HorizontalDivider(color = EmberEdge.copy(alpha = .45f)); Spacer(Modifier.height(6.dp))
            when (QPrev.look) {
                "A" -> for (f in fs) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Sign(f); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Name(f); Text(sub(f), color = if (f.st == "now") V else if (f.st == "paused") Yellow else TextLo, fontSize = 11.5.sp) }
                    Spacer(Modifier.width(8.dp)); Acts(f) }
                "A1", "A2" -> for (f in fs) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = if (f.st == "skipped" || QPrev.look == "A2" && f.st in listOf("paused", "next")) Alignment.CenterVertically else Alignment.Top) {
                    Box(Modifier.padding(top = 1.dp)) { Sign(f) }; Spacer(Modifier.width(if (f.st == "now") 12.dp else 10.dp))
                    val live = f.st in listOf("now", "next", "paused"); val below = live && (QPrev.look == "A1" || f.st == "now")
                    Column(Modifier.weight(1f)) { Name(f)
                        if (f.st != "skipped") { Spacer(Modifier.height(7.dp)); Bar(if (f.st == "done") 1f else f.pct, 3.dp, if (f.st == "now") V else V.copy(alpha = .5f)) }
                        if (below) { Spacer(Modifier.height(9.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (f.st == "paused") Tag(Icons.Filled.PlayArrow, "Resume", Yellow) else Tag(Icons.Filled.Pause, "Pause this one"); Tag(Icons.Filled.SkipNext, "Skip it") } } }
                    if (!below && f.st != "done") { Spacer(Modifier.width(10.dp)); when (f.st) { "paused" -> Tag(Icons.Filled.PlayArrow, "Resume", Yellow); "next" -> Tag(Icons.Filled.SkipNext, "Skip it"); else -> Tag(Icons.Filled.Undo, "Bring back", Yellow) } } }
                "O1", "O2" -> for (f in fs) { val w = QPrev.wide; val done = f.st == "done"; fun ic(i: ImageVector): ImageVector? { return if (w) i else null }
                    val his = QPrev.look == "O1"
                    val a = if (w) 76.dp else 45.dp; val b = if (w) 122.dp else 58.dp; val c = if (w) 80.dp else 42.dp; val g = if (w) 6.dp else 5.dp
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) { Sign(f) }; Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) { Name(f); if (f.st != "skipped") { Spacer(Modifier.height(6.dp)); Bar(if (done) 1f else f.pct, 3.dp, if (f.st == "now") V else V.copy(alpha = .5f)) } }
                        Spacer(Modifier.width(if (w) 16.dp else 9.dp))
                        Row(Modifier.width(if (his) a + b + c + g * 2 else b + c + g), horizontalArrangement = Arrangement.spacedBy(g, Alignment.End)) {
                            if (his) { Mini("Open", ic(Icons.Filled.OpenInNew), done, w = a) } else if (done) { Mini("Open", Icons.Filled.OpenInNew, true, w = b + c + g) }
                            if (f.st == "skipped") Mini("Bring back", ic(Icons.Filled.Undo), true, Yellow, b + c + g)
                            else if (his || !done) { if (f.st == "paused") { Mini("Resume", ic(Icons.Filled.PlayArrow), true, Yellow, b) } else { Mini(if (w) "Pause this one" else "Pause", ic(Icons.Filled.Pause), !done, w = b) }
                                Mini(if (w) "Skip it" else "Skip", ic(Icons.Filled.SkipNext), !done, w = c) } } } }
                "F" -> { val o = QPrev.order; val w = QPrev.wide; for (f in o.list) if (f.st == "folder") key(f.name) { Row(Modifier.fillMaxWidth().padding(top = if (f === o.list.first()) 4.dp else 14.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Folder, null, tint = Color(0xFFFFC2A8), modifier = Modifier.size(17.dp)); Spacer(Modifier.width(13.dp)); Text(f.name, color = Color(0xFFFFC2A8), fontSize = 13.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.width(8.dp)); Text(f.size, color = TextLo, fontSize = 11.5.sp); Spacer(Modifier.width(10.dp)); HorizontalDivider(color = EmberEdge.copy(alpha = .35f)) } } else if (f.st == "add") key(f.name) { Spacer(Modifier.height(8.dp)); Row(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, EmberEdge.copy(alpha = .6f), RoundedCornerShape(12.dp)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Add, null, tint = Yellow, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text("Add files", color = Yellow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) } } else key(f.name) { val held = o.held == f.name; val done = f.st == "done"
                    val hold = if (o.can(f)) Modifier.pointerInput(f.name) { detectDragGesturesAfterLongPress({ o.held = f.name; o.dy = 0f }, { o.drop() }, { o.drop() }) { c, d -> c.consume(); o.drag(d.y) } } else Modifier
                    val grip = if (o.can(f)) Modifier.pointerInput(f.name) { detectVerticalDragGestures({ o.held = f.name; o.dy = 0f }, { o.drop() }, { o.drop() }) { c, d -> c.consume(); o.drag(d) } } else Modifier
                    Row(Modifier.fillMaxWidth().zIndex(if (held) 1f else 0f).onSizeChanged { o.h[f.name] = it.height }.graphicsLayer { translationY = if (held) o.dy else 0f; if (held) { scaleX = 1.02f; scaleY = 1.02f } }
                        .drawBehind { if (o.held == f.name) { val m = 7.dp.toPx(); val o2 = androidx.compose.ui.geometry.Offset(-m, 0f); val s = size.copy(width = size.width + 2 * m); val r = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()); drawRoundRect(Color(0xF81A0D08), o2, s, r); drawRoundRect(Yellow, o2, s, r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) } }.then(hold).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(30.dp).height(34.dp).testTag("grip:" + f.name).then(grip), contentAlignment = Alignment.CenterStart) { if (o.can(f)) Icon(Icons.Filled.DragHandle, "Drag to change the order", tint = if (held) Yellow else Color(0xB0FFC2A8), modifier = Modifier.size(20.dp)) else Sign(f) }
                        Column(Modifier.weight(1f)) { Name(f); if (f.st != "skipped") { Spacer(Modifier.height(6.dp)); Bar(if (done) 1f else f.pct, 3.dp, if (f.st == "now") V else V.copy(alpha = .5f)) } }
                        Spacer(Modifier.width(if (w) 16.dp else 10.dp))
                        val a = if (w) 135.dp else 87.dp; val b = if (w) 80.dp else 66.dp
                        @Composable fun B(t: String, i: ImageVector, c: Color, n: Dp) { Row(Modifier.width(n).height(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x1AFFFFFF)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Icon(i, null, tint = c, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)); Text(t, color = c, fontSize = 12.sp, letterSpacing = .1.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { when (f.st) {
                            "done" -> { B("Open", Icons.Filled.OpenInNew, TextHi, a + b - 40.dp); Box(Modifier.width(40.dp).height(34.dp).clip(RoundedCornerShape(10.dp)).background(if (QPrev.grab == f.name) Yellow else Color(0x1AFFFFFF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.OpenWith, "Drag it to any place", tint = if (QPrev.grab == f.name) Color(0xFF1A0E06) else TextHi, modifier = Modifier.size(19.dp)) } }
                            "skipped" -> B("Retry", Icons.Filled.Refresh, Yellow, a + b + 6.dp)
                            else -> { if (f.st == "paused") { B("Resume", Icons.Filled.PlayArrow, Yellow, a) } else { B(if (w) "Pause this one" else "Pause", Icons.Filled.Pause, TextHi, a) }; B(if (w) "Skip it" else "Skip", Icons.Filled.SkipNext, TextHi, b) } } } } } }
                "P1", "P2" -> for (f in fs) { val live = f.st in listOf("now", "next", "paused"); val side = QPrev.look == "P1"
                    @Composable fun acts() = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { val long = QPrev.wide || !side
                        if (f.st == "skipped") Tag(Icons.Filled.Undo, "Bring back", Yellow) else { if (f.st == "paused") Tag(Icons.Filled.PlayArrow, "Resume", Yellow) else Tag(Icons.Filled.Pause, if (long) "Pause this one" else "Pause"); Tag(Icons.Filled.SkipNext, if (long) "Skip it" else "Skip") } }
                    Row(Modifier.fillMaxWidth().padding(vertical = if (side) 8.dp else 7.dp), verticalAlignment = if (side || f.st == "skipped") Alignment.CenterVertically else Alignment.Top) {
                        Box(Modifier.width(18.dp).padding(top = if (side || f.st == "skipped") 0.dp else 1.dp), contentAlignment = Alignment.Center) { Sign(f) }; Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) { Name(f)
                            if (f.st != "skipped") { Spacer(Modifier.height(6.dp)); Bar(if (f.st == "done") 1f else f.pct, 3.dp, if (f.st == "now") V else V.copy(alpha = .5f)) }
                            if (!side && live) { Spacer(Modifier.height(8.dp)); Box(Modifier.align(Alignment.End)) { acts() } } }
                        if (side) { Spacer(Modifier.width(if (QPrev.wide) 16.dp else 10.dp)); Box(Modifier.width(if (QPrev.wide) 211.dp else 159.dp), contentAlignment = Alignment.CenterEnd) { if (f.st != "done") acts() } } else if (f.st == "skipped") { Spacer(Modifier.width(10.dp)); acts() } } }
                "B" -> { val n = fs.first { it.st == "now" }
                    Spacer(Modifier.height(4.dp)); Text("Now", color = V, fontSize = 11.5.sp, fontWeight = FontWeight.Bold); Name(n, s = 15.sp)
                    Spacer(Modifier.height(7.dp)); Bar(n.pct, 10.dp); Spacer(Modifier.height(6.dp)); Text(sub(n) + " · 18 s left", color = TextHi, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill(Icons.Filled.Pause, "Pause this one"); Pill(Icons.Filled.SkipNext, "Skip it") }
                    Spacer(Modifier.height(12.dp)); Row(verticalAlignment = Alignment.CenterVertically) { Text("Next  ", color = TextLo, fontSize = 12.5.sp); Name(fs.first { it.st == "next" }, Modifier.weight(1f)) }
                    Spacer(Modifier.height(8.dp)); Row(verticalAlignment = Alignment.CenterVertically) { Text("1 done · 1 paused · 1 skipped", color = TextLo, fontSize = 12.sp, modifier = Modifier.weight(1f)); Text("All files", color = Yellow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold); Icon(Icons.Filled.ExpandMore, null, tint = Yellow, modifier = Modifier.size(20.dp)) } }
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { fs.forEachIndexed { i, f ->
                    val fill = when (f.st) { "done" -> 1f; "now", "paused" -> f.pct; else -> 0f }
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x12FFFFFF)).drawBehind { drawRect(V.copy(alpha = if (f.st == "now") .55f else .26f), size = size.copy(width = size.width * fill)) }.padding(horizontal = 11.dp, vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { if (f.st == "now") Icon(Icons.Filled.PlayArrow, null, tint = TextHi, modifier = Modifier.size(18.dp)) else Sign(f); Spacer(Modifier.width(9.dp)); Name(f, Modifier.weight(1f)); Spacer(Modifier.width(8.dp))
                            Text(when (f.st) { "done" -> f.size; "now" -> "${(f.pct * 100).toInt()}%"; "paused" -> "Paused ${(f.pct * 100).toInt()}%"; "skipped" -> "Skipped"; else -> f.size }, color = if (f.st == "paused") Yellow else if (f.st == "now") TextHi else TextLo, fontSize = 12.sp, fontWeight = if (f.st == "now") FontWeight.Bold else FontWeight.Medium) }
                        if (i == QPrev.open) { Spacer(Modifier.height(9.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill(Icons.Filled.Pause, "Pause"); Pill(Icons.Filled.SkipNext, "Skip") } }
                    } } }
            }
        }
    }
}

/** Preview only: a file on its way out of Velox into a folder of the PC. */
@Composable fun DragOutScene() = Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF0B1B33), Color(0xFF16365F), Color(0xFF0A1526))))) {
    Box(Modifier.padding(18.dp).width(668.dp).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Color(0xFF050101)).border(1.dp, EmberEdge.copy(alpha = .5f), RoundedCornerShape(12.dp))) { Column(Modifier.padding(14.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Text("Velox", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 15.sp); Spacer(Modifier.width(10.dp)); Text("P30 Pro", color = TextLo, fontSize = 13.sp) }; Spacer(Modifier.height(12.dp)); QueueCard() } }
    Column(Modifier.align(Alignment.TopEnd).padding(top = 60.dp, end = 26.dp).width(330.dp).height(330.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF202020)).border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(10.dp))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF2B2B2B)).padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Folder, null, tint = Color(0xFFFFC84A), modifier = Modifier.size(17.dp)); Spacer(Modifier.width(8.dp)); Text("Family videos", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f)); Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size(15.dp)) }
        for ((n, i) in listOf("2024" to Icons.Filled.Folder, "2025" to Icons.Filled.Folder, "Graduation.mp4" to Icons.Filled.Movie)) Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Icon(i, null, tint = if (i == Icons.Filled.Folder) Color(0xFFFFC84A) else Color(0xFF9FC7FF), modifier = Modifier.size(19.dp)); Spacer(Modifier.width(10.dp)); Text(n, color = Color(0xFFEDEDED), fontSize = 13.sp) } }
    Row(Modifier.align(Alignment.TopEnd).padding(top = 262.dp, end = 96.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xF21A0D08)).border(1.dp, Yellow, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Movie, null, tint = Yellow, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(9.dp)); Column { Text("Beach.mp4", color = TextHi, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold); Text("Copy to Family videos", color = TextLo, fontSize = 11.5.sp) } }
    Icon(Icons.Filled.NearMe, null, tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(top = 304.dp, end = 82.dp).size(26.dp).graphicsLayer { scaleX = -1f })
}

/** Preview only: finished cards. */
@Composable private fun Grab() = Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x1AFFFFFF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.OpenWith, null, tint = TextHi, modifier = Modifier.size(20.dp)) }
@Composable private fun Wide(i: ImageVector, t: String, m: Modifier, c: Color = TextHi) = Row(m.height(38.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x1AFFFFFF)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Icon(i, null, tint = c, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp)); Text(t, color = c, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
@Composable fun DoneCard(title: String, sub: String, line: String, files: List<String>) = Column(Modifier.width(368.dp).acrylic(RoundedCornerShape(18.dp)).padding(14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title, color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); Text(sub, color = TextLo, fontSize = 12.sp) }
        Icon(Icons.Filled.MoreVert, null, tint = TextLo, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Icon(Icons.Filled.Close, null, tint = TextLo, modifier = Modifier.size(20.dp)) }
    Spacer(Modifier.height(10.dp)); Bar(1f); Spacer(Modifier.height(6.dp)); Text(line, color = V, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    Row { Text("via ", color = TextLo, fontSize = 12.sp); Text("Wi-Fi Direct", color = V, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { if (files.isEmpty()) Wide(Icons.Filled.OpenInNew, "Open", Modifier.weight(1f)); Wide(Icons.Filled.FolderOpen, "Open folder", Modifier.weight(1f)); Grab() }
    if (files.isNotEmpty()) { Spacer(Modifier.height(12.dp)); HorizontalDivider(color = EmberEdge.copy(alpha = .45f)); Spacer(Modifier.height(6.dp))
        for (n in files) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { val f = QF(n, "", "done"); Box(Modifier.width(30.dp)) { Sign(f) }; Column(Modifier.weight(1f)) { Name(f); Spacer(Modifier.height(6.dp)); Bar(1f, 3.dp, V.copy(alpha = .5f)) }; Spacer(Modifier.width(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Row(Modifier.width(113.dp).height(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x1AFFFFFF)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.OpenInNew, null, tint = TextHi, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)); Text("Open", color = TextHi, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                Box(Modifier.width(40.dp).height(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x1AFFFFFF)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.OpenWith, null, tint = TextHi, modifier = Modifier.size(19.dp)) } } } }
}
@Composable fun DoneCards() = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { DoneCard("Birthday.mp4", "1 file · 900 MB · Received", "100% · 45.0 MB/s · 20 s", emptyList()); DoneCard("4 files", "6.40 GB · Received", "100% · 44.3 MB/s · 2 min 24 s", listOf("Beach.mp4", "Sunset.mp4", "Wedding video, full version 4K.mp4", "Drone footage.mov")) }
