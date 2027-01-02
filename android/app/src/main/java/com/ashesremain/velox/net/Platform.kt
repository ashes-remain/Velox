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
    /** When this phone's Wi-Fi (the router) last came up: a link that just reconnected needs ~15 s before measuring. */
    @Volatile var wifiUpAt = 0L
    /** When a Wi-Fi network last went away. */
    @Volatile var wifiDownAt = 0L

    fun watchWifi() {
        try {
            val cm = Core.ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val req = android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build()
            cm.registerNetworkCallback(req, object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    wifiUpAt = System.currentTimeMillis(); 
                    // The address comes a moment later: the other devices hear about it then (v0.2.2).
                    kotlin.concurrent.thread(isDaemon = true) { Thread.sleep(1200)
                        val lp = try { cm.getLinkProperties(network) } catch (_: Exception) { null }
                        val ip = lp?.linkAddresses?.mapNotNull { it.address as? java.net.Inet4Address }?.firstOrNull()?.hostAddress ?: "no address yet"
                        val side = Proto.routeOf(ip) != "router"
                        Dbg.log("wifi", "a Wi-Fi network came up: " + (if (side) "a link of Velox's" else Beacon.wifiSsid().ifEmpty { "name hidden by Android" }) + " · $ip" + PhoneSwitch.bandText(linkInfo().optInt("freq")).let { if (it.isEmpty() || side) "" else " · $it" })
                        if (!side) { Home.arrived(); Auto.place() }
                        Core.announceNow("a Wi-Fi network came up"); Core.publish() }
                }
                override fun onLost(network: android.net.Network) { wifiDownAt = System.currentTimeMillis(); Core.announceNow("a Wi-Fi network went away"); Core.publish() }
            })
        } catch (e: Exception) { Dbg.log("wifi", "watch: ${e.message}") }
    }

    /** Bluetooth, Location and Wi-Fi switched on or off: in the log, with the time (v0.2.4). */
    fun watchSwitches() {
        try {
            val f = android.content.IntentFilter().apply { addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED); addAction(android.location.LocationManager.MODE_CHANGED_ACTION); addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION) }
            val last = HashMap<String, Boolean>()
            Core.ctx.registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                    val (what, on) = when (i.action) {
                        android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED -> when (i.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, 0)) { android.bluetooth.BluetoothAdapter.STATE_ON -> "Bluetooth" to true; android.bluetooth.BluetoothAdapter.STATE_OFF -> "Bluetooth" to false; else -> { Beacon.poke(); return } }
                        android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION -> when (i.getIntExtra(android.net.wifi.WifiManager.EXTRA_WIFI_STATE, 0)) { android.net.wifi.WifiManager.WIFI_STATE_ENABLED -> "Wi-Fi" to true; android.net.wifi.WifiManager.WIFI_STATE_DISABLED -> "Wi-Fi" to false; else -> return }
                        else -> "Location" to Radios.locationOn()
                    }
                    if (what == "Bluetooth") Beacon.switched(on)
                    val was = last.put(what, on); if (was != on && (was != null || !on)) Dbg.log("switches", "$what is ${if (on) "on" else "off"} · " + if (on && Radios.asked(what)) "after Velox asked for it" else "switched in Android, not by Velox")
                }
            }, f)
        } catch (e: Exception) { Dbg.log("switches", "can't watch them: ${e.message}") }
    }

    /** Deletes a received file (a path or a content address). True if it's gone. */
    fun delete(path: String): Boolean = try {
        if (path.startsWith("content://")) Core.ctx.contentResolver.delete(android.net.Uri.parse(path), null, null) > 0
        else { val f = File(path); !f.exists() || f.delete() }
    } catch (e: Exception) { Dbg.log("files", "delete $path: ${e.message}"); false }

    fun hasAllFiles(): Boolean = when {
        Build.VERSION.SDK_INT >= 30 -> Environment.isExternalStorageManager()
        else -> Core.ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    val downloadsVelox: File get() = File(Environment.getExternalStorageDirectory(), "Download/Velox")

    @Volatile private var rootCache: Pair<Long, File>? = null

    /** Always Download/Velox. Falls back to the app's own folder only if Android refuses to write there. */
    fun receiveRoot(): File {
        val d = downloadsVelox
        if (hasAllFiles()) return d
        rootCache?.let { if (now() - it.first < 10_000) return it.second }
        val r = probeRoot(d)
        rootCache = now() to r
        return r
    }

    private fun probeRoot(d: File): File {
        try {
            d.mkdirs()
            val probe = File(d, ".velox-probe")
            probe.writeText("ok"); probe.delete()
            return d
        } catch (_: Exception) {}
        return File(Core.ctx.getExternalFilesDir(null), "Velox")
    }

    fun usingFallbackFolder(): Boolean = receiveRoot() != downloadsVelox

    // ---------- opening received files ----------
    fun uriFor(path: String): Uri =
        if (path.startsWith("content://")) Uri.parse(path)
        else androidx.core.content.FileProvider.getUriForFile(Core.ctx, Core.ctx.packageName + ".files", File(path))

    fun exists(path: String): Boolean = try {
        if (path.startsWith("content://")) {
            Core.ctx.contentResolver.openFileDescriptor(Uri.parse(path), "r")?.use { true } ?: false
        } else File(path).exists()
    } catch (_: Exception) { false }

    fun mime(path: String): String {
        if (path.startsWith("content://")) return Core.ctx.contentResolver.getType(Uri.parse(path)) ?: "*/*"
        val ext = path.substringAfterLast('.', "").lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    /** Opens with the system "Open with" chooser. Returns an error message, or null. */
    fun open(ctx: Context, path: String): String? {
        if (!exists(path)) return "This file was moved or deleted"
        val type = mime(path)
        // An app installer (v0.2.4: every .apk the same way): not allowed yet → Android's page, and back in Velox it goes
        // on by itself. The file is remembered on disk: some phones restart the app when this permission changes.
        if (type == "application/vnd.android.package-archive") return Logs.openApk(ctx, path)
        return try {
            val uri = uriFor(path)
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(uri, type)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The permission to read must travel with the chooser too (needed for files you sent from the picker).
            i.clipData = android.content.ClipData.newRawUri("", uri)
            val chooser = android.content.Intent.createChooser(i, "Open with")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            chooser.clipData = i.clipData
            ctx.startActivity(chooser)
            null
        } catch (e: SecurityException) { "Android didn't give Velox permission to open this file again; use Show in folder" }
        catch (e: Exception) { "No app can open this type of file" }
    }

    fun share(ctx: Context, paths: List<String>): String? {
        val ok = paths.filter { exists(it) }
        if (ok.isEmpty()) return "These files were moved or deleted"
        return try {
            val uris = ArrayList(ok.map { uriFor(it) })
            val i = if (uris.size == 1)
                android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, uris[0]).setType(mime(ok[0]))
            else android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris).setType("*/*")
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(android.content.Intent.createChooser(i, "Share").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: Exception) { "Could not share: ${e.message}" }
    }

    /** Opens the folder in the system Files app (best effort; varies by phone). */
    fun showFolder(ctx: Context, path: String): String? {
        val f = File(path)
        val dir = if (f.isDirectory) f else f.parentFile ?: receiveRoot()
        val root = Environment.getExternalStorageDirectory().absolutePath
        val where = "Your files app can't open folders directly. It's in " + dir.absolutePath.removePrefix(root).trimStart('/').split('/').joinToString(" › ")
        if (!dir.absolutePath.startsWith(root)) return where
        val rel = dir.absolutePath.removePrefix(root).trimStart('/')
        val doc = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
        // Without "let it read this" (v0.2.5): Velox can't pass that on for a folder, and Android refused the whole request for it.
        // Android's own Files app first: it's the one that understands such an address.
        val apps = listOf("com.google.android.documentsui", "com.android.documentsui", null)
        for (type in listOf(DocumentsContract.Document.MIME_TYPE_DIR, "vnd.android.document/directory")) for (a in apps) try {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(doc, type).setPackage(a).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            Dbg.log("files", "folder $rel opened in ${a ?: "the app Android chose"}")
            return null
        } catch (e: Exception) { Dbg.log("files", "folder $rel, ${a ?: "any app"} ($type): ${e.javaClass.simpleName}") }
        return where        // never another folder without a word
    }

    fun linkInfo(): JSONObject {
        val o = JSONObject()
        try {
            val wm = Core.ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val i = wm.connectionInfo ?: return o
            if (i.networkId == -1 && i.linkSpeed <= 0) return o
            o.put("linkMbps", i.linkSpeed)
            if (i.rssi in -120..-1) o.put("rssi", i.rssi)
            o.put("freq", i.frequency)
            o.put("band", band(i.frequency))
            if (Build.VERSION.SDK_INT >= 29) { o.put("rxMbps", i.rxLinkSpeedMbps); o.put("txMbps", i.txLinkSpeedMbps) }
            if (Build.VERSION.SDK_INT >= 30) o.put("maxMbps", maxOf(i.maxSupportedTxLinkSpeedMbps, i.maxSupportedRxLinkSpeedMbps))
            if (Build.VERSION.SDK_INT >= 30) o.put("standard", when (i.wifiStandard) {
                4 -> "Wi-Fi 4"; 5 -> "Wi-Fi 5"; 6 -> "Wi-Fi 6"; 8 -> "Wi-Fi 7"; else -> "Legacy"
            })
            o.put("device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
        } catch (_: Exception) {}
        return o
    }

    /** The link and how the phone is off: battery, charging, power saving (v0.2.5.4), for the log. */
    fun full(): JSONObject = linkInfo().also { o -> try {
        val b = Core.ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        o.put("bat", b.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("chg", b.isCharging)
        Core.ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { o.put("warm", it / 10) }
        if (Build.VERSION.SDK_INT >= 29) o.put("heat", (Core.ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus)
        o.put("save", (Core.ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode)
    } catch (_: Exception) {} }
    fun shape(o: JSONObject?): String {
        if (o == null) return "not known"
        val l = ArrayList<String>()
        if (o.optInt("rssi") != 0) l += "signal ${o.optInt("rssi")} dBm"
        if (o.optInt("linkMbps") > 0) l += "link ${o.optInt("linkMbps") / 8} MB/s"
        if (o.optInt("bat") > 0) l += "battery ${o.optInt("bat")} %" + (if (o.optBoolean("chg")) ", charging" else "") + if (o.optBoolean("save")) ", power saving on" else ""
        if (o.optInt("warm") > 0) l += "${o.optInt("warm")} °C" + when (o.optInt("heat")) { 0 -> ""; 1 -> ", slightly warm"; 2 -> ", warm: Android slows it a little"; else -> ", HOT: Android slows it" }
        return l.ifEmpty { listOf("not known") }.joinToString(", ")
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
        // 1 MB is 1,000,000 bytes, like the speeds: who divides gets what the card says (v0.2.4).
        b >= 1_000_000_000L -> "%.2f GB".format(b / 1e9)
        b >= 1_000_000L -> "%.1f MB".format(b / 1e6)
        b >= 1_000L -> "%.0f KB".format(b / 1e3)
        else -> "$b B"
    }

    // ---------- picking files to send ----------
    /** Keeps read access after a restart, so sent files can still be opened from the chat. */
    private fun keep(u: Uri) {
        try { Core.ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    }

    fun fromUris(uris: List<Uri>): List<Src> = uris.mapNotNull { u ->
        keep(u)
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
        keep(tree)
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
