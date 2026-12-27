package com.ashesremain.velox.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import kotlin.math.max
import kotlin.math.min

/** Ember edge on every glass card; my bubbles get a deeper red one. */
val Ember = Color(0x66FF5A2E)
val EmberMine = Color(0x80C0281C)
/** Very dark red for my bubbles (over the glass, still see-through). */
val DeepRed = Color(0xFF4A0806)

/**
 * The Ghost V wallpaper (v0.2.1): drawn from vector art at this screen's own size, so it's sharp on any phone, tablet
 * or orientation, and stored at full strength; the brightness is set when it's drawn, never baked in. A small blurred
 * copy is what every glass card shows behind itself.
 */
object Wall {
    /** Downscale of the blurred copy (it's blurry anyway, so 1/8 is plenty and cheap). */
    const val SCALE = 8
    val sharp = mutableStateOf<ImageBitmap?>(null)
    val blur = mutableStateOf<ImageBitmap?>(null)
    /** How bright the wallpaper is drawn: home 0.34, chats 0.24 (user's pick, over pure black). */
    val alpha = mutableFloatStateOf(0.34f)
    @Volatile private var made = IntSize.Zero
    @Volatile private var making = false

    fun ensure(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (made.width == w && made.height == h) || making) return
        making = true
        Thread {
            try {
                val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(full); c.drawColor(android.graphics.Color.BLACK)
                val r = artRect(w, h)
                // Glow: the art drawn small, blurred and laid under the sharp art.
                val gw = max(1, w / SCALE); val gh = max(1, h / SCALE)
                val glow = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
                drawArt(Canvas(glow), floatArrayOf(r[0] / SCALE, r[1] / SCALE, r[2] / SCALE))
                boxBlur(glow, 3); boxBlur(glow, 3)
                c.drawBitmap(glow, null, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 200 })
                drawArt(c, r)
                val small = Bitmap.createScaledBitmap(full, gw, gh, true)
                boxBlur(small, 4); boxBlur(small, 4)
                sharp.value = full.asImageBitmap(); blur.value = small.asImageBitmap()
                made = IntSize(w, h)
            } catch (_: Throwable) {
            } finally { making = false }
        }.start()
    }

    /** Where the V sits: low and wide on a phone, to the right on a wide screen. [x, y, size] of its 1000 box. */
    private fun artRect(w: Int, h: Int): FloatArray =
        if (h >= w) { val s = w * 1.3f; floatArrayOf((w - s) / 2f + w * 0.04f, h * 0.40f, s) }
        else { val s = h * 1.15f; floatArrayOf(w * 0.62f - s / 2f, h * 0.02f, s) }

    private fun drawArt(c: Canvas, r: FloatArray) {
        c.save(); c.translate(r[0], r[1]); c.scale(r[2] / 1000f, r[2] / 1000f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (s in GhostArt.shapes) {
            val path = PathParser.createPathFromPathData(s.d) ?: continue
            path.fillType = if (s.evenOdd) android.graphics.Path.FillType.EVEN_ODD else android.graphics.Path.FillType.WINDING
            val b = android.graphics.RectF(); path.computeBounds(b, true)
            p.shader = LinearGradient(0f, b.top, 0f, b.bottom, s.top.toInt(), s.bottom.toInt(), Shader.TileMode.CLAMP)
            c.drawPath(path, p)
        }
        c.restore()
    }

    /** A box blur, rows then columns (twice gives a soft, nearly Gaussian look). */
    private fun boxBlur(b: Bitmap, rad: Int) {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        fun pass(src: IntArray, dst: IntArray, len: Int, lines: Int, step: Int, lineStep: Int) {
            for (l in 0 until lines) {
                var a = 0; var rr = 0; var g = 0; var bb = 0
                val base = l * lineStep
                for (i in -rad..rad) { val v = src[base + i.coerceIn(0, len - 1) * step]; a += v ushr 24; rr += (v shr 16) and 255; g += (v shr 8) and 255; bb += v and 255 }
                val n = rad * 2 + 1
                for (i in 0 until len) {
                    dst[base + i * step] = ((a / n) shl 24) or ((rr / n) shl 16) or ((g / n) shl 8) or (bb / n)
                    val o = src[base + (i - rad).coerceIn(0, len - 1) * step]; val ni = src[base + (i + rad + 1).coerceIn(0, len - 1) * step]
                    a += (ni ushr 24) - (o ushr 24); rr += ((ni shr 16) and 255) - ((o shr 16) and 255)
                    g += ((ni shr 8) and 255) - ((o shr 8) and 255); bb += (ni and 255) - (o and 255)
                }
            }
        }
        pass(px, out, w, h, 1, w); pass(out, px, h, w, w, 1)
        b.setPixels(px, 0, w, 0, 0, w, h)
    }

    /** Faint acrylic grain, tiled. */
    val grain: ImageBitmap by lazy {
        val n = 96; val r = java.util.Random(7)
        val px = IntArray(n * n) { val v = 128 + r.nextInt(127); (r.nextInt(40) shl 24) or (v shl 16) or (v shl 8) or v }
        Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** The wallpaper itself, at [Wall.alpha], over pure black. */
@Composable
fun WallBackground() {
    val img by Wall.sharp
    val a = Wall.alpha.floatValue
    Canvas(Modifier.fillMaxSize()) {
        Wall.ensure(size.width.toInt(), size.height.toInt())
        drawRect(Color.Black)
        img?.let { drawImage(it, alpha = a, filterQuality = FilterQuality.Medium) }
    }
}

/**
 * Black glass (v0.2.1, user's pick): the wallpaper behind the card, blurred, at 80 % (darkened only 20 % toward
 * black), a faint grain and a 1 px ember edge. No white veil, no grey. [mine]: very dark red glass for my bubbles.
 */
fun Modifier.glass(shape: Shape, mine: Boolean = false, dim: Boolean = false): Modifier = composed {
    val pos = remember { mutableStateOf(Offset.Zero) }
    val blurImg by Wall.blur
    val a = Wall.alpha.floatValue
    this.onGloballyPositioned { pos.value = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            drawRect(Color.Black)
            val b = blurImg
            if (b != null) {
                val s = Wall.SCALE.toFloat()
                val sx = pos.value.x / s; val sy = pos.value.y / s
                val x0 = max(0f, sx); val y0 = max(0f, sy)
                val x1 = min(b.width.toFloat(), sx + size.width / s); val y1 = min(b.height.toFloat(), sy + size.height / s)
                if (x1 - x0 >= 1f && y1 - y0 >= 1f) {
                    val sw = (x1 - x0).toInt().coerceAtMost(b.width - x0.toInt()); val sh = (y1 - y0).toInt().coerceAtMost(b.height - y0.toInt())
                    if (sw > 0 && sh > 0) drawImage(b, srcOffset = IntOffset(x0.toInt(), y0.toInt()), srcSize = IntSize(sw, sh),
                        dstOffset = IntOffset(((x0 - sx) * s).toInt(), ((y0 - sy) * s).toInt()),
                        dstSize = IntSize((sw * s).toInt() + 1, (sh * s).toInt() + 1), alpha = a, filterQuality = FilterQuality.Low)
                }
            }
            drawRect(Color.Black.copy(alpha = if (dim) 0.45f else 0.20f))
            if (mine) drawRect(DeepRed.copy(alpha = 0.55f))
            drawRect(ShaderBrush(ImageShader(Wall.grain, TileMode.Repeated, TileMode.Repeated)), alpha = 0.35f)
        }
        .border(1.dp, if (mine) EmberMine else if (dim) Ember.copy(alpha = 0.22f) else Ember, shape)
}

/** The ember of a row that wants to be seen, and of its count. */
val EmberHot = Color(0xFFFF5A2E)
val EmberEdge = Color(0xFFFF8A5C)

/** A strong glow around a card that's busy (v0.2.5.2): tight and bright at the edge, wide and soft outside. */
fun Modifier.busyGlow(k: Float, col: Color, radius: androidx.compose.ui.unit.Dp = 16.dp): Modifier = this.drawBehind {
    if (k <= 0.02f) return@drawBehind
    for ((n, step, a) in listOf(Triple(9, 1.7f, 0.055f), Triple(5, 1.1f, 0.13f))) for (i in n downTo 1) {
        val o = i * step.dp.toPx()
        drawRoundRect(col.copy(alpha = a * k), topLeft = Offset(-o, -o), size = androidx.compose.ui.geometry.Size(size.width + 2 * o, size.height + 2 * o),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx() + o))
    }
}

/** A soft ember glow around a card, outside its edge ([k] 0..1 pulses it). Put before [glass]. */
fun Modifier.emberGlow(k: Float, radius: androidx.compose.ui.unit.Dp = 16.dp): Modifier = this.drawBehind {
    if (k <= 0f) return@drawBehind
    val steps = 7
    for (i in steps downTo 1) {
        val o = i * 1.4.dp.toPx()
        drawRoundRect(EmberHot.copy(alpha = 0.085f * k), topLeft = Offset(-o, -o), size = androidx.compose.ui.geometry.Size(size.width + 2 * o, size.height + 2 * o),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx() + o))
    }
}
