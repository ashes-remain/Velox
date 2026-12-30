package com.ashesremain.velox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashesremain.velox.MainActivity
import com.ashesremain.velox.net.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val dayFmt = SimpleDateFormat("d MMM HH:mm", Locale.getDefault())
/** "Compare with the last test": open on one card, open on all of them, also after a restart. */
private val compareOpen by lazy { mutableStateOf(Core.ctx.prefs().getBoolean("cmp_open", false)) }

private fun routesOf(e: ResultEvent): List<JSONObject> = e.data?.optJSONArray("routes")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
private fun rowsOf(e: ResultEvent, p: Peer): List<Row> = e.data?.optJSONArray("routes")?.let { Rows.of(p, it) } ?: emptyList()
/** The link Auto takes, by this test. */
private fun pickOf(e: ResultEvent, rs: List<JSONObject>, rows: List<Row>): Row? = e.data?.optString("take")?.takeIf { it.isNotEmpty() }?.let { t -> Rows.pick(rows, t, rs.firstOrNull { it.optString("route") == t }?.optString("host") ?: "") }
private fun short(s: String) = if (s.length > 20) s.take(19).trimEnd() + "…" else s

/**
 * A speed test in the chat (v0.2.3): a section per route with a bar each way. Only the newest is open; an older one is a
 * small bubble where it happened (tap: open, tap its title: small again).
 */
@Composable
fun ResultEventCard(e: ResultEvent, p: Peer) {
    val all by p.events.collectAsState()
    val tests = remember(all) { all.filterIsInstance<ResultEvent>() }
    val latest = tests.lastOrNull() === e
    var open by remember(e) { mutableStateOf(false) }
    var log by remember { mutableStateOf(false) }
    val rs = remember(e) { routesOf(e) }
    val rows = remember(e) { rowsOf(e, p) }
    val win = pickOf(e, rs, rows) ?: rows.filter { it.ok }.maxByOrNull { it.score }
    if (!latest && !open) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(Modifier.clip(RoundedCornerShape(16.dp)).acrylic(RoundedCornerShape(16.dp)).clickable { open = true }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (win != null) routeIcon(win.route) else Icons.Filled.Speed, null, tint = if (win != null) routeCol(win.route) else Yellow, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (win == null) "${e.title} · ${dayFmt.format(Date(e.time))}"
                    else "${win.name}  ${SpeedState.short(win.out / 8)} / ${SpeedState.short(win.back / 8)} MB/s · ${dayFmt.format(Date(e.time))} · ${if (rs.size > 1) "all routes" else "one route"}",
                    color = Color(0xFFE6DDD6), fontSize = 12.sp, maxLines = 2)
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().widthIn(max = 520.dp).acrylic(RoundedCornerShape(18.dp)).padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { if (!latest) open = false else log = true }) {
                Text("Speed test", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("The numbers are approximate.", color = TextLo, fontSize = 12.sp)
                val secs = e.data?.optLong("secs") ?: 0
                Text(dayFmt.format(Date(e.time)) + (if (secs > 0) " · took ${SpeedState.dur(secs * 1000)}" + ((e.data?.optLong("tap") ?: 0L).let { if (it > 0) ", ${SpeedState.dur(it * 1000)} of it waiting for a tap" else "" }) else "") + if (latest) " · tap for the log" else " · tap to make it small", color = TextLo, fontSize = 11.sp)
            }
            TestMenu(e, p)
        }
        Column(Modifier.padding(end = 6.dp)) {
            e.data?.optString("hint")?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Color(0xFFFF8F4D), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
            if (e.data == null) for (l in e.lines) Text(l, color = TextHi, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
            else Sections(e, p, rs, tests)
        }
    }
    if (log) AlertDialog(onDismissRequest = { log = false }, containerColor = Surface1,
        confirmButton = { TextButton(onClick = { log = false }) { Text("Close", color = Yellow) } }, title = { Text("The test's log", color = TextHi) },
        text = { Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) { for (l in e.log.ifEmpty { e.lines }) Text(l, color = Cream, fontSize = 12.sp, modifier = Modifier.copyOnLongPress(l)) } })
}

