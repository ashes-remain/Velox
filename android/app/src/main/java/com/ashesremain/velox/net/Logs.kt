package com.ashesremain.velox.net

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** "Collect both logs" and the update check. */
object Logs {
    /**
     * Gets the other device's debug log, puts it after this one's in one file (Download/Velox) and on the
     * clipboard, ready to share. Null if nothing could be written.
     */
    const val DIVIDER = "━━━━━━"

    /** The four entries of the one log menu (v0.2.4), the same in the chat's ⋮ and in the speed test, on phone and PC. */
    val KINDS = listOf("hour2" to "Collect both: last hour", "all" to "Both logs: everything", "hour" to "All logs: last hour", "half" to "All logs: last 12 hours")

    /**
     * This phone's part. With [p]: only lines about the two (and about this phone itself); lines with other devices are
     * left out and counted. A line Velox can't place stays in.
     */
    fun part(kind: String, p: Peer?): String {
        try { Battery.sofar() } catch (_: Throwable) {}
        val all = Dbg.all(); val t = now()
        var from = when (kind) { "hour", "hour2" -> t - 3_600_000L; "half" -> t - 12 * 3_600_000L; else -> 0L }
        var l = all
        if (from > 0) {
            // A test that was running at that moment is taken from its beginning.
            all.lastOrNull { it.at in (from - 600_000L)..from && it.text.contains("$DIVIDER Test ") }?.let { d -> if (all.none { it.at in d.at..from && it.text.contains("Done in ") }) from = d.at }
            l = all.filter { it.at >= from }
        }
        // The last hour is this version's only: what an older one wrote says nothing about it.
        if (kind == "hour" || kind == "hour2") l.indexOfLast { it.text.contains("──── Updated from") }.let { if (it > 0) l = l.drop(it) }
        val out = StringBuilder("===== ${Core.myName} =====\n${Dbg.head()}\n")
        var left = HashMap<String, Int>()
        if (p != null) {
            val me = p.id.replace("-", "").take(8); val others = Core.allPeers().filter { it !== p && it.name != p.name && it.name.length > 2 }
            val byId = others.associate { it.id.replace("-", "").take(8) to it.name }
            l = l.filter { x ->
                val who = Dbg.whose(x.text)
                val o = if (who == me || x.text.contains(DIVIDER) || x.text.contains(p.name)) null
                    else if (who.isNotEmpty()) (byId[who] ?: "another device") else others.firstOrNull { x.text.contains(it.name) }?.name
                if (o != null) left.merge(o, 1, Int::plus)
                o == null
            }
        }
        if (left.isNotEmpty()) out.append("Left out: ${left.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.value} line${if (it.value == 1) "" else "s"} with ${it.key}" }}\n")
        if (kind == "half") out.append(Battery.table(l.map { it.text }))
        out.append("\n")
        val i = l.indexOfLast { it.text.contains("$DIVIDER Test ") }
        // With a PC, what Velox keeps under "direct" is a phone's hotspot (v0.2.5.6).
        val pcs = Core.allPeers().filter { it.plat == "windows" }.map { it.id.replace("-", "").take(8) }.toSet()
        val rs = LiveTest.routesOf(l.map { it.text }).let { rs -> var real = false      // only the real Wi-Fi Direct (Wfd) is called that with a PC
            rs.mapIndexed { n, r -> val x = l[n].text
                if (x.contains("Route ") && step.containsMatchIn(x)) real = x.contains(": Wi-Fi Direct") else if (x.contains("Done in ") || x.contains("the test ended")) real = false
                if (x.contains("[wfd]")) "direct" else if (r == "direct" && (Dbg.whose(x) in pcs || p?.plat == "windows")) (if (real || x.contains("Wi-Fi Direct (") || x.contains("on Wi-Fi Direct")) "direct" else "hotspot") else r } }
        for ((n, x) in l.withIndex()) out.append(tag(Dbg.plain(x.text), rs[n])).append(if (n == i) " (newest)\n" else "\n")
        if (l.isEmpty()) out.append("(nothing in that time)\n")
        return out.toString()
    }
    private val step = Regex("Route \\d+/\\d+: ")
    /** "[Router]", "[Direct]" or "[Hotspot]" after a line's time, so plain-text logs scan like the colours. */
    private fun tag(l: String, r: String): String {
        val t = when (r) { "router" -> "[Router] "; "direct" -> "[Direct] "; "hotspot" -> "[Hotspot] "; Wfd.KEY -> "[Wi-Fi Direct] "; else -> "" }
        if (t.isEmpty() || l.contains(DIVIDER)) return l
        // After the time, wherever it is (yesterday's lines start with a date); header lines have no time and get no tag.
        val m = stampRe.find(l) ?: return l
        return l.substring(0, m.range.last + 1) + t + l.substring(m.range.last + 1)
    }

    private val stampRe = Regex("^(?:\\d{8} )?\\d\\d:\\d\\d:\\d\\d\\.\\d{3} ")

    /** Only the test that ended at [at] ("" if this log doesn't have it any more). */
    private fun around(log: String, at: Long): String {
        val lines = log.split('\n')
        val day = SimpleDateFormat("yyyyMMdd", Locale.US); val full = SimpleDateFormat("yyyyMMdd HH:mm:ss", Locale.US)
        val re = Regex("^(?:(\\d{8}) )?(\\d\\d:\\d\\d:\\d\\d)")
        var best = -1; var near = 12 * 60_000L          // a test's card comes up to some 10 minutes after its first line
        for ((i, l) in lines.withIndex()) {
            if (!l.contains("$DIVIDER Test ")) continue
            val m = re.find(l) ?: continue
            val t = try { full.parse("${m.groupValues[1].ifEmpty { day.format(Date()) }} ${m.groupValues[2]}")!!.time } catch (_: Exception) { continue }
            if (at - t >= -20_000 && at - t < near) { near = at - t; best = i }
        }
        if (best < 0) return ""
        val end = (best + 1 until lines.size).firstOrNull { lines[it].contains("$DIVIDER Test ") } ?: minOf(lines.size, best + 400)
        return lines.subList(best, end).let { a -> val rs = LiveTest.routesOf(a); a.mapIndexed { n, x -> tag(x, rs[n]) }.joinToString("\n") }
    }

    /** The test on one card, from both devices' logs; the log saved with the card when it's gone there. */
    fun collectTest(p: Peer, e: ResultEvent): Pair<File?, String> {
        val mine = around(Dbg.all().joinToString("\n") { Dbg.plain(it.text) }, e.time); val raw = theirs(p, "all"); val th = if (raw.startsWith("(")) raw else around(raw, e.time)
        if (mine.isEmpty() && (th.isEmpty() || th.startsWith("(")))
            return save("===== ${Core.myName}, saved with the card =====\n${(listOf(e.title) + e.lines + "" + e.log).joinToString("\n")}\n", p.name, test = e.title) to "that test isn't in the logs any more: the one saved with the card was used"
        return save("===== ${Core.myName} =====\n${mine.ifEmpty { "(that test isn't in this log any more)" }}\n\n===== ${p.name} =====\n${th.ifEmpty { "(that test isn't in this log any more)" }}\n", p.name, test = "test") to if (th.startsWith("(")) th.trim('(', ')') else ""
    }

    /** The other device's part, already sorted there; it may be between two networks right now, so up to 20 s for the connection. */
    private fun theirs(p: Peer, kind: String, wait: Long = 20_000): String {
        if (p.control == null && !Core.awaitControl(p, wait)) return "(${p.name} isn't connected)"
        if (p.control?.trusted == false) return "(${p.name} isn't accepted on this phone: send it something first)"
        if (p.control?.gate != "open") return "(${p.name} hasn't accepted this phone yet)"
        val f = CompletableFuture<org.json.JSONObject>()
        Core.pending["log:" + p.id] = f
        return try {
            if (!Core.send(p, Proto.obj("t" to "log_req", "kind" to kind, "save" to false))) "(${p.name} isn't connected)"
            else f.get(12, TimeUnit.SECONDS).let { j -> j.optString("text").let { if (j.optInt("v") >= 2) it else "===== ${p.name} (an older Velox: it sends everything) =====\n$it" } }
        } catch (_: Exception) { "(${p.name} didn't answer)" } finally { Core.pending.remove("log:" + p.id) }
    }

    /** One entry of the menu. "Both": this phone and [p]. "All": this phone and every device that's connected. */
    fun collect(kind: String, p: Peer?): File? {
        val both = kind == "hour2" || kind == "all"
        val sb = StringBuilder(part(kind, if (both) p else null))
        if (both && p != null) { sb.append("\n").append(theirs(p, if (kind == "hour2" && !p.lanes) "hour" else kind).let { if (it.startsWith("(")) "===== ${p.name} =====\n$it\n" else it }) }
        else for (q in Core.peers.value.filter { it.control != null || it === p }) sb.append("\n").append(theirs(q, kind, 5_000).let { if (it.startsWith("(")) "===== ${q.name} =====\n$it\n" else it })
        val n = Core.peers.value.count { it.control != null || it === p }
        return save(sb.toString(), if (both) p?.name else if (n == 1 && !both) Core.peers.value.first { it.control != null || it === p }.name else null, n)
    }
    /** The other device asks for this phone's part. */
    fun answer(cc: ControlConn, p: Peer, j: org.json.JSONObject) {
        // "new" is an older Velox's "new since last time": it gets the last hour (v0.2.5).
        val kind = j.optString("kind").ifEmpty { "all" }.let { if (it == "new") "hour2" else it }
        cc.send(Proto.obj("t" to "log_resp", "v" to 2, "text" to part(kind, if (kind == "hour2" || kind == "all") p else null)))
        Dbg.log("logs", "sent this phone's log to ${p.name} ($kind)")
    }

    /**
     * What a log's file is called (v0.2.5.2, the owner's rule): the time it was taken, the two devices, what's in it, Velox last.
     * No spaces: dots, a dash between the parts, a plus between things that belong together. [test]: the log of one test.
     */
    fun nameOf(text: String, me: String, other: String?, others: Int, test: String?, at: Date = Date()): Pair<String, String> {
        fun clean(s: String) = s.replace(Regex("[\\s\\-+/\\\\:*?\"<>|']+"), ".").replace(Regex("[^\\p{L}\\p{N}._()]"), "").replace(Regex("\\.{2,}"), ".").trim('.').take(20).trimEnd('.').ifEmpty { "device" }
        fun f(p: String) = SimpleDateFormat(p, Locale.US).format(at)
        fun n(k: Int, w: String) = "$k.$w${if (k == 1) "" else "s"}"
        val parts = text.split(Regex("(?m)^===== ")).filter { it.isNotBlank() }; val mine = parts.firstOrNull() ?: ""; val lines = mine.lines()
        val tests = lines.count { it.contains("$DIVIDER Test ") }
        val files = lines.sumOf { l -> Regex("\\[xfer] (?:Received|Sent) (\\d+) files? ").find(l)?.takeIf { !Regex("velox-logs-|-Velox\\.\\d|Velox-\\d").containsMatchIn(l) }?.groupValues?.get(1)?.toInt() ?: 0 }
        val broke = lines.count { Regex("link( with .+)? broke at ").containsMatchIn(it) }
        val what = if (test != null) Regex("$DIVIDER (Test \\d+) · [\\d:]+ · (.+?) $DIVIDER").find(text)?.let { clean("${it.groupValues[1]} ${it.groupValues[2]}") } ?: "1.test"
            else listOfNotNull(if (tests > 0) n(tests, "test") else null, if (files > 0) n(files, "file") else null, if (broke > 0) "$broke.broke.off" else null).joinToString("+").ifEmpty { "no.tests.or.files" }
        val vers = parts.mapNotNull { Regex("(?m)^Velox (\\d+(?:\\.\\d+)+)").find(it)?.groupValues?.get(1) }.ifEmpty { listOf(Proto.VERSION) }.distinct()
        val who = clean(me) + (if (other != null) "+" + clean(other) else if (others > 0) "+${n(others, "other")}" else "")
        val stamps = lines.mapNotNull { Regex("^(?:\\d{8} )?(\\d\\d:\\d\\d):\\d\\d\\.\\d{3} ").find(it)?.groupValues?.get(1) }
        val head = "Velox log · taken ${f("d MMM yyyy, HH:mm")} · $me" + (if (other != null) " and $other" else if (others > 0) " and $others other${if (others == 1) "" else "s"}" else "") + " · ${what.replace("+", ", ").replace('.', ' ')}" +
            (if (stamps.isNotEmpty()) " · from ${stamps.first()} to ${stamps.last()}" else "") + " · Velox ${vers.joinToString(" and ")}"
        return "${f("HH.mm.dd.MMM")}-$who-$what-Velox.${vers.joinToString("+")}" to head
    }
    /** Velox's own logs, under the old name or the new one. */
    fun isLog(name: String) = name.startsWith("velox-logs-") || Regex("^\\d\\d\\.\\d\\d\\.\\d\\d\\.\\w{3}-.*-Velox\\.[\\d.+]+\\.txt$").matches(name)

    /** Android is told about a file Velox wrote (v0.2.5.2): without it Google Files showed it only after a restart. */
    fun tell(f: File) { try { android.media.MediaScannerConnection.scanFile(Core.ctx, arrayOf(f.path), null, null) } catch (e: Exception) { Dbg.log("logs", "Android wasn't told about ${f.name}: ${e.message}") } }

    private fun save(body: String, other: String?, others: Int = 0, test: String? = null): File? {
        val (base, head) = nameOf(body, Core.myName, other, others, test); val text = head + "\n\n" + body
        try {
            val cm = Core.ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            android.os.Handler(android.os.Looper.getMainLooper()).post { try { cm.setPrimaryClip(ClipData.newPlainText("Velox logs", text)) } catch (e: Throwable) { Dbg.log("logs", "too long to copy (${text.length} characters), it's in the file") } }
        } catch (_: Exception) {}
        return try {
            val dir = Platform.receiveRoot().also { it.mkdirs() }
            var f = File(dir, "$base.txt"); var k = 2
            while (f.exists()) f = File(dir, "$base.${k++}.txt")
            f.also { it.writeText(text); tell(it) }
        } catch (e: Exception) { Dbg.log("logs", e.message ?: ""); null }
    }

    /** A newer Velox on GitHub ("0.1.14"), or null. Checked once a start, quietly. */
    val newer = MutableStateFlow<String?>(null)
    /** The first lines of its release notes. */
    val newerNotes = MutableStateFlow<List<String>>(emptyList())
    /** "Later" on the update card: this version stays out of sight until Velox is opened again. */
    val later = MutableStateFlow("")
    /** What the update is doing right now ("Downloading… 43 %"). */
    val updating = MutableStateFlow("")

    /** "What's new" from the release feed: the first list items of the newest release. */
    private fun notesOf(xml: String, tag: String): List<String> = try {
        val entry = xml.split("<entry>").firstOrNull { it.contains("/releases/tag/$tag\"") } ?: ""
        val html = Regex("<content[^>]*>(.*?)</content>", RegexOption.DOT_MATCHES_ALL).find(entry)?.groupValues?.get(1) ?: ""
        fun un(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        val body = un(html)
        val from = body.indexOf("Done").coerceAtLeast(0)
        Regex("<li>(.*?)</li>", RegexOption.DOT_MATCHES_ALL).findAll(body.substring(from)).map { un(it.groupValues[1].replace(Regex("<[^>]+>"), "")).trim().replace(Regex("\\s+"), " ") }
            .filter { it.length > 3 }.take(4).toList()
    } catch (_: Exception) { emptyList() }

    @Volatile private var ready: File? = null
    /** How far the download is (-1: none running). */
    val percent = MutableStateFlow(-1)
    /** Android doesn't let Velox install apps yet. */
    val blocked = MutableStateFlow(false)
    /** The update from here didn't work: the page with the file is offered. */
    val failed = MutableStateFlow(false)
    @Volatile private var cancelled = false
    @Volatile private var openWhenBack = false
    fun cancelUpdate() { cancelled = true }
    fun isReady(v: String) = ready?.let { it.exists() && it.name.contains(v) } == true

    private fun certs(pi: android.content.pm.PackageInfo?): Set<String> = try {
        @Suppress("DEPRECATION")
        ((if (android.os.Build.VERSION.SDK_INT >= 28) pi?.signingInfo?.apkContentsSigners else null)?.takeIf { it.isNotEmpty() } ?: pi?.signatures)?.map { it.toCharsString() }?.toSet() ?: emptySet()
    } catch (_: Exception) { emptySet() }

    /** Is [f] really a newer Velox, signed with Velox's own key? The reason if not (v0.2.3: looked at before the installer opens). */
    fun wrongWith(f: File): String? {
        val pm = Core.ctx.packageManager
        @Suppress("DEPRECATION") val fl = if (android.os.Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES or android.content.pm.PackageManager.GET_SIGNATURES else android.content.pm.PackageManager.GET_SIGNATURES
        val a = try { pm.getPackageArchiveInfo(f.path, fl) } catch (_: Exception) { null } ?: return "it isn't a complete app file"
        if (a.packageName != Core.ctx.packageName) return "it's another app (${a.packageName})"
        val mine = certs(try { pm.getPackageInfo(Core.ctx.packageName, fl) } catch (_: Exception) { null }); val its = certs(a)
        // Android 9 and 10 say nothing about a file when asked for the new kind only (v0.2.5). No answer isn't a wrong key:
        // Android's own installer compares the keys once more, and never replaces Velox with somebody else's.
        if (its.isEmpty() || mine.isEmpty()) Dbg.log("update", "Android doesn't say who signed ${f.name}: its installer checks it")
        else if (its != mine) return "it isn't signed with Velox's own key"
        val mineNo = try { code(pm.getPackageInfo(Core.ctx.packageName, 0)) } catch (_: Exception) { 0L }
        return tooOld(a.versionName ?: "", code(a), Proto.VERSION, mineNo)
    }

    @Suppress("DEPRECATION") private fun code(i: android.content.pm.PackageInfo): Long = if (android.os.Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()
    /** Name and number both have to be newer (v0.2.5.5): Android refuses a file whose number isn't, whatever it calls itself. */
    fun tooOld(name: String, no: Long, mine: String, mineNo: Long): String? {
        val v = name.trim().substringBefore("-")
        if (!Regex("[0-9]+([.][0-9]+)+").matches(v)) return "it doesn't say which version it is"
        return if (!newerThan(v, mine) || no <= mineNo) "it's version $name, not newer than this one" else null
    }
    /** Is [f] a Velox by its own word (its package name)? Other apps' files are none of Velox's business. */
    private fun isVelox(f: File): Boolean = try { Core.ctx.packageManager.getPackageArchiveInfo(f.path, 0)?.packageName == Core.ctx.packageName } catch (_: Exception) { false }

    /** GitHub's own SHA-256 and size of a release file ("" and 0 when they can't be read). */
    private fun digest(tag: String, name: String): Pair<String, Long> = try {
        val c = URL("https://api.github.com/repos/ashes-remain/Velox/releases/tags/$tag").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        val a = org.json.JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("assets")
        (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("name") == name }?.let { it.optString("digest").removePrefix("sha256:").lowercase() to it.optLong("size") } ?: ("" to 0L)
    } catch (e: Exception) { Dbg.log("update", "GitHub's checksum: ${e.message}"); "" to 0L }
    private fun sha(f: File): String {
        val d = java.security.MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 18)
        f.inputStream().use { while (true) { val n = it.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * [Update now] / [Install now] (v0.2.3): a file that's already here and right is used, never downloaded twice; an
     * unfinished one goes on where it stopped. Android's permission to install is asked while it downloads.
     */
    fun updateNow(ctx: Context) {
        val url = apkUrl ?: run { openReleasesPage(ctx); return }
        ready?.takeIf { it.exists() }?.let { install(ctx, it); return }
        if (percent.value >= 0) return
        cancelled = false; percent.value = 0; updating.value = "Checking…"; failed.value = false
        kotlin.concurrent.thread(isDaemon = true) {
            try {
                val name = url.substringAfterLast('/'); val tag = url.substringBeforeLast('/').substringAfterLast('/')
                val dir = Platform.receiveRoot().also { it.mkdirs() }
                val f = File(dir, name); val part = File(dir, "$name.part")
                if (f.exists() && wrongWith(f) == null) Dbg.log("update", "$name is already here and right: no download")
                else {
                    if (!allowed(ctx)) android.os.Handler(android.os.Looper.getMainLooper()).post { askInstallPermission(ctx) }
                    val (want, size) = digest(tag, name)
                    for (round in 0..1) {
                        var have = if (round == 0 && want.isNotEmpty() && part.exists()) part.length() else 0L
                        if (size > 0 && have >= size) have = 0
                        val c = URL(url).openConnection() as HttpURLConnection
                        c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = true
                        if (have > 0) { c.setRequestProperty("Range", "bytes=$have-"); Dbg.log("update", "going on at ${Platform.size(have)}") }
                        if (c.responseCode !in listOf(200, 206)) throw IllegalStateException("GitHub answered ${c.responseCode}")
                        if (c.responseCode == 200) have = 0
                        val total = if (size > 0) size else have + c.contentLengthLong.coerceAtLeast(0); var got = have; val t0 = now()
                        c.inputStream.use { i -> java.io.FileOutputStream(part, have > 0).use { o ->
                            val b = ByteArray(128 shl 10)
                            while (true) {
                                if (cancelled) throw java.util.concurrent.CancellationException()
                                val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n
                                if (total > 0) percent.value = (got * 100 / total).toInt().coerceIn(0, 100)
                                updating.value = "${percent.value} % · ${Platform.size(got)}${if (total > 0) " of ${Platform.size(total)}" else ""} · ${SpeedState.fmt((got - have) / 1e6 / maxOf(0.5, (now() - t0) / 1000.0))} MB/s"
                            }
                        } }
                        if ((total <= 0 || got == total) && (want.isEmpty() || sha(part) == want)) break
                        part.delete()
                        if (round == 1) throw IllegalStateException("the file isn't the one GitHub published, so it wasn't kept")
                        Dbg.log("update", "the file wasn't right: once more from the start")
                    }
                    f.delete(); if (!part.renameTo(f)) throw IllegalStateException("couldn't save it"); tell(f)
                    wrongWith(f)?.let { w -> f.delete(); Dbg.log("update", "$name was downloaded, but $w"); updating.value = "Downloaded, but not installed: $w."; failed.value = true; return@thread }
                    Dbg.log("update", "$name is here and right")
                }
                ready = f
                install(ctx, f)
            } catch (_: java.util.concurrent.CancellationException) { updating.value = ""; Dbg.log("update", "stopped by you (it goes on from there next time)") }
            catch (e: Exception) { Dbg.log("update", "update: ${e.message}"); updating.value = "Couldn't download it (${e.message}). Tap Update now to try again."; failed.value = true }
            finally { percent.value = -1 }
        }
    }

    /** A Velox came from [p]. [asked]: you asked this very device for it, then it counts as downloaded, once it's looked at. */
    fun received(f: File, p: Peer, asked: Boolean) {
        val w = wrongWith(f) ?: if (!Trust.accepted(p)) "${p.name} isn't accepted here" else null
        Dbg.log("update", "${f.name} from ${p.name} (${if (asked) "asked for" else "not asked for"}): ${w ?: "right"}")
        if (w != null) { p.add(InfoEvent("${f.name} can't be used as an update: $w")); if (asked) updating.value = "${f.name} wasn't opened: $w"; return }
        if (!asked) { p.add(InfoEvent("${f.name} is a newer Velox. Open it here when you want to update")); return }
        ready = f
        if (Alerts.foreground) install(Core.ctx, f) else { openWhenBack = true; updating.value = "Downloaded. Tap Install when Android asks." }
    }

    private fun allowed(ctx: Context) = android.os.Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()
    fun askInstallPermission(ctx: Context) {
        blocked.value = true
        try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName)).fresh()) } catch (_: Exception) {}
    }

    /** An .apk opened from a chat. Null: Android's installer is on its way. */
    fun openApk(ctx: Context, path: String): String? {
        val pr = Core.ctx.prefs()
        // Something that says it's Velox gets Velox's own check first (v0.2.5.5), however it came here.
        val f = File(path)
        if (!path.startsWith("content://") && (isVelox(f) || f.name.startsWith("Velox", true))) wrongWith(f)?.let { Dbg.log("update", "${f.name} opened from the chat: not opened, $it"); return "Not opened: $it" }
        if (!allowed(ctx)) {
            pr.edit().putString("apk_wait", path).putLong("apk_wait_at", now()).apply()
            askInstallPermission(ctx)
            return "Allow Velox to install apps, then come back: it goes on by itself"
        }
        pr.edit().remove("apk_wait").apply()
        return try {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(Platform.uriFor(path), "application/vnd.android.package-archive")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: Exception) { Dbg.log("open", "installer: ${e.message}"); "Android's installer didn't open; use Show in folder" }
    }

    /** Back in Velox: allowed meanwhile and the file is here → the installer opens by itself, no second tap. */
    fun onResumed(ctx: Context) {
        val ok = allowed(ctx); if (ok) blocked.value = false
        val pr = Core.ctx.prefs()
        pr.getString("apk_wait", null)?.let { path ->
            pr.edit().remove("apk_wait").apply()          // once: not allowed, or too late → nothing opens
            if (ok && now() - pr.getLong("apk_wait_at", 0) < 5 * 60_000L) { openWhenBack = false; openApk(ctx, path); return }
        }
        val f = ready
        if (openWhenBack && ok && f != null && f.exists()) { openWhenBack = false; install(ctx, f) }
    }

    /** Opens Android's installer for a checked .apk. */
    fun install(ctx: Context, f: File) {
        if (!allowed(ctx)) {
            openWhenBack = true; blocked.value = true
            updating.value = "Downloaded. Allow Velox to install apps, then come back: it goes on by itself"
            return
        }
        blocked.value = false
        try {
            updating.value = "Downloaded. Tap Install when Android asks."
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { Dbg.log("update", "installer: ${e.message}"); updating.value = "Open ${f.name} in Download/Velox to install it" }
    }

    /** Older Velox downloads in Velox's own folder (never a newer one). */
    fun oldDownloads(): List<File> = try {
        val re = Regex("^Velox-(\\d+(?:\\.\\d+)+)[^/]*\\.apk(\\.part)?$")
        Platform.receiveRoot().listFiles()?.filter { f -> re.find(f.name)?.let { !newerThan(it.groupValues[1], Proto.VERSION) } == true } ?: emptyList()
    } catch (_: Exception) { emptyList() }

    /**
     * v0.2.0: GitHub's public release feed (not the API: its ~60 checks an hour are shared by every device on one
     * connection). The newest release always wins; the file's address is built from the fixed file names.
     */
    fun checkUpdate() = kotlin.concurrent.thread(isDaemon = true) {
        Thread.sleep(3000)
        while (true) { checkOnce(); Thread.sleep(12 * 3_600_000L) }
    }

    private fun checkOnce() {
        try {
            val c = URL("https://github.com/ashes-remain/Velox/releases.atom").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            val xml = c.inputStream.bufferedReader().readText()
            val tags = Regex("/releases/tag/(v[0-9][^\"<>/]*)").findAll(xml).map { it.groupValues[1] }.distinct().toList()
            val newest = tags.maxWithOrNull { a, b -> if (newerThan(ver(a), ver(b))) 1 else if (newerThan(ver(b), ver(a))) -1 else 0 }
            if (newest != null && newerThan(ver(newest), Proto.VERSION)) {
                newer.value = ver(newest)
                newerNotes.value = notesOf(xml, newest)
                // Once per version, a silent notification too.
                val pr = Core.ctx.prefs()
                if (pr.getString("upd_told", "") != ver(newest)) { pr.edit().putString("upd_told", ver(newest)).apply(); Alerts.updateOut(ver(newest)) }
                apkUrl = "https://github.com/ashes-remain/Velox/releases/download/$newest/Velox-${newest.removePrefix("v")}.apk"
                // Downloaded earlier and still right: [Install now], also after closing Velox.
                File(Platform.receiveRoot(), "Velox-${newest.removePrefix("v")}.apk").takeIf { it.exists() && wrongWith(it) == null }?.let { ready = it; updating.value = "Velox ${ver(newest)} is downloaded" }
            } else newer.value = null
            Dbg.log("update", "newest on GitHub: ${newest ?: "?"}${if (newer.value == null) " (this one or older)" else ""}")
        } catch (e: Exception) { Dbg.log("update", "check failed: ${e.message}") }
    }

    /** "v0.2.0-beta" → "0.2.0". */
    fun ver(tag: String) = tag.removePrefix("v").substringBefore("-")

    /** The newer release's .apk on GitHub (the file itself, not the page). */
    @Volatile var apkUrl: String? = null

    fun openReleasesPage(ctx: Context) {
        try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/ashes-remain/Velox/releases")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    /** "0.1.14" > "0.1.13" (numbers compared, not text). */
    fun newerThan(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
}
