package com.ashesremain.velox.ui
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*

/** Preview only: the files of one transfer. st: done, now, paused, next, skipped */
class QF(val name: String, val size: String, val st: String, val pct: Float = 0f)
object QPrev { var look = "A"; var files = listOf<QF>(); var mine = true; var wide = false; var open = -1; var head = "5 files · 6.20 GB · Sending"; var total = .52f; var line = "52% · 44.3 MB/s · about 1 min left" }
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
@Composable private fun Name(f: QF, m: Modifier = Modifier, s: TextUnit = 13.5.sp) = Text(f.name, color = if (f.st == "skipped") TextLo else TextHi, fontSize = s, fontWeight = if (f.st == "now") FontWeight.Bold else FontWeight.Medium, maxLines = if (QPrev.look in listOf("P1","O1","O2")) 2 else 1, lineHeight = 17.sp, overflow = TextOverflow.Ellipsis,
    textDecoration = if (f.st == "skipped") TextDecoration.LineThrough else null, modifier = m)
@Composable private fun Acts(f: QF) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { when (f.st) {
    "now", "next" -> { Btn(Icons.Filled.Pause); Btn(Icons.Filled.SkipNext) }
    "paused" -> { Btn(Icons.Filled.PlayArrow, Yellow); Btn(Icons.Filled.SkipNext) }
    "skipped" -> Btn(Icons.Filled.Undo, Yellow) } }

@Composable fun QueueCard() {
    val fs = QPrev.files
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (QPrev.mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.width(if (QPrev.wide) 640.dp else if (QPrev.look in listOf("P1","O1","O2")) 368.dp else 352.dp).acrylic(RoundedCornerShape(18.dp)).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(QPrev.head.substringBefore(" ·") + QPrev.head.substringAfter(" files", "").let { "" }, color = TextHi, fontWeight = FontWeight.SemiBold, fontSize = 15.sp); Text(QPrev.head.substringAfter("· "), color = TextLo, fontSize = 12.sp) }
                Icon(Icons.Filled.MoreVert, null, tint = TextLo, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Icon(Icons.Filled.Close, null, tint = TextLo, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp)); Bar(QPrev.total); Spacer(Modifier.height(6.dp))
            Text(QPrev.line, color = V, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) { Text("via ", color = TextLo, fontSize = 12.sp); Text("Wi-Fi Direct", color = V, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); if (QPrev.look.length > 1) Pill(Icons.Filled.Pause, "Pause") }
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
