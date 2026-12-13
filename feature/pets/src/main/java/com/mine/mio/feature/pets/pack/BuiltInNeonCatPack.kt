package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import com.mine.mio.core.pets.pack.LoadedPetClip
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetAnchorRatio
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetFacing
import com.mine.mio.core.pets.pack.PetFrame
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.core.pets.pack.PetRect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 内置原创小宠「霓虹黑猫」：
 * 圆润墨黑猫团子配流动彩虹霓虹发光边缘与底部微光反光，离屏绘制 12 套透明状态帧。
 */
internal object BuiltInNeonCatPack {
    private val defaultLines = mapOf(
        PetClipId.Poke to listOf("喵呜~", "别摸胡须啦！", "霓虹充能中~", "哼唧~"),
        PetClipId.Thinking to listOf("正在运算中…", "让我瞄一眼…"),
        PetClipId.Working to listOf("高速运转中！", "哒哒哒干活~"),
        PetClipId.Waiting to listOf("等你点头喵~", "这边需要确认！"),
        PetClipId.Done to listOf("搞定喵！", "漂亮收工~"),
        PetClipId.Error to listOf("哎呀断电了…", "稍微歪了一下…"),
    )

    private val neonColors = intArrayOf(
        Color.parseColor("#FFE79E"), // 右下暖黄
        Color.parseColor("#FFB6E6"), // 底偏右柔粉
        Color.parseColor("#7CF4FF"), // 左下电光青
        Color.parseColor("#8A7CFF"), // 左侧紫蓝
        Color.parseColor("#FF9CE6"), // 左耳粉紫
        Color.parseColor("#FFF0B8"), // 右耳暖白金
        Color.parseColor("#FFD97A"), // 右侧暖金
        Color.parseColor("#FFE79E"), // 闭合回环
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
            anchor = PetAnchorRatio(0.5f, 0.88f),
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
            PetClipId.Walk -> abs(wave) * s * 0.055f
            PetClipId.Done -> abs(wave) * s * 0.105f
            PetClipId.Working -> abs(wave) * s * 0.04f
            PetClipId.Poke -> if (frame in 1..2) -s * 0.035f else s * 0.015f
            else -> 0f
        }
        val squashX = when (clip) {
            PetClipId.Drag -> 0.88f
            PetClipId.Poke -> if (frame in 1..2) 1.15f else 0.98f
            PetClipId.Idle -> 1f + wave * 0.022f
            PetClipId.Walk -> 1f - abs(wave) * 0.04f
            else -> 1f
        }
        val squashY = when (clip) {
            PetClipId.Drag -> 1.13f
            PetClipId.Poke -> if (frame in 1..2) 0.85f else 1.02f
            PetClipId.Idle -> 1f - wave * 0.022f
            PetClipId.Walk -> 1f + abs(wave) * 0.04f
            else -> 1f
        }

        val cx = s * 0.50f
        val baseBottom = s * 0.86f - bounce
        val bodyW = s * 0.54f * squashX
        val bodyH = s * 0.48f * squashY
        val cy = baseBottom - bodyH * 0.5f

        if (clip != PetClipId.Drag && clip != PetClipId.Fall && clip != PetClipId.Climb && clip != PetClipId.Peek) {
            drawGroundGlow(canvas, s, cx, s * 0.865f, bodyW, bounce)
        }

        canvas.save()
        if (clip == PetClipId.Drag) canvas.rotate(wave * 7f, cx, cy - bodyH * 0.45f)
        if (clip == PetClipId.Climb) canvas.rotate(-12f, cx, cy)
        if (clip == PetClipId.Peek) canvas.translate(s * 0.08f, 0f)

        val earLift = if (clip == PetClipId.Fall || clip == PetClipId.Error) 0.07f else wave * 0.018f
        val silhouette = buildCatSilhouette(cx, cy, bodyW, bodyH, earLift)
        val glowAngle = when (clip) {
            PetClipId.Working, PetClipId.Done -> (frame.toFloat() / total) * 360f
            else -> wave * 18f
        }

        drawNeonOutlineLayers(canvas, silhouette, s, cx, cy, glowAngle, clip)
        drawCatBodyFill(canvas, silhouette, cx, cy, bodyW, bodyH)
        drawInnerEars(canvas, cx, cy, bodyW, bodyH, earLift)
        drawWhiskers(canvas, s, cx, cy, bodyW, bodyH, clip, wave)
        drawFace(canvas, s, cx, cy, bodyW, bodyH, clip, frame, wave)
        drawProps(canvas, s, cx, cy - bodyH * 0.58f, clip, frame, wave)

