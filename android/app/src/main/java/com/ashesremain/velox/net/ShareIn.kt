package com.ashesremain.velox.net

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Android's Share menu (v0.2.3): files picked in the user's own file manager, then Share → Velox → "Send to". Android's
 * permission to read shared files belongs to whoever received them, so the running service gets it too: closing Velox's
 * screen in the middle of a transfer doesn't take the files away.
 */
object ShareIn {
    class Shared(val uris: List<Uri>, val text: String) { @Volatile var count = uris.size; @Volatile var bytes = -1L; @Volatile var first = "" }
    val now = MutableStateFlow<Shared?>(null)

    @Suppress("DEPRECATION")
    fun take(ctx: Context, i: Intent?): Boolean {
        if (i == null || (i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_SEND_MULTIPLE)) return false
        // Opened again from the recent apps: the same share, long done.
        if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        val uris = try {
            if (i.action == Intent.ACTION_SEND_MULTIPLE) i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: arrayListOf()
            else listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        } catch (_: Exception) { emptyList<Uri>() }.filter { it.scheme == "content" || it.scheme == "file" }
            // Never Velox's own private files (another app could name them here).
            .filter { !(it.scheme == "content" && it.authority == ctx.packageName + ".files") && !(it.scheme == "file" && (it.path ?: "").contains("/data/")) }
        val text = if (uris.isEmpty()) i.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: "" else ""
        i.action = Intent.ACTION_MAIN       // used once
        if (uris.isEmpty() && text.isEmpty()) return false
        if (uris.isNotEmpty()) try {
            val clip = ClipData.newRawUri("Velox", uris[0]); for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
            val s = Intent(ctx, com.ashesremain.velox.VeloxService::class.java).setAction("hold").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            s.clipData = clip
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(s) else ctx.startService(s)
        } catch (e: Exception) { Dbg.log("share", "keeping the permission: ${e.message}") }
        val sh = Shared(uris, text)
        Dbg.log("share", if (uris.isEmpty()) "a text from another app" else "${uris.size} file(s) from another app")
        now.value = sh
        if (uris.isNotEmpty()) kotlin.concurrent.thread(isDaemon = true) {
            var b = 0L; var n = 0
            for (u in uris) try {
                ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) { if (n == 0) sh.first = c.getString(0) ?: ""; b += c.getLong(1) }
                }
                n++
            } catch (_: Exception) {}
            sh.bytes = b; Core.tick.value = now()
        }
        return true
    }

    /** [Send]: the same pick as in the chat, then the files. */
    fun send(p: Peer, sh: Shared, route: String) = kotlin.concurrent.thread(isDaemon = true) {
        if (sh.text.isNotEmpty()) { Core.sendText(p, sh.text); return@thread }
        PhoneSwitch.pickOnly(p, route)
        val items = Platform.fromUris(sh.uris)
        if (items.isEmpty()) { p.add(InfoEvent("Android didn't let Velox read the shared files. Share them again, or use Files in this chat")); return@thread }
        Sender.enqueue(p, if (items.size == 1) items[0].path else batchTitle(items.map { it.path }), items)
    }
}
