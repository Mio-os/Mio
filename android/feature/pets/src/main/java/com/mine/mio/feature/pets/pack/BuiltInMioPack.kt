package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.mine.mio.core.pets.pack.LoadedPetClip
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetAnchorRatio
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetFacing
import com.mine.mio.core.pets.pack.PetFrame
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.core.pets.pack.PetRect
import kotlin.math.PI
import kotlin.math.sin

/**
 * 内置原创默认小宠「Mio 小团子」：
 * 首次加载时按 mio-pet-v1 同样帧接口在内存中离屏绘制 12 套透明状态帧，零版权风险、零图片资产增量。
 */
internal object BuiltInMioPack {
    private val defaultLines = mapOf(
        PetClipId.Poke to listOf("在呢~", "别戳啦！", "喵呜~", "干嘛呀~"),
        PetClipId.Thinking to listOf("思考中…", "让我想想…"),
        PetClipId.Working to listOf("干活中…", "马不停蹄！"),
        PetClipId.Waiting to listOf("等你确认~", "需要你点个头！"),
        PetClipId.Done to listOf("搞定啦！", "完成~"),
        PetClipId.Error to listOf("呜哇，出错了…", "稍微翻车了…"),
    )

    fun generate(entry: PetPackEntry, edgePx: Int): LoadedPetPack<Bitmap> {
        val size = edgePx.coerceIn(192, 320)
        val owned = mutableListOf<Bitmap>()
        val clips = LinkedHashMap<PetClipId, LoadedPetClip<Bitmap>>()

        fun buildClip(id: PetClipId, count: Int, fps: Float, loop: Boolean) {
            val frames = List(count) { idx ->
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                owned.add(bmp)
                drawFrame(Canvas(bmp), size.toFloat(), id, idx, count)
                PetFrame(bmp, PetRect(0, 0, size, size))
            }
            clips[id] = LoadedPetClip(id, frames, fps, loop)
        }

        buildClip(PetClipId.Idle, count = 6, fps = 6f, loop = true)
        buildClip(PetClipId.Walk, count = 6, fps = 10f, loop = true)
        buildClip(PetClipId.Climb, count = 4, fps = 8f, loop = true)
        buildClip(PetClipId.Peek, count = 4, fps = 4f, loop = true)
        buildClip(PetClipId.Drag, count = 4, fps = 8f, loop = true)
        buildClip(PetClipId.Fall, count = 4, fps = 10f, loop = true)
        buildClip(PetClipId.Poke, count = 5, fps = 10f, loop = false)
        buildClip(PetClipId.Thinking, count = 6, fps = 6f, loop = true)
        buildClip(PetClipId.Working, count = 6, fps = 10f, loop = true)
        buildClip(PetClipId.Waiting, count = 4, fps = 5f, loop = true)
        buildClip(PetClipId.Done, count = 6, fps = 10f, loop = false)
        buildClip(PetClipId.Error, count = 4, fps = 8f, loop = false)

        return LoadedPetPack(
            entry = entry,
            frameWidth = size,
            frameHeight = size,
            anchor = PetAnchorRatio(0.5f, 0.90f),
            defaultFacing = PetFacing.Right,
            clips = clips,
            lines = defaultLines,
            contentInsets = measureContentInsets(clips[PetClipId.Idle]?.frames?.firstOrNull()),
            onRecycle = { owned.forEach { if (!it.isRecycled) it.recycle() } },
        )
    }

