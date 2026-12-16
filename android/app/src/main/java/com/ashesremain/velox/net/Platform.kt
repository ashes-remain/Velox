package com.ashesremain.velox.net

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

@Suppress("DEPRECATION")
object Platform {
    fun hasAllFiles(): Boolean = when {
        Build.VERSION.SDK_INT >= 30 -> Environment.isExternalStorageManager()
        else -> Core.ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    /** Download/Velox with all-files access; otherwise the app's own folder. */
    fun receiveRoot(): File =
        if (hasAllFiles()) File(Environment.getExternalStorageDirectory(), "Download/Velox")
        else File(Core.ctx.getExternalFilesDir(null), "Velox")

    fun linkInfo(): JSONObject {
        val o = JSONObject()
        try {
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val i = wm.connectionInfo ?: return o
            if (i.networkId == -1 && i.linkSpeed <= 0) return o
            o.put("linkMbps", i.linkSpeed)
            o.put("freq", i.frequency)
            o.put("band", band(i.frequency))
            if (Build.VERSION.SDK_INT >= 29) { o.put("rxMbps", i.rxLinkSpeedMbps); o.put("txMbps", i.txLinkSpeedMbps) }
            if (Build.VERSION.SDK_INT >= 30) o.put("standard", when (i.wifiStandard) {
                4 -> "Wi-Fi 4"; 5 -> "Wi-Fi 5"; 6 -> "Wi-Fi 6"; 8 -> "Wi-Fi 7"; else -> "Legacy"
            })
            o.put("device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
        } catch (_: Exception) {}
        return o
    }

    fun band(freq: Int) = when { freq >= 5925 -> "6 GHz"; freq >= 4900 -> "5 GHz"; freq > 0 -> "2.4 GHz"; else -> "" }

    /** Normalizes a relative path from the network: no '..', no leading slash. */
    fun safeRel(path: String): String =
        path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/") { it.replace(Regex("[\\x00-\\x1f]"), "_") }.ifEmpty { "file" }

    fun uniqueName(f: File): File {
        val parent = f.parentFile
        val name = f.name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            val c = File(parent, "$base ($n)$ext")
            if (!c.exists()) return c
            n++
        }
    }

    /** Stamps the original modified date and verifies Android kept it. */
    fun setDate(f: File, mtime: Long): Boolean {
        if (mtime <= 0) return false
        f.setLastModified(mtime)
        return abs(f.lastModified() - mtime) <= 2000
    }

    fun size(b: Long): String = when {
        b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
        b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
        b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
        else -> "$b B"
    }

    // ---------- picking files to send ----------
    fun fromUris(uris: List<Uri>): List<Src> = uris.mapNotNull { u ->
        try {
            var name = "file"; var size = 0L; var mtime = 0L
            Core.ctx.contentResolver.query(u, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
                    c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 }?.let { mtime = c.getLong(it) }
                    if (mtime == 0L) c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED).takeIf { it >= 0 }?.let { mtime = c.getLong(it) * 1000 }
                }
            }
            Src(name, size, mtime, false, u)
        } catch (_: Exception) { null }
    }

    fun fromTree(tree: Uri): List<Src> {
        val out = mutableListOf<Src>()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        var rootName = rootId.substringAfterLast(':').substringAfterLast('/').ifEmpty { "Folder" }
        var rootMtime = 0L
        Core.ctx.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use {
            if (it.moveToFirst()) { rootName = it.getString(0) ?: rootName; rootMtime = it.getLong(1) }
        }
        out += Src(rootName, 0, rootMtime, true, null)
        walk(tree, rootId, rootName, out)
        return out
    }

    private fun walk(tree: Uri, docId: String, prefix: String, out: MutableList<Src>) {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val rows = mutableListOf<Array<Any?>>()
        Core.ctx.contentResolver.query(kids, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) rows += arrayOf(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4))
        }
        rows.sortBy { (it[1] as String?)?.lowercase() }
        for (r in rows) {
            val id = r[0] as String; val name = (r[1] as String?) ?: continue
            val path = "$prefix/$name"
            if (r[2] == DocumentsContract.Document.MIME_TYPE_DIR) {
                out += Src(path, 0, r[4] as Long, true, null)
                walk(tree, id, path, out)
            } else {
                out += Src(path, r[3] as Long, r[4] as Long, false, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }
        }
    }
}