@Composable
private fun Sections(e: ResultEvent, p: Peer, rs: List<JSONObject>, tests: List<ResultEvent>) {
    val rows = remember(e) { rowsOf(e, p) }
    // The last test before this one that measured the same link: route and host.
    fun was(o: Row): Pair<Row, ResultEvent>? {
        for (t in tests.takeWhile { it !== e }.asReversed()) rowsOf(t, p).firstOrNull { it.key == o.key && it.ok }?.let { return it to t }
        return null
    }
    val canCompare = remember(e, tests) { rows.any { it.ok && was(it) != null } }
    val cmp = compareOpen.value && canCompare
    val me = short(Core.myName); val other = short(p.name)
    val fast = Rows.fastest(rows); val pick = if (rows.count { it.ok } > 1) pickOf(e, rs, rows) else null
    e.data?.optString("line")?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Cream, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
    // One bubble per route, its hosts as sections in it (v0.2.5.4): two bubbles would read as two routes.
    for ((r, os) in rows.groupBy { p.shown(it.route) }) RouteBox(r, routeName(r)) {
        for (o in os) {
            val w = if (cmp && o.ok) was(o) else null
            HostLines(o.host, listOfNotNull(if (o === fast) "FASTEST" else null, if (o === pick) "AUTO'S PICK" else null), if (o.ok) o.out / 8 else 0.0, if (o.ok) o.back / 8 else 0.0, me, other, routeCol(r),
                if (o.ok) o.cost else "", if (o.ok) oddWords(o, me, other) else emptyList(),
                if (o.ok) "" else (if (o.state in setOf("skipped", "not_tried")) "–  " else "") + o.why, delta(o.out, w?.first?.out), delta(o.back, w?.first?.back))
            if (o.ok && (o === pick || rows.count { it.ok } == 1)) gigabyteText(p, o.route, o.out, o.back)?.let { Text(it, color = Cream, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp)) }
            if (w != null) {
                val net = w.second.data?.optString("wifi") ?: ""; val mine = e.data?.optString("wifi") ?: ""
                if (net.isNotEmpty() && mine.isNotEmpty() && net != mine) Text("on $net last time", color = Color(0xFFFF8F4D), fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        os.firstOrNull { it.route == "router" && it.ok && it.note.isNotEmpty() }?.let { Text(it.note, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)) }
    }
    val alike = Rows.alike(rows)
    if (fast == null && alike.size > 1) Text("${alike.joinToString(", ") { it.said }}: about the same", color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    e.data?.optString("unclean")?.takeIf { it.isNotEmpty() }?.let { Text("Not measured cleanly: $it. These numbers aren't kept.", color = Color(0xFFFF8F4D), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
    if (canCompare) Text((if (cmp) "▾" else "▸") + "  Compare with the last test", color = TextHi, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 13.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surface2)
            .clickable { compareOpen.value = !compareOpen.value; Core.ctx.prefs().edit().putBoolean("cmp_open", compareOpen.value).apply() }.padding(horizontal = 12.dp, vertical = 9.dp))
}

/** What a tap on the yellow mark says: each way that wasn't steady, in one sentence. */
fun oddWords(o: Row, me: String, other: String): List<String> = listOfNotNull(
    if (o.oddOut.isNotEmpty()) "$me → $other: ${Copy.words(o.oddOut)}" else null, if (o.oddBack.isNotEmpty()) "$other → $me: ${Copy.words(o.oddBack)}" else null)

/** "A 1 GB file: about 25 s", or both ways when they differ. */
private fun gigabyteText(p: Peer, r: String, out: Double, back: Double): String? {
    val a = com.ashesremain.velox.net.Auto.gigabyte(p, r, out); val b = com.ashesremain.velox.net.Auto.gigabyte(p, r, back)
    fun t(x: Double) = com.ashesremain.velox.net.Auto.time(x)
    return if (a <= 0 && b <= 0) null else if (a <= 0 || b <= 0) "A 1 GB file: about ${t(maxOf(a, b))}" else if (maxOf(a, b) < minOf(a, b) * 1.15) "A 1 GB file: about ${t((a + b) / 2)}" else "A 1 GB file: about ${t(a)}, back ${t(b)}"
}

/** " (+12.3)" against the last test, "" without one or when it's the same. */
private fun delta(v: Double, was: Double?): String { if (was == null || was <= 0) return ""; val d = (v - was) / was; return if (abs(d) <= 0.05) " (same)" else " (${if (d > 0) "+" else "−"}${SpeedState.fmt(abs(v - was) / 8)})" }

/** One route: its sign and name in its colour, and whatever stands under it. The same in the card and in the speed panel. */
@Composable
fun RouteBox(r: String, name: String, dim: Boolean = false, state: @Composable RowScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) {
    val col = routeCol(r); val sh = RoundedCornerShape(14.dp)
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(sh).background(Color(0x26000000)).border(1.dp, col.copy(alpha = if (dim) 0.2f else 0.45f), sh).padding(horizontal = 12.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(routeIcon(r), null, tint = if (dim) col.copy(alpha = 0.6f) else col, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp))
            Text(name, color = if (dim) col.copy(alpha = 0.6f) else col, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            state()
        }
        body()
    }
}
/** One host of a route: who, its marks, and both ways, equally big, the sender first (v0.2.5.6, the owner's wish). */
@Composable
fun HostLines(host: String, marks: List<String>, out: Double, back: Double, me: String, other: String, col: Color, note: String, odd: List<String> = emptyList(), why: String = "", dOut: String = "", dBack: String = "") {
    var said by remember(odd) { mutableStateOf(false) }
    if (host.isNotEmpty() || marks.isNotEmpty()) Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (host.isEmpty()) "" else "${short(host)} hosts", color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        for (m in marks) Text(m, color = col, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp).border(1.dp, col, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
    }
    if (out > 0 || back > 0) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            @Composable fun way(a: String, b: String, v: Double, d: String) = Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${short(a)} → ${short(b)}$d", color = TextLo, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (v > 0) { Text(SpeedState.short(v), color = col, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false); Text(" MB/s", color = col, fontSize = 11.sp, maxLines = 1, softWrap = false) }
                else Text("not measured", color = TextLo, fontSize = 12.5.sp, maxLines = 1, softWrap = false)
            }
            way(me, other, out, dOut); way(other, me, back, dBack)
        }
        // Not steady (v0.2.5.5, the owner's idea): the number always stands there, and a tap on the mark says what happened.
        if (odd.isNotEmpty()) Box(Modifier.padding(start = 4.dp).size(26.dp).clip(CircleShape).clickable { said = !said }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.ErrorOutline, "Why this number isn't 100 % reliable", tint = Yellow, modifier = Modifier.size(16.dp)) }
    }
    if (said) for (l in odd) Text(l, color = Yellow, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
    if (note.isNotEmpty()) Text(note, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 1.dp))
    if (why.isNotEmpty()) Text(why, color = Color(0xFFFF8F80), fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
}