        canvas.restore()
    }

    private fun drawGroundGlow(canvas: Canvas, s: Float, cx: Float, groundY: Float, bodyW: Float, bounce: Float) {
        val factor = (1f - bounce / (s * 0.2f)).coerceIn(0.45f, 1f)
        val halfW = bodyW * 0.68f * factor
        val grad = LinearGradient(
            cx - halfW, groundY, cx + halfW, groundY,
            intArrayOf(
                Color.argb(0, 80, 230, 255),
                Color.argb(120, 96, 236, 255),
                Color.argb(145, 255, 224, 178),
                Color.argb(120, 255, 168, 224),
                Color.argb(0, 255, 168, 224),
            ),
            floatArrayOf(0f, 0.25f, 0.52f, 0.78f, 1f),
            Shader.TileMode.CLAMP,
        )
        val softGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = grad
            alpha = (130 * factor).toInt()
        }
        canvas.drawOval(RectF(cx - halfW, groundY - s * 0.028f, cx + halfW, groundY + s * 0.032f), softGlow)
        val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = grad
            alpha = (210 * factor).toInt()
        }
        canvas.drawOval(RectF(cx - halfW * 0.72f, groundY - s * 0.010f, cx + halfW * 0.72f, groundY + s * 0.012f), coreGlow)
    }

    private fun buildCatSilhouette(cx: Float, cy: Float, w: Float, h: Float, earLift: Float): Path {
        val left = cx - w * 0.50f
        val right = cx + w * 0.50f
        val top = cy - h * 0.44f
        val bottom = cy + h * 0.50f

        val lEarOuterX = cx - w * 0.41f
        val lEarTipX = cx - w * (0.37f + earLift)
        val lEarTipY = cy - h * 0.74f
        val lEarInnerX = cx - w * 0.14f

        val rEarInnerX = cx + w * 0.12f
        val rEarTipX = cx + w * (0.35f + earLift)
        val rEarTipY = cy - h * 0.76f
        val rEarOuterX = cx + w * 0.42f

        return Path().apply {
            // 从底部中心出发，顺时针绕左侧→左耳→头顶→右耳→右侧→回到底部
            moveTo(cx, bottom)
            cubicTo(left + w * 0.12f, bottom, left - w * 0.03f, bottom - h * 0.08f, left, cy + h * 0.12f)
            cubicTo(left + w * 0.01f, cy - h * 0.10f, lEarOuterX - w * 0.04f, cy - h * 0.24f, lEarOuterX, cy - h * 0.34f)
            // 左耳外侧到耳尖再到内侧
            quadTo(lEarOuterX - w * 0.01f, cy - h * 0.58f, lEarTipX, lEarTipY)
            quadTo(cx - w * 0.22f, cy - h * 0.62f, lEarInnerX, top + h * 0.02f)
            // 头顶圆弧
            quadTo(cx, top - h * 0.04f, rEarInnerX, top + h * 0.01f)
            // 右耳内侧到耳尖再到外侧
            quadTo(cx + w * 0.22f, cy - h * 0.65f, rEarTipX, rEarTipY)
            quadTo(rEarOuterX + w * 0.03f, cy - h * 0.56f, rEarOuterX, cy - h * 0.32f)
            // 右侧圆滚滚背部到平润底部
            cubicTo(right + w * 0.05f, cy - h * 0.16f, right + w * 0.04f, cy + h * 0.18f, right - w * 0.03f, bottom - h * 0.06f)
            cubicTo(right - w * 0.10f, bottom, cx + w * 0.22f, bottom, cx, bottom)
            close()
        }
    }

    private fun drawNeonOutlineLayers(
        canvas: Canvas,
        silhouette: Path,
        s: Float,
        cx: Float,
        cy: Float,
        angleDeg: Float,
        clip: PetClipId,
    ) {
        val colors = if (clip == PetClipId.Error) {
            intArrayOf(
                Color.parseColor("#FF5F7E"),
                Color.parseColor("#FF9966"),
                Color.parseColor("#FF4D6D"),
                Color.parseColor("#C77DFF"),
                Color.parseColor("#FF5F7E"),
            )
        } else {
            neonColors
        }
        val sweep = SweepGradient(cx, cy, colors, null).apply {
            val m = Matrix()
            m.setRotate(angleDeg, cx, cy)
            setLocalMatrix(m)
        }
        val layers = listOf(
            s * 0.072f to 42,
            s * 0.044f to 96,
            s * 0.024f to 210,
        )
        layers.forEach { (width, alpha) ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = width
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                shader = sweep
                this.alpha = alpha
            }
            canvas.drawPath(silhouette, p)
        }
        val whiteCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.010f).coerceAtLeast(1.8f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(230, 255, 252, 255)
        }
        canvas.drawPath(silhouette, whiteCore)
    }

    private fun drawCatBodyFill(canvas: Canvas, silhouette: Path, cx: Float, cy: Float, w: Float, h: Float) {
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#0D0B16")
        }
        canvas.drawPath(silhouette, bodyPaint)

        // 底部柔和彩虹反光（裁剪在身体内部）
        canvas.save()
        canvas.clipPath(silhouette)
        val bottomY = cy + h * 0.50f
        val leftGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - w * 0.24f, bottomY, w * 0.42f,
                intArrayOf(Color.argb(145, 92, 232, 255), Color.argb(0, 92, 232, 255)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val rightGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx + w * 0.22f, bottomY, w * 0.44f,
                intArrayOf(Color.argb(140, 255, 196, 178), Color.argb(0, 255, 196, 178)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx - w * 0.24f, bottomY, w * 0.42f, leftGlow)
        canvas.drawCircle(cx + w * 0.22f, bottomY, w * 0.44f, rightGlow)
        canvas.restore()
    }

    private fun drawInnerEars(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, earLift: Float) {
        val leftInner = Path().apply {
            moveTo(cx - w * 0.35f, cy - h * 0.40f)
            lineTo(cx - w * (0.34f + earLift * 0.7f), cy - h * 0.64f)
            lineTo(cx - w * 0.19f, cy - h * 0.45f)
            close()
        }
        val rightInner = Path().apply {
            moveTo(cx + w * 0.17f, cy - h * 0.46f)
            lineTo(cx + w * (0.32f + earLift * 0.7f), cy - h * 0.66f)
            lineTo(cx + w * 0.36f, cy - h * 0.40f)
            close()
        }
        val earPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                cx, cy - h * 0.70f, cx, cy - h * 0.38f,
                Color.parseColor("#F5CDE0"),
                Color.parseColor("#6D5270"),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(leftInner, earPaint)
        canvas.drawPath(rightInner, earPaint)
    }

    private fun drawWhiskers(
        canvas: Canvas,
        s: Float,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        clip: PetClipId,
        wave: Float,
    ) {
        val twitch = if (clip == PetClipId.Poke || clip == PetClipId.Error) wave * h * 0.05f else wave * h * 0.015f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.009f).coerceAtLeast(1.4f)
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(215, 244, 240, 255)
        }
        val leftOffsets = listOf(-0.07f to -0.02f, 0.00f to 0.05f, 0.07f to 0.13f)
        leftOffsets.forEach { (dyStart, dyEnd) ->
            val path = Path().apply {
                moveTo(cx - w * 0.42f, cy - h * 0.02f + h * dyStart)
                quadTo(
                    cx - w * 0.56f, cy - h * 0.03f + h * dyStart + twitch,
                    cx - w * 0.66f, cy + h * dyEnd + twitch,
                )
            }
            canvas.drawPath(path, p)
        }
        val rightOffsets = listOf(-0.10f to -0.16f, -0.04f to -0.06f, 0.02f to 0.04f)
        rightOffsets.forEach { (dyStart, dyEnd) ->
            val path = Path().apply {
                moveTo(cx + w * 0.39f, cy - h * 0.06f + h * dyStart)
                quadTo(
                    cx + w * 0.53f, cy - h * 0.09f + h * dyStart - twitch,
                    cx + w * 0.63f, cy - h * 0.04f + h * dyEnd - twitch,
                )
            }
            canvas.drawPath(path, p)
        }
    }

    private fun drawFace(
        canvas: Canvas,
        s: Float,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        clip: PetClipId,
        frame: Int,
        wave: Float,
    ) {
        val lookX = when (clip) {
            PetClipId.Walk, PetClipId.Working -> w * 0.055f
            PetClipId.Peek -> w * 0.08f
            PetClipId.Thinking -> wave * w * 0.035f
            else -> w * 0.015f
        }
        val lookY = if (clip == PetClipId.Thinking) -h * 0.05f else 0f
        val eyeY = cy - h * 0.12f + lookY
        val eyeSep = w * 0.17f
        val eyeR = w * 0.062f

        val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val eyeHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(72, 220, 240, 255) }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.017f).coerceAtLeast(2.2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (clip) {
            PetClipId.Poke -> {
                canvas.drawLine(cx - eyeSep - eyeR, eyeY - eyeR * 0.7f, cx - eyeSep + eyeR * 0.6f, eyeY, stroke)
                canvas.drawLine(cx - eyeSep - eyeR, eyeY + eyeR * 0.7f, cx - eyeSep + eyeR * 0.6f, eyeY, stroke)
                canvas.drawLine(cx + eyeSep + eyeR, eyeY - eyeR * 0.7f, cx + eyeSep - eyeR * 0.6f, eyeY, stroke)
                canvas.drawLine(cx + eyeSep + eyeR, eyeY + eyeR * 0.7f, cx + eyeSep - eyeR * 0.6f, eyeY, stroke)
            }
            PetClipId.Done -> {
                listOf(cx - eyeSep + lookX, cx + eyeSep + lookX).forEach { ex ->
                    canvas.drawArc(RectF(ex - eyeR, eyeY - eyeR * 0.6f, ex + eyeR, eyeY + eyeR), 200f, 140f, false, stroke)
                }
            }
            PetClipId.Error -> {
                listOf(cx - eyeSep, cx + eyeSep).forEach { ex ->
                    canvas.drawLine(ex - eyeR * 0.75f, eyeY - eyeR * 0.75f, ex + eyeR * 0.75f, eyeY + eyeR * 0.75f, stroke)
                    canvas.drawLine(ex + eyeR * 0.75f, eyeY - eyeR * 0.75f, ex - eyeR * 0.75f, eyeY + eyeR * 0.75f, stroke)
                }
            }
            else -> {
                val blinking = clip == PetClipId.Idle && frame == 4
                listOf(cx - eyeSep + lookX, cx + eyeSep + lookX).forEach { ex ->
                    if (blinking) {
                        canvas.drawLine(ex - eyeR, eyeY, ex + eyeR, eyeY, stroke)
                    } else {
                        canvas.drawCircle(ex, eyeY, eyeR * 1.35f, eyeHalo)
                        canvas.drawCircle(ex, eyeY, eyeR, whiteFill)
                    }
                }
            }
        }

        val mouthY = eyeY + h * 0.04f
        val mouthStroke = Paint(stroke).apply { strokeWidth = (s * 0.015f).coerceAtLeast(2f) }
        when (clip) {
            PetClipId.Drag, PetClipId.Fall ->
                canvas.drawCircle(cx + lookX, mouthY + h * 0.02f, s * 0.018f, mouthStroke)
            PetClipId.Error -> {
                val p = Path().apply {
                    moveTo(cx - w * 0.07f, mouthY + h * 0.03f)
                    quadTo(cx, mouthY - h * 0.04f, cx + w * 0.07f, mouthY + h * 0.03f)
                }
                canvas.drawPath(p, mouthStroke)
            }
            else -> {
                val p = Path().apply {
                    moveTo(cx + lookX - w * 0.065f, mouthY)
                    quadTo(cx + lookX - w * 0.032f, mouthY + h * 0.055f, cx + lookX, mouthY + h * 0.01f)
                    quadTo(cx + lookX + w * 0.032f, mouthY + h * 0.055f, cx + lookX + w * 0.065f, mouthY)
                }
                canvas.drawPath(p, mouthStroke)
            }
        }
    }

    private fun drawProps(canvas: Canvas, s: Float, cx: Float, topY: Float, clip: PetClipId, frame: Int, wave: Float) {
        val cyan = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6CF0FF") }
        val pink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF9CE6") }
        val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD966") }
        val coral = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF5F7E") }
        when (clip) {
            PetClipId.Thinking -> {
                val activeDot = frame % 3
                val colors = listOf(cyan, pink, gold)
                for (i in 0..2) {
                    val r = s * (if (i == activeDot) 0.026f else 0.016f)
                    canvas.drawCircle(cx + s * (0.13f + i * 0.055f), topY - s * (0.04f + i * 0.028f), r, colors[i])
                }
            }
            PetClipId.Working, PetClipId.Done -> {
                val dy = wave * s * 0.022f
                drawStar(canvas, cx + s * 0.26f, topY + s * 0.01f + dy, s * 0.042f, gold)
                drawStar(canvas, cx - s * 0.27f, topY + s * 0.05f - dy, s * 0.032f, cyan)
            }
            PetClipId.Waiting -> {
                val badgeY = topY - s * 0.04f + wave * s * 0.018f
                canvas.drawCircle(cx + s * 0.22f, badgeY, s * 0.048f, gold)
                val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1A1328") }
                canvas.drawRect(cx + s * 0.209f, badgeY - s * 0.027f, cx + s * 0.231f, badgeY + s * 0.007f, dark)
                canvas.drawCircle(cx + s * 0.22f, badgeY + s * 0.022f, s * 0.011f, dark)
            }
            PetClipId.Error -> {
                canvas.drawCircle(cx + s * 0.22f, topY - s * 0.02f + wave * s * 0.02f, s * 0.036f, coral)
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
