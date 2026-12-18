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
    fun collectBoth(p: Peer): File? {
        val f = CompletableFuture<org.json.JSONObject>()
        Core.pending["log:" + p.id] = f
        val theirs = try {
            if (Core.send(p, Proto.obj("t" to "log_req"))) f.get(8, TimeUnit.SECONDS).optString("text") else "(${p.name} isn't connected)"
        } catch (_: Exception) { "(${p.name} didn't answer)" } finally { Core.pending.remove("log:" + p.id) }
        val text = "===== ${Core.myName} =====\n${Dbg.text()}\n\n===== ${p.name} =====\n$theirs\n"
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
                val v = a.getJSONObject(i).optString("tag_name").removePrefix("v").substringBefore("-")
                if (newerThan(v, best ?: Proto.VERSION)) best = v
            }
            newer.value = best
            Dbg.log("update", "latest on GitHub: ${best ?: "this one"}")
        } catch (e: Exception) { Dbg.log("update", "check failed: ${e.message}") }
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
