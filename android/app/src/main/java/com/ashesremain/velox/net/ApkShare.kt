package com.ashesremain.velox.net

import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Velox shares itself: a phone with an older Velox gets this installer as a transfer (the version bar), and a phone
 * without Velox downloads it straight from this phone: its camera opens the QR's address
 * (http://this-phone:47701/velox.apk, Velox's own port), or it arrives through Android's share sheet.
 */
object ApkShare {
    private fun apkFile() = File(Core.ctx.applicationInfo.sourceDir)

    /** This phone's address on its Wi-Fi (not a Wi-Fi Direct group), or null. */
    fun wifiIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.name.startsWith("wlan") }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
            .firstOrNull { !it.startsWith("192.168.49.") }
    } catch (_: Exception) { null }

    fun url(ip: String) = "http://$ip:${Proto.PORT}/velox.apk"

    /**
     * Who answers at [ip] over [factory]: its Velox ID, or null if it doesn't say (an older Velox, or nothing there).
     */
    fun whoIs(ip: String, factory: javax.net.SocketFactory?): String? = try {
        (factory ?: javax.net.SocketFactory.getDefault()).createSocket().use { s ->
            s.connect(java.net.InetSocketAddress(ip, Proto.PORT), 2500); s.soTimeout = 2500
            s.getOutputStream().write("GET /velox-id HTTP/1.0\r\n\r\n".toByteArray())
            val txt = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            val i = txt.indexOf("\r\n\r\n")
            if (i < 0 || !txt.startsWith("HTTP/1.1 200") || !txt.contains("application/json")) null
            else org.json.JSONObject(txt.substring(i + 4)).optString("id").ifEmpty { null }
        }
    } catch (_: Exception) { null }

    /** Answers a browser: the app, or a small page with a download button. */
    fun serve(c: Proto.Conn) {
        try {
            c.socket.soTimeout = 5000
            val sb = StringBuilder("GET ")
            var n = 0
            while (n++ < 8192) { val b = c.inp.read(); if (b < 0) break; sb.append(b.toChar()); if (sb.endsWith("\r\n\r\n")) break }
            val path = sb.split(' ').getOrNull(1) ?: "/"
            if (path.startsWith("/velox-id")) {
                val body = Proto.obj("id" to Core.myId, "name" to Core.myName).toString().toByteArray()
                c.out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                c.out.write(body)
            } else if (path.startsWith("/velox.apk")) {
                val f = apkFile()
                Dbg.log("apk", "a phone is downloading Velox ${Proto.VERSION} (${c.socket.inetAddress?.hostAddress})")
                c.out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Length: ${f.length()}\r\n" +
                    "Content-Disposition: attachment; filename=\"Velox-${Proto.VERSION}.apk\"\r\nConnection: close\r\n\r\n").toByteArray())
                f.inputStream().use { it.copyTo(c.out, 1 shl 16) }
            } else {
                val body = ("<html><head><meta name='viewport' content='width=device-width'></head><body style='font-family:sans-serif;background:#0E0E10;color:#eee;padding:24px'>" +
                    "<h2>⚡ Velox ${Proto.VERSION} for Android</h2><p>From ${Core.myName}, no internet needed.</p>" +
                    "<p><a href='/velox.apk' style='display:inline-block;background:#FFD21A;color:#111;padding:14px 22px;border-radius:12px;text-decoration:none;font-weight:bold'>Download Velox</a></p>" +
                    "<p style='color:#aaa'>Then open it and allow installing from this source.</p></body></html>").toByteArray()
                c.out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                c.out.write(body)
            }
            c.out.flush()
        } catch (e: Exception) { Dbg.log("apk", "serve: ${e.message}") } finally { c.close() }
    }

    /** Android's share sheet (Quick Share, Bluetooth, any app) with this phone's installer. */
    fun shareIntent(): Intent? = try {
        val out = File(Core.ctx.cacheDir, "Velox-${Proto.VERSION}.apk")
        val src = apkFile()
        if (!out.exists() || out.length() != src.length()) src.copyTo(out, overwrite = true)
        val uri = FileProvider.getUriForFile(Core.ctx, Core.ctx.packageName + ".files", out)
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share Velox")
    } catch (e: Exception) { Dbg.log("apk", "share: ${e.message}"); null }
}
