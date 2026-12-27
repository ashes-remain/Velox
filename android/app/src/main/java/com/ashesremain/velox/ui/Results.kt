package com.ashesremain.velox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
    val win = rs.filter { it.optBoolean("ok") }.let { ok -> ok.firstOrNull { it.optString("route") == e.data?.optString("take") } ?: ok.maxByOrNull { FastMetric.score(it.optDouble("out"), it.optDouble("in")) } }
    if (!latest && !open) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(Modifier.clip(RoundedCornerShape(16.dp)).acrylic(RoundedCornerShape(16.dp)).clickable { open = true }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (win != null) routeIcon(win.optString("route")) else Icons.Filled.Speed, null, tint = if (win != null) routeCol(win.optString("route")) else Yellow, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (win == null) "${e.title} · ${dayFmt.format(Date(e.time))}"
                    else "${Proto.routeLabel(win.optString("route"))}  ${SpeedState.fmt(win.optDouble("out") / 8)} / ${SpeedState.fmt(win.optDouble("in") / 8)} MB/s · ${dayFmt.format(Date(e.time))} · ${if (rs.size > 1) "all routes" else "one route"}",
                    color = Color(0xFFE6DDD6), fontSize = 12.sp, maxLines = 2)
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().widthIn(max = 520.dp).acrylic(RoundedCornerShape(18.dp)).padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { if (!latest) open = false else log = true }) {
                Text("Speed test", color = Yellow, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                val secs = e.data?.optLong("secs") ?: 0
                Text(dayFmt.format(Date(e.time)) + (if (secs > 0) " · took ${SpeedState.dur(secs * 1000)}" else "") + if (latest) " · tap for the log" else " · tap to make it small", color = TextLo, fontSize = 11.sp)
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
    // The last test before this one that measured the same route.
    fun was(o: JSONObject): Pair<JSONObject, ResultEvent>? {
        for (t in tests.takeWhile { it !== e }.asReversed()) routesOf(t).firstOrNull { it.optString("route") == o.optString("route") && it.optBoolean("ok") }?.let { return it to t }
        return null
    }
    val canCompare = remember(e, tests) { rs.any { it.optBoolean("ok") && was(it) != null } }
    val cmp = compareOpen.value && canCompare
    var top = rs.maxOfOrNull { maxOf(it.optDouble("out", 0.0), it.optDouble("in", 0.0)) } ?: 1.0
    if (cmp) for (o in rs) was(o)?.first?.let { top = maxOf(top, it.optDouble("out", 0.0), it.optDouble("in", 0.0)) }
    if (top <= 0) top = 1.0
    val me = short(Core.myName); val other = short(p.name)
    e.data?.optString("line")?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Yellow, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
    for (o in rs) {
        val r = o.optString("route"); val ok = o.optBoolean("ok"); val host = o.optString("host"); val w = if (cmp && ok) was(o) else null
        Row(Modifier.padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(routeIcon(r), null, tint = routeCol(r), modifier = Modifier.size(17.dp)); Spacer(Modifier.width(7.dp))
            Text(routeName(r), color = TextHi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                if (ok && host.isNotEmpty()) Text("${short(host)} hosts", color = Color(0xFFC9BDB7), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Surface2).padding(horizontal = 7.dp, vertical = 2.dp))
            }
            if (r == e.data?.optString("winner") && r.isNotEmpty()) Text("FASTEST", color = Yellow, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
            else if (ok && r == e.data?.optString("take") && rs.size > 1) Text("AUTO'S PICK", color = Yellow, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
        }
        if (ok) {
            Bar("$me → $other", o.optDouble("out", 0.0), w?.first?.optDouble("out", 0.0) ?: 0.0, top, routeCol(r), o.optBoolean("about"))
            Bar("$other → $me", o.optDouble("in", 0.0), w?.first?.optDouble("in", 0.0) ?: 0.0, top, routeCol(r), o.optBoolean("about"))
            // What a file gets, with making the link and its slow start (v0.2.5.2): full speed alone promises too much.
            gigabyteText(p, r, o.optDouble("out", 0.0), o.optDouble("in", 0.0))?.let { Text(it, color = Cream, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp)) }
        }
        val ways = o.optJSONArray("ways")
        var said = false
        if (ways != null) for (i in 0 until ways.length()) {
            val x = ways.getJSONObject(i)
            if (ok && x.optString("host") == host) continue
            Text((if (x.optString("state") == "not_tried") "–  " else "") + "${short(x.optString("host"))} hosts: " + if (x.optBoolean("ok")) "${SpeedState.fmt(x.optDouble("out") / 8)} / ${SpeedState.fmt(x.optDouble("in") / 8)} MB/s" + (if (x.optBoolean("tap")) ", but only with a tap" else "") else x.optString("why").ifEmpty { "didn't work" }, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)); said = true
        }
        if (ok) o.optString("note").takeIf { it.isNotEmpty() }?.let { Text(it, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
        else if (!said) Text((if (o.optString("state") in setOf("skipped", "not_tried")) "–  " else "") + o.optString("note").ifEmpty { Outcome.words(o) }, color = TextLo, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        if (w != null) {
            val wh = w.first.optString("host"); val net = w.second.data?.optString("wifi") ?: ""; val mine = e.data?.optString("wifi") ?: ""
            val t = if (wh.isNotEmpty() && host.isNotEmpty() && wh != host) "${short(wh)} hosted last time" else if (net.isNotEmpty() && mine.isNotEmpty() && net != mine) "on $net last time" else ""
            if (t.isNotEmpty()) Text(t, color = Color(0xFFFF8F4D), fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
    if (canCompare) Text((if (cmp) "▾" else "▸") + "  Compare with the last test", color = TextHi, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 13.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surface2)
            .clickable { compareOpen.value = !compareOpen.value; Core.ctx.prefs().edit().putBoolean("cmp_open", compareOpen.value).apply() }.padding(horizontal = 12.dp, vertical = 9.dp))
}

/** "A 1 GB file: about 25 s", or both ways when they differ. */
private fun gigabyteText(p: Peer, r: String, out: Double, back: Double): String? {
    val a = com.ashesremain.velox.net.Auto.gigabyte(p, r, out); val b = com.ashesremain.velox.net.Auto.gigabyte(p, r, back)
    fun t(x: Double) = com.ashesremain.velox.net.Auto.time(x)
    return if (a <= 0 && b <= 0) null else if (a <= 0 || b <= 0) "A 1 GB file: about ${t(maxOf(a, b))}" else if (maxOf(a, b) < minOf(a, b) * 1.15) "A 1 GB file: about ${t((a + b) / 2)}" else "A 1 GB file: about ${t(a)}, back ${t(b)}"
}

@Composable
private fun Bar(name: String, v: Double, was: Double, top: Double, col: Color, about: Boolean = false) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(name, color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (was > 0) {
            val d = (v - was) / was
            Text(if (abs(d) <= 0.05) "same" else (if (d > 0) "+" else "−") + SpeedState.fmt(abs(v - was) / 8), color = if (abs(d) <= 0.05) TextLo else if (d > 0) Green else EmberHot, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
        }
        Text((if (about) "about " else "") + SpeedState.fmt(v / 8), color = TextHi, fontSize = 14.sp, fontWeight = FontWeight.Bold); Text(" MB/s", color = TextLo, fontSize = 11.sp)
    }
    BoxWithConstraints(Modifier.padding(top = 3.dp).fillMaxWidth().height(9.dp)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth((v / top).toFloat().coerceIn(0.015f, 1f)).clip(RoundedCornerShape(5.dp)).background(col))
        if (was > 0) Box(Modifier.offset(x = (maxWidth - 3.dp) * (was / top).toFloat().coerceIn(0f, 1f)).width(3.dp).fillMaxHeight().background(Color.White))
    }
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