    private fun drawFrame(canvas: Canvas, s: Float, clip: PetClipId, frame: Int, total: Int) {
        val phase = (frame.toFloat() / total.coerceAtLeast(1)) * (2.0 * PI)
        val wave = sin(phase).toFloat()
        val bounce = when (clip) {
            PetClipId.Walk -> kotlin.math.abs(wave) * s * 0.06f
            PetClipId.Done -> kotlin.math.abs(wave) * s * 0.11f
            PetClipId.Working -> kotlin.math.abs(wave) * s * 0.045f
            PetClipId.Poke -> if (frame in 1..2) -s * 0.04f else s * 0.02f
            else -> 0f
        }
        val squashX = when (clip) {
            PetClipId.Drag -> 0.88f
            PetClipId.Poke -> if (frame in 1..2) 1.14f else 0.98f
            PetClipId.Idle -> 1f + wave * 0.025f
            PetClipId.Walk -> 1f - kotlin.math.abs(wave) * 0.04f
            else -> 1f
        }
        val squashY = when (clip) {
            PetClipId.Drag -> 1.14f
            PetClipId.Poke -> if (frame in 1..2) 0.86f else 1.02f
            PetClipId.Idle -> 1f - wave * 0.025f
            PetClipId.Walk -> 1f + kotlin.math.abs(wave) * 0.04f
            else -> 1f
        }

        val cx = s * 0.50f
        val baseBottom = s * 0.88f - bounce
        val bodyW = s * 0.56f * squashX
        val bodyH = s * 0.50f * squashY
        val cy = baseBottom - bodyH * 0.5f

        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3B3355") // optical-color: built-in Mio pet sprite outline palette
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.032f).coerceAtLeast(3f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val bodyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFDF9") // optical-color: built-in Mio pet sprite body fill
            style = Paint.Style.FILL
        }
        val shadeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EFE9FF") // optical-color: built-in Mio pet sprite shade fill
            style = Paint.Style.FILL
        }
        val earInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFB7C8") // optical-color: built-in Mio pet sprite ear inner fill
            style = Paint.Style.FILL
        }

        if (clip != PetClipId.Drag && clip != PetClipId.Fall && clip != PetClipId.Climb && clip != PetClipId.Peek) {
            val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(42, 59, 51, 85) } // optical-color: built-in Mio pet sprite ground shadow
            val sr = bodyW * (0.42f - bounce / s * 0.5f)
            canvas.drawOval(RectF(cx - sr, s * 0.85f, cx + sr, s * 0.93f), shadow)
        }

        canvas.save()
        if (clip == PetClipId.Drag) canvas.rotate(wave * 7f, cx, cy - bodyH * 0.45f)
        if (clip == PetClipId.Climb) canvas.rotate(-12f, cx, cy)
        if (clip == PetClipId.Peek) canvas.translate(s * 0.08f, 0f)

        drawEars(canvas, cx, cy, bodyW, bodyH, bodyFill, earInner, outline, wave, clip)
        drawPaws(canvas, cx, cy, bodyW, bodyH, bodyFill, outline, wave, clip)

        val bodyRect = RectF(cx - bodyW * 0.5f, cy - bodyH * 0.5f, cx + bodyW * 0.5f, cy + bodyH * 0.5f)
        canvas.drawRoundRect(bodyRect, bodyW * 0.46f, bodyH * 0.46f, bodyFill)
        val shadeRect = RectF(bodyRect.left + bodyW * 0.08f, cy + bodyH * 0.14f, bodyRect.right - bodyW * 0.08f, bodyRect.bottom - bodyH * 0.04f)
        canvas.drawOval(shadeRect, shadeFill)
        canvas.drawRoundRect(bodyRect, bodyW * 0.46f, bodyH * 0.46f, outline)

        drawFace(canvas, s, cx, cy, bodyW, bodyH, outline, earInner, clip, frame, wave)
        drawProps(canvas, s, cx, cy - bodyH * 0.5f, clip, frame, wave)
        canvas.restore()
    }

    private fun drawEars(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        fill: Paint,
        inner: Paint,
        outline: Paint,
        wave: Float,
        clip: PetClipId,
    ) {
        val earTilt = if (clip == PetClipId.Fall || clip == PetClipId.Error) 0.08f else wave * 0.02f
        listOf(-1f, 1f).forEach { side ->
            val path = Path().apply {
                moveTo(cx + side * w * 0.14f, cy - h * 0.36f)
                lineTo(cx + side * w * (0.44f + earTilt), cy - h * 0.72f)
                lineTo(cx + side * w * 0.42f, cy - h * 0.22f)
                close()
            }
            canvas.drawPath(path, fill)
            val innerPath = Path().apply {
                moveTo(cx + side * w * 0.20f, cy - h * 0.36f)
                lineTo(cx + side * w * (0.38f + earTilt), cy - h * 0.60f)
                lineTo(cx + side * w * 0.36f, cy - h * 0.28f)
                close()
            }
            canvas.drawPath(innerPath, inner)
            canvas.drawPath(path, outline)
        }
    }

    private fun drawPaws(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        fill: Paint,
        outline: Paint,
        wave: Float,
        clip: PetClipId,
    ) {
        val r = w * 0.11f
        val leftY = when (clip) {
            PetClipId.Walk -> cy + h * 0.46f + wave * h * 0.08f
            PetClipId.Climb -> cy + h * 0.05f + wave * h * 0.16f
            PetClipId.Fall -> cy - h * 0.08f + wave * h * 0.10f
            PetClipId.Working -> cy + h * 0.12f - wave * h * 0.12f
            else -> cy + h * 0.45f
        }
        val rightY = when (clip) {
            PetClipId.Walk -> cy + h * 0.46f - wave * h * 0.08f
            PetClipId.Climb -> cy + h * 0.05f - wave * h * 0.16f
            PetClipId.Fall -> cy - h * 0.08f - wave * h * 0.10f
            PetClipId.Working -> cy + h * 0.12f + wave * h * 0.12f
            else -> cy + h * 0.45f
        }
        val pawX = if (clip == PetClipId.Climb || clip == PetClipId.Fall || clip == PetClipId.Working) w * 0.48f else w * 0.24f
        listOf(cx - pawX to leftY, cx + pawX to rightY).forEach { (px, py) ->
            canvas.drawCircle(px, py, r, fill)
            canvas.drawCircle(px, py, r, outline)
        }
    }

    private fun drawFace(
        canvas: Canvas,
        s: Float,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        outline: Paint,
        blush: Paint,
        clip: PetClipId,
        frame: Int,
        wave: Float,
    ) {
        val eyeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2B2540") } // optical-color: built-in Mio pet sprite eye fill
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE } // optical-color: built-in Mio pet sprite eye specular highlight
        val cheekPaint = Paint(blush).apply { alpha = 155 }
        val lookX = when (clip) {
            PetClipId.Walk, PetClipId.Working -> w * 0.06f
            PetClipId.Peek -> w * 0.09f
            PetClipId.Thinking -> wave * w * 0.04f
            else -> 0f
        }
        val lookY = if (clip == PetClipId.Thinking) -h * 0.06f else 0f
        val eyeY = cy - h * 0.04f + lookY
        val eyeSep = w * 0.19f
        val eyeR = w * 0.075f

        canvas.drawOval(RectF(cx - w * 0.34f, cy + h * 0.05f, cx - w * 0.20f, cy + h * 0.14f), cheekPaint)
        canvas.drawOval(RectF(cx + w * 0.20f, cy + h * 0.05f, cx + w * 0.34f, cy + h * 0.14f), cheekPaint)

        when (clip) {
            PetClipId.Poke -> drawChevronEyes(canvas, cx, eyeY, eyeSep, eyeR, outline)
            PetClipId.Done -> drawHappyArcEyes(canvas, cx, eyeY, eyeSep, eyeR, outline)
            PetClipId.Error -> drawCrossEyes(canvas, cx, eyeY, eyeSep, eyeR, outline)
            else -> {
                val blinking = clip == PetClipId.Idle && frame == 4
                listOf(cx - eyeSep + lookX, cx + eyeSep + lookX).forEach { ex ->
                    if (blinking) {
                        canvas.drawLine(ex - eyeR, eyeY, ex + eyeR, eyeY, outline)
                    } else {
                        canvas.drawCircle(ex, eyeY, eyeR, eyeFill)
                        canvas.drawCircle(ex - eyeR * 0.32f, eyeY - eyeR * 0.32f, eyeR * 0.34f, white)
                    }
                }
            }
        }

        val mouthY = cy + h * 0.11f
        when (clip) {
            PetClipId.Drag, PetClipId.Fall -> canvas.drawCircle(cx + lookX, mouthY + h * 0.02f, s * 0.022f, outline)
            PetClipId.Error -> {
                val p = Path().apply {
                    moveTo(cx - w * 0.09f, mouthY + h * 0.03f)
                    quadTo(cx, mouthY - h * 0.05f, cx + w * 0.09f, mouthY + h * 0.03f)
                }
                canvas.drawPath(p, outline)
            }
            else -> {
                val p = Path().apply {
                    moveTo(cx + lookX - w * 0.08f, mouthY)
                    quadTo(cx + lookX - w * 0.04f, mouthY + h * 0.06f, cx + lookX, mouthY + h * 0.01f)
                    quadTo(cx + lookX + w * 0.04f, mouthY + h * 0.06f, cx + lookX + w * 0.08f, mouthY)
                }
                canvas.drawPath(p, outline)
            }
        }
    }

    private fun drawChevronEyes(canvas: Canvas, cx: Float, y: Float, sep: Float, r: Float, p: Paint) {
        canvas.drawLine(cx - sep - r, y - r * 0.7f, cx - sep + r * 0.6f, y, p)
        canvas.drawLine(cx - sep - r, y + r * 0.7f, cx - sep + r * 0.6f, y, p)
        canvas.drawLine(cx + sep + r, y - r * 0.7f, cx + sep - r * 0.6f, y, p)
        canvas.drawLine(cx + sep + r, y + r * 0.7f, cx + sep - r * 0.6f, y, p)
    }

    private fun drawHappyArcEyes(canvas: Canvas, cx: Float, y: Float, sep: Float, r: Float, p: Paint) {
        listOf(cx - sep, cx + sep).forEach { ex ->
            canvas.drawArc(RectF(ex - r, y - r * 0.6f, ex + r, y + r), 200f, 140f, false, p)
        }
    }

    private fun drawCrossEyes(canvas: Canvas, cx: Float, y: Float, sep: Float, r: Float, p: Paint) {
        listOf(cx - sep, cx + sep).forEach { ex ->
            canvas.drawLine(ex - r * 0.75f, y - r * 0.75f, ex + r * 0.75f, y + r * 0.75f, p)
            canvas.drawLine(ex + r * 0.75f, y - r * 0.75f, ex - r * 0.75f, y + r * 0.75f, p)
        }
    }

    private fun drawProps(canvas: Canvas, s: Float, cx: Float, topY: Float, clip: PetClipId, frame: Int, wave: Float) {
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7C6CF6") } // optical-color: built-in Mio pet sprite prop accent
        val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFB830") } // optical-color: built-in Mio pet sprite star/badge gold
        val coral = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F05D6C") } // optical-color: built-in Mio pet sprite error prop coral
        when (clip) {
            PetClipId.Thinking -> {
                val activeDot = frame % 3
                for (i in 0..2) {
                    val r = s * (if (i == activeDot) 0.028f else 0.018f)
                    canvas.drawCircle(cx + s * (0.14f + i * 0.06f), topY - s * (0.04f + i * 0.03f), r, accent)
                }
            }
            PetClipId.Working, PetClipId.Done -> {
                val dy = wave * s * 0.025f
                drawStar(canvas, cx + s * 0.24f, topY - s * 0.02f + dy, s * 0.045f, gold)
                drawStar(canvas, cx - s * 0.25f, topY + s * 0.04f - dy, s * 0.032f, accent)
            }
            PetClipId.Waiting -> {
                val badgeY = topY - s * 0.07f + wave * s * 0.018f
                canvas.drawCircle(cx + s * 0.22f, badgeY, s * 0.052f, gold)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE } // optical-color: built-in Mio pet sprite badge exclamation glyph
                canvas.drawRect(cx + s * 0.208f, badgeY - s * 0.030f, cx + s * 0.232f, badgeY + s * 0.008f, dot)
                canvas.drawCircle(cx + s * 0.22f, badgeY + s * 0.024f, s * 0.012f, dot)
            }
            PetClipId.Error -> {
                canvas.drawCircle(cx + s * 0.22f, topY - s * 0.04f + wave * s * 0.02f, s * 0.038f, coral)
            }
            else -> Unit
        }
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        val path = Path().apply {
            moveTo(cx, cy - r)
            quadTo(cx, cy, cx + r, cy)
            quadTo(cx, cy, cx, cy + r)
            quadTo(cx, cy, cx - r, cy)
            quadTo(cx, cy, cx, cy - r)
            close()
        }
        canvas.drawPath(path, paint)
    }
}
