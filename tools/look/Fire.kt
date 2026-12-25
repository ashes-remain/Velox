package com.ashesremain.velox.ui

import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/** A word that burns: heat rises from its letters, cools and flickers. A small field of numbers, no shader: works on every Android, and the same way on the PC. */
class FireField(text: String, private val px: Float, private val cell: Float, private val up: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); letterSpacing = 0.06f }
    val textW = paint.measureText(text); val capH = px * 0.72f; val side = px * 0.7f
    val w = ceil((textW + 2 * side) / cell).toInt(); val h = ceil((up + capH + px * 0.35f) / cell).toInt()
    private val mask = FloatArray(w * h); private var a = FloatArray(w * h); private var b = FloatArray(w * h)
    val bmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); private val out = IntArray(w * h); private var n = 0
    private val pal = IntArray(256) { i ->
        val t = i / 255f
        // black → deep red → orange → yellow → nearly white, see-through where it's cold
        fun mix(p: Float, q: Float, k: Float) = p + (q - p) * k.coerceIn(0f, 1f)
        val r = mix(0f, 1f, t / 0.38f); val g = if (t < 0.30f) mix(0f, 0.16f, t / 0.30f) else if (t < 0.72f) mix(0.16f, 0.78f, (t - 0.30f) / 0.42f) else mix(0.78f, 0.96f, (t - 0.72f) / 0.28f)
        val bl = if (t < 0.7f) 0.02f else mix(0.02f, 0.62f, (t - 0.7f) / 0.3f); val al = (t / 0.42f).coerceIn(0f, 1f).pow(1.35f)
        ((al * 255).toInt() shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (bl * 255).toInt()
    }
    init {
        val m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = ACanvas(m); c.scale(1 / cell, 1 / cell)
        c.drawText(text, side, up + capH, Paint(paint).apply { color = -1 }); val p = IntArray(w * h); m.getPixels(p, 0, w, 0, 0, w, h)
        for (i in p.indices) mask[i] = (p[i] ushr 24) / 255f
    }
    private fun hash(x: Int, y: Int): Float { var v = x * 374761393 + y * 668265263; v = (v xor (v ushr 13)) * 1274126177; return ((v xor (v ushr 16)) and 0xFFFF) / 65535f }
    private fun noise(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt(); var fx = x - xi; var fy = y - yi; fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy)
        val p = hash(xi, yi) + (hash(xi + 1, yi) - hash(xi, yi)) * fx; val q = hash(xi, yi + 1) + (hash(xi + 1, yi + 1) - hash(xi, yi + 1)) * fx; return p + (q - p) * fy
    }
    /** One thirtieth of a second. */
    fun step() {
        n++; val t = n / 30f; val k = cell / px * 13f            // sizes in "points of a 13 sp word", so it looks the same at any size
        val rise = 1.05f / k
        for (y in 0 until h) for (x in 0 until w) {
            val u = x * k; val v = y * k
            val sway = (noise(u * 0.16f, v * 0.13f + t * 3.2f) - 0.5f) * 1.9f + (noise(u * 0.42f + 40, v * 0.30f + t * 6f) - 0.5f) * 0.9f
            val sx = x + sway / k; val sy = y + rise * (0.75f + 0.5f * noise(u * 0.22f + 9, t * 2.1f))
            val x0 = floor(sx).toInt(); val y0 = floor(sy).toInt(); val fx = sx - x0; val fy = sy - y0
            fun g(i: Int, j: Int) = if (i < 0 || j < 0 || i >= w || j >= h) 0f else a[j * w + i]
            var q = (g(x0, y0) * (1 - fx) + g(x0 + 1, y0) * fx) * (1 - fy) + (g(x0, y0 + 1) * (1 - fx) + g(x0 + 1, y0 + 1) * fx) * fy
            q = q * 0.962f - 0.013f - 0.050f * noise(u * 0.55f, v * 0.45f + t * 9f)
            val s = mask[y * w + x] * (0.34f + 0.62f * noise(u * 0.24f + 70, t * 3.4f + v * 0.05f))
            b[y * w + x] = max(q, s).coerceIn(0f, 1f)
        }
        val z = a; a = b; b = z
        for (i in out.indices) out[i] = pal[(a[i] * 255).toInt()]
        bmp.setPixels(out, 0, w, 0, 0, w, h)
    }
}

@Composable
fun FireWord(text: String, frame: Int, sizeSp: Float = 14f) {
    val d = LocalDensity.current; val px = with(d) { sizeSp.sp.toPx() }
    val f = remember { FireField(text, px, px / 26f, px * 1.25f).also { x -> repeat(40) { x.step() } } }
    remember(frame) { f.step(); frame }
    val word = remember { Paint(f.paint).apply { shader = android.graphics.LinearGradient(0f, -f.capH, 0f, 0f, 0xFFFFE45C.toInt(), 0xFFFFF6C8.toInt(), android.graphics.Shader.TileMode.CLAMP) } }
    val edge = remember { Paint(f.paint).apply { style = Paint.Style.STROKE; strokeWidth = px * 0.17f; strokeJoin = Paint.Join.ROUND; color = 0xE02A0500.toInt() } }
    val soft = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    Canvas(Modifier.size(with(d) { f.textW.toDp() }, with(d) { (f.capH * 1.35f).toDp() })) {
        frame.hashCode()
        val base = (size.height + f.capH) / 2
        drawIntoCanvas { c ->
            val cell = px / 26f; val l = -f.side; val top = base - f.capH - px * 1.25f
            c.nativeCanvas.drawBitmap(f.bmp, null, android.graphics.RectF(l, top, l + f.w * cell, top + f.h * cell), soft)
            c.nativeCanvas.save(); c.nativeCanvas.translate(0f, base); c.nativeCanvas.drawText(text, 0f, 0f, edge); c.nativeCanvas.drawText(text, 0f, 0f, word); c.nativeCanvas.restore()
        }
    }
}