/** The ⋮ on a test's card: its logs are right there. "This test" is the test on the card, also an old one. */
@Composable
private fun TestMenu(e: ResultEvent, p: Peer) {
    var open by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    fun both() = kotlin.concurrent.thread(isDaemon = true) {
        val (f, note) = Logs.collectTest(p, e)
        android.os.Handler(android.os.Looper.getMainLooper()).post { Toast.makeText(ctx, if (f != null) "Logs saved and copied${if (note.isNotEmpty()) " · $note" else ""}" else "Couldn't save the logs", Toast.LENGTH_LONG).show() }
    }
    Box {
        Box(Modifier.size(34.dp).clip(CircleShape).clickable { open = true }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.MoreVert, "More", tint = TextLo, modifier = Modifier.size(19.dp)) }
        VMenu(open, { open = false }) {
            @Composable fun item(t: String, red: Boolean = false, f: () -> Unit) = DropdownMenuItem(text = { Text(t, color = if (red) Red else TextHi) }, onClick = { open = false; f() })
            item("Both logs: this test") { both() }
            HorizontalDivider(color = Line)
            item("Copy result") { copyText(ctx, (listOf(e.title) + e.lines + listOf("", "Full log:") + e.log).joinToString("\n")) }
            item("Delete", red = true) { Core.remove(p, e) }
        }
    }
}

private typealias Toast = android.widget.Toast
