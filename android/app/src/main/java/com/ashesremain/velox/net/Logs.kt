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

    /** Marks the last test in a section "(newest)"; with [latest], keeps only that test onwards. */
    fun sections(log: String, latest: Boolean): String {
        val lines = log.split('\n').toMutableList()
        val last = lines.indexOfLast { it.contains("$DIVIDER Test ") }
        if (last < 0) return lines.joinToString("\n") { tag(it) }
        lines[last] = lines[last].trimEnd() + " (newest)"
        return (if (latest) lines.drop(last) else lines).joinToString("\n") { tag(it) }
    }

    /** "[Router]", "[Direct]" or "[Hotspot]" after a line's time, so plain-text logs scan like the colours. */
    private fun tag(l: String): String {
        val t = when (LiveTest.routeOf(l)) { "router" -> "[Router] "; "direct" -> "[Direct] "; "hotspot" -> "[Hotspot] "; else -> "" }
        if (t.isEmpty() || l.contains(DIVIDER)) return l
        // After the time, wherever it is (yesterday's lines start with a date); header lines have no time and get no tag.
        val m = stampRe.find(l) ?: return l
        return l.substring(0, m.range.last + 1) + t + l.substring(m.range.last + 1)
    }

    private val stampRe = Regex("^(?:\\d{8} )?\\d\\d:\\d\\d:\\d\\d\\.\\d{3} ")

    fun collectBoth(p: Peer, latest: Boolean = false): File? {
        val f = CompletableFuture<org.json.JSONObject>()
        Core.pending["log:" + p.id] = f
        val theirs = try {
            if (Core.send(p, Proto.obj("t" to "log_req"))) f.get(8, TimeUnit.SECONDS).optString("text") else "(${p.name} isn't connected)"
        } catch (_: Exception) { "(${p.name} didn't answer)" } finally { Core.pending.remove("log:" + p.id) }
        val text = "===== ${Core.myName} =====\n${sections(Dbg.text(), latest)}\n\n===== ${p.name} =====\n${sections(theirs, latest)}\n"
        try {
            val cm = Core.ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            android.os.Handler(android.os.Looper.getMainLooper()).post { cm.setPrimaryClip(ClipData.newPlainText("Velox logs", text)) }
        } catch (_: Exception) {}
        return try {
            val dir = Platform.receiveRoot().also { it.mkdirs() }
            val name = "velox-logs-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
            File(dir, name).also { it.writeText(text) }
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
    /** [Update now]: downloads the app and opens Android's installer. Shows how far it is on the card. */
    fun updateNow(ctx: Context) {
        val url = apkUrl ?: run { openReleasesPage(ctx); return }
        if (updating.value.startsWith("Downloading")) return
        ready?.takeIf { it.exists() }?.let { install(ctx, it); return }
        updating.value = "Downloading…"
        kotlin.concurrent.thread(isDaemon = true) {
            try {
                val dir = Platform.receiveRoot().also { it.mkdirs() }
                val f = File(dir, url.substringAfterLast('/')); val part = File(dir, f.name + ".part")
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = true
                if (c.responseCode != 200) throw IllegalStateException("GitHub answered ${c.responseCode}")
                val total = c.contentLengthLong; var got = 0L
                c.inputStream.use { i -> part.outputStream().use { o ->
                    val b = ByteArray(128 shl 10)
                    while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n
                        updating.value = if (total > 0) "Downloading… ${got * 100 / total} %" else "Downloading… ${Platform.size(got)}" }
                } }
                if (total > 0 && got != total) throw IllegalStateException("the download stopped early")
                f.delete(); if (!part.renameTo(f)) throw IllegalStateException("couldn't save it")
                Dbg.log("update", "downloaded ${f.name} (${Platform.size(got)}): opening the installer")
                updating.value = "Downloaded: opening the installer"
                ready = f
                install(ctx, f)
            } catch (e: Exception) { Dbg.log("update", "update: ${e.message}"); updating.value = "Couldn't download it (${e.message}). Tap Update now to try again." }
        }
    }

    /** Opens Android's installer for an .apk (asking for "install unknown apps" first, once). */
    fun install(ctx: Context, f: File) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            updating.value = "Allow Velox to install apps, then tap Update now again"
            try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            return
        }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { Dbg.log("update", "installer: ${e.message}"); updating.value = "Open ${f.name} in Download/Velox to install it" }
    }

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
            } else newer.value = null
            Dbg.log("update", "newest on GitHub: ${newest ?: "?"}${if (newer.value == null) " (this one or older)" else ""}")
        } catch (e: Exception) { Dbg.log("update", "check failed: ${e.message}") }
    }

    /** "v0.2.0-beta" → "0.2.0". */
    fun ver(tag: String) = tag.removePrefix("v").substringBefore("-")

    /** "Collect both logs" on the other device: this device keeps its own copy too. */
    fun saveOwn(p: Peer) {
        try {
            val dir = Platform.receiveRoot().also { it.mkdirs() }
            val name = "velox-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
            File(dir, name).writeText("===== ${Core.myName} (collected by ${p.name}) =====\n${sections(Dbg.text(), false)}\n")
            Dbg.log("logs", "saved this device's log as $name (asked by ${p.name})")
        } catch (e: Exception) { Dbg.log("logs", "save: ${e.message}") }
    }

    /** The newer release's .apk on GitHub (the file itself, not the page). */
    @Volatile var apkUrl: String? = null

    /**
     * Downloads the newer Velox straight into Download/Velox (Android's downloader: a notification shows its progress;
     * tapping it opens the installer). Falls back to the Releases page if there's no file to fetch.
     */
    fun downloadApk(ctx: Context, url: String? = apkUrl) {
        if (url == null) { openReleasesPage(ctx); return }
        try {
            val name = url.substringAfterLast('/')
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
            dm.enqueue(android.app.DownloadManager.Request(android.net.Uri.parse(url))
                .setTitle(name).setDescription("Velox update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, "Velox/$name"))
            android.widget.Toast.makeText(ctx, "Downloading $name into Download/Velox…", android.widget.Toast.LENGTH_SHORT).show()
            Dbg.log("update", "downloading $url")
        } catch (e: Exception) { Dbg.log("update", "download: ${e.message}"); openReleasesPage(ctx) }
    }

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
