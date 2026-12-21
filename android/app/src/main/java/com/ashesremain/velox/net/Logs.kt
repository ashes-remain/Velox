package com.ashesremain.velox.net

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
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
        if (t.isEmpty() || l.length < 13 || l.contains(DIVIDER)) return l
        return l.substring(0, 13) + t + l.substring(13)
    }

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

    fun checkUpdate() = kotlin.concurrent.thread(isDaemon = true) {
        try {
            Thread.sleep(5000)
            val c = URL("https://api.github.com/repos/ashes-remain/Velox/releases?per_page=5").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            val a = JSONArray(c.inputStream.bufferedReader().readText())
            var best: String? = null
            for (i in 0 until a.length()) {
                val r = a.getJSONObject(i)
                val v = r.optString("tag_name").removePrefix("v").substringBefore("-")
                if (newerThan(v, best ?: Proto.VERSION)) {
                    best = v
                    val assets = r.optJSONArray("assets")
                    if (assets != null) for (k in 0 until assets.length()) assets.getJSONObject(k).let { if (it.optString("name").endsWith(".apk")) apkUrl = it.optString("browser_download_url") }
                }
            }
            newer.value = best
            Dbg.log("update", "latest on GitHub: ${best ?: "this one"}")
        } catch (e: Exception) { Dbg.log("update", "check failed: ${e.message}") }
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
