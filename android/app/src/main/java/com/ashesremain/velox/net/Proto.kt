package com.ashesremain.velox.net

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/** Constants and framing helpers. See docs/PROTOCOL.md. */
object Proto {
    const val DISCOVERY_PORT = 47700
    const val PORT = 47701
    const val VERSION = "0.1.7"
    val MAGIC = byteArrayOf('V'.code.toByte(), 'L'.code.toByte(), 'X'.code.toByte(), '1'.code.toByte())
    const val KIND_CONTROL = 1
    const val KIND_DATA = 2
    const val KIND_SINK = 3
    const val KIND_SOURCE = 4
    const val END_INDEX = 0xFFFFFFFFL
    const val MAX_FRAME = 16 * 1024 * 1024
    const val SOCK_BUF = 4 * 1024 * 1024

    fun writeFrame(out: DataOutputStream, json: JSONObject) {
        val b = json.toString().toByteArray(Charsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
        out.flush()
    }

    fun readFrame(inp: DataInputStream): JSONObject {
        val n = inp.readInt()
        require(n in 0..MAX_FRAME) { "bad frame size $n" }
        val b = ByteArray(n)
        inp.readFully(b)
        return JSONObject(String(b, Charsets.UTF_8))
    }

    class Conn(val socket: Socket) {
        val inp = DataInputStream(BufferedInputStream(socket.getInputStream(), 1 shl 20))
        val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 1 shl 20))
        fun close() = try { socket.close() } catch (_: Exception) {}
    }

    /** Lab: when true, let the OS size socket buffers (autotuning) instead of fixing them. */
    @Volatile var autoBuffers = false

    fun tune(s: Socket) {
        s.tcpNoDelay = true
        if (!autoBuffers) try { s.sendBufferSize = SOCK_BUF; s.receiveBufferSize = SOCK_BUF } catch (_: Exception) {}
    }

    /** Which route an address belongs to: PC hotspot, Wi-Fi Direct group, or the router network. */
    fun routeOf(ip: String?): String = when {
        ip == null -> "router"
        ip.startsWith("192.168.137.") -> "hotspot"
        ip.startsWith("192.168.49.") -> "direct"
        else -> "router"
    }

    fun routeLabel(r: String) = when (r) { "hotspot" -> "Hotspot"; "direct" -> "Wi-Fi Direct"; else -> "Router" }

    /** Opens a connection and writes the preface (and optional parameter frame). */
    fun connect(
        ip: String, kind: Int, params: JSONObject? = null,
        factory: SocketFactory = SocketFactory.getDefault(), timeoutMs: Int = 5000
    ): Conn {
        val s = factory.createSocket()
        tune(s)
        s.connect(InetSocketAddress(ip, PORT), timeoutMs)
        val c = Conn(s)
        c.out.write(MAGIC)
        c.out.writeByte(kind)
        if (params != null) writeFrame(c.out, params) else c.out.flush()
        return c
    }

    fun obj(vararg pairs: Pair<String, Any?>): JSONObject {
        val j = JSONObject()
        for ((k, v) in pairs) j.put(k, v)
        return j
    }
}
