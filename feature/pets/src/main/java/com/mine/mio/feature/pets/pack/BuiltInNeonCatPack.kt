package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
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
 * 严格左右对称的圆滚滚墨黑猫团子 + 多层柔焦彩虹霓虹外发光与内反光，离屏绘制 12 套透明状态帧。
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
        Color.parseColor("#FFE48F"), // 右下暖金
        Color.parseColor("#FFA6DF"), // 底偏右柔粉
        Color.parseColor("#6CF2FF"), // 左下电光青
        Color.parseColor("#8A7CFF"), // 左侧雾紫蓝
        Color.parseColor("#FF9BE8"), // 左耳霓虹粉
        Color.parseColor("#FFF0B8"), // 顶/右耳暖白金
        Color.parseColor("#FFD275"), // 右侧暖金橙
        Color.parseColor("#FFE48F"), // 闭合回环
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
            PetClipId.Poke -> if (frame in 1..2) -s * 0.032f else s * 0.015f
            else -> 0f
        }
        val squashX = when (clip) {
            PetClipId.Drag -> 0.89f
            PetClipId.Poke -> if (frame in 1..2) 1.13f else 0.98f
            PetClipId.Idle -> 1f + wave * 0.022f
            PetClipId.Walk -> 1f - abs(wave) * 0.04f
            else -> 1f
        }
        val squashY = when (clip) {
            PetClipId.Drag -> 1.12f
            PetClipId.Poke -> if (frame in 1..2) 0.87f else 1.02f
            PetClipId.Idle -> 1f - wave * 0.022f
            PetClipId.Walk -> 1f + abs(wave) * 0.04f
            else -> 1f
        }

        val cx = s * 0.50f
        val baseBottom = s * 0.855f - bounce
        val bodyW = s * 0.55f * squashX
        val bodyH = s * 0.49f * squashY
        val cy = baseBottom - bodyH * 0.5f

        if (clip != PetClipId.Drag && clip != PetClipId.Fall && clip != PetClipId.Climb && clip != PetClipId.Peek) {
            drawGroundGlow(canvas, s, cx, s * 0.865f, bodyW, bounce)
        }

        canvas.save()
        if (clip == PetClipId.Drag) canvas.rotate(wave * 7f, cx, cy - bodyH * 0.45f)
        if (clip == PetClipId.Climb) canvas.rotate(-12f, cx, cy)
        if (clip == PetClipId.Peek) canvas.translate(s * 0.07f, 0f)

        val earSpread = if (clip == PetClipId.Fall || clip == PetClipId.Error) 0.055f else wave * 0.014f
        val silhouette = buildSymmetricDangoCat(cx, cy, bodyW, bodyH, earSpread)
        val glowAngle = when (clip) {
            PetClipId.Working, PetClipId.Done -> (frame.toFloat() / total) * 360f
            else -> wave * 20f
        }
        val neonShader = buildNeonSweep(cx, cy, glowAngle, clip == PetClipId.Error)

        drawOuterNeonHalos(canvas, silhouette, s, neonShader)
        drawCatBodyWithInnerGlow(canvas, silhouette, s, cx, cy, bodyW, bodyH, neonShader)
        drawCrispNeonRim(canvas, silhouette, s, neonShader)
        drawSymmetricInnerEars(canvas, cx, cy, bodyW, bodyH, earSpread)
        drawSymmetricWhiskers(canvas, s, cx, cy, bodyW, bodyH, clip, wave)
        drawFace(canvas, s, cx, cy, bodyW, bodyH, clip, frame, wave)
        drawProps(canvas, s, cx, cy - bodyH * 0.62f, clip, frame, wave)

        canvas.restore()
    }

    /** 严格左右镜像对称的圆滚滚猫团子轮廓（胖团子本体 + 平滑过渡软圆角猫耳）。 */
    private fun buildSymmetricDangoCat(cx: Float, cy: Float, w: Float, h: Float, earSpread: Float): Path {
        val rx = w * 0.50f
        val topY = cy - h * 0.48f
        val botY = cy + h * 0.50f
        val earBaseOuterX = rx * 0.84f
        val earBaseOuterY = cy - h * 0.25f
        val earTipX = rx * (0.74f + earSpread)
        val earTipY = cy - h * 0.78f
        val earBaseInnerX = rx * 0.28f
        val earBaseInnerY = topY + h * 0.02f

        return Path().apply {
            // 底部正中出发，严格镜像绘制左侧 → 左耳 → 圆润头顶 → 右耳 → 右侧 → 回到底部正中
            moveTo(cx, botY)
            // 左下圆润团子腮帮与侧腰
            cubicTo(cx - rx * 0.64f, botY, cx - rx * 1.04f, botY - h * 0.16f, cx - rx, cy + h * 0.08f)
            cubicTo(cx - rx * 0.99f, cy - h * 0.08f, cx - earBaseOuterX - rx * 0.08f, cy - h * 0.18f, cx - earBaseOuterX, earBaseOuterY)
            // 左耳外缘 → 软圆角耳尖 → 左耳内缘
            cubicTo(cx - rx * (0.86f + earSpread * 0.4f), cy - h * 0.52f, cx - earTipX - rx * 0.08f, earTipY + h * 0.02f, cx - earTipX, earTipY)
            cubicTo(cx - earTipX + rx * 0.10f, earTipY - h * 0.02f, cx - rx * 0.46f, cy - h * 0.62f, cx - earBaseInnerX, earBaseInnerY)
            // 圆润对称头顶
            cubicTo(cx - rx * 0.10f, topY - h * 0.035f, cx + rx * 0.10f, topY - h * 0.035f, cx + earBaseInnerX, earBaseInnerY)
            // 右耳内缘 → 软圆角耳尖 → 右耳外缘（与左耳完全对称）
            cubicTo(cx + rx * 0.46f, cy - h * 0.62f, cx + earTipX - rx * 0.10f, earTipY - h * 0.02f, cx + earTipX, earTipY)
            cubicTo(cx + earTipX + rx * 0.08f, earTipY + h * 0.02f, cx + rx * (0.86f + earSpread * 0.4f), cy - h * 0.52f, cx + earBaseOuterX, earBaseOuterY)
            // 右侧圆润侧腰与团子腮帮
            cubicTo(cx + earBaseOuterX + rx * 0.08f, cy - h * 0.18f, cx + rx * 0.99f, cy - h * 0.08f, cx + rx, cy + h * 0.08f)
            cubicTo(cx + rx * 1.04f, botY - h * 0.16f, cx + rx * 0.64f, botY, cx, botY)
            close()
        }
    }

    private fun buildNeonSweep(cx: Float, cy: Float, angleDeg: Float, isError: Boolean): SweepGradient {
        val colors = if (isError) {
            intArrayOf(
                Color.parseColor("#FF5C7C"),
                Color.parseColor("#FF9966"),
                Color.parseColor("#FF477E"),
                Color.parseColor("#C77DFF"),
                Color.parseColor("#FF5C7C"),
            )
        } else {
            neonColors
        }
        return SweepGradient(cx, cy, colors, null).apply {
            val m = Matrix()
            m.setRotate(angleDeg, cx, cy)
            setLocalMatrix(m)
        }
    }

    /** 真正的高斯柔焦多层外发光，营造层层弥散的霓虹空气感。 */
    private fun drawOuterNeonHalos(canvas: Canvas, silhouette: Path, s: Float, neonShader: SweepGradient) {
        val haloLayers = listOf(
            Triple(s * 0.056f, s * 0.055f, 95),   // 最外层广域柔雾
            Triple(s * 0.036f, s * 0.030f, 155),  // 中层柔和光晕
            Triple(s * 0.022f, s * 0.014f, 225),  // 近身饱和霓虹带
        )
        haloLayers.forEach { (strokeW, blurR, alpha) ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                shader = neonShader
                this.alpha = alpha
                maskFilter = BlurMaskFilter(blurR.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawPath(silhouette, p)
        }
    }

    /** 墨黑丝绒质感机身 + 内部柔和边缘彩光反光 + 底部三色柔光漫反射。 */
    private fun drawCatBodyWithInnerGlow(
        canvas: Canvas,
        silhouette: Path,
        s: Float,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        neonShader: SweepGradient,
    ) {
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx, cy - h * 0.14f, w * 0.72f,
                intArrayOf(Color.parseColor("#181326"), Color.parseColor("#0B0914"), Color.parseColor("#06050B")),
                floatArrayOf(0f, 0.68f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(silhouette, bodyPaint)

        canvas.save()
        canvas.clipPath(silhouette)

        // 机身内壁柔和彩虹漫反射（让黑团子边缘有通透立体层次）
        val innerRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = s * 0.038f
            shader = neonShader
            alpha = 115
            maskFilter = BlurMaskFilter((s * 0.036f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(silhouette, innerRim)

        // 底部青蓝 → 暖金 → 粉紫三段柔和内反光
        val bottomY = cy + h * 0.50f
        val spots = listOf(
            Triple(cx - w * 0.28f, w * 0.42f, Color.argb(150, 96, 236, 255)),
            Triple(cx, w * 0.44f, Color.argb(120, 255, 224, 172)),
            Triple(cx + w * 0.28f, w * 0.42f, Color.argb(145, 255, 168, 224)),
        )
        spots.forEach { (sx, rad, color) ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    sx, bottomY, rad,
                    intArrayOf(color, Color.argb(0, Color.red(color), Color.green(color), Color.blue(color))),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(sx, bottomY, rad, p)
        }
        canvas.restore()
    }

    /** 锐利高光霓虹灯丝核心边，使圆润轮廓在浅色和深色背景上都清晰有质感。 */
    private fun drawCrispNeonRim(canvas: Canvas, silhouette: Path, s: Float, neonShader: SweepGradient) {
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.017f).coerceAtLeast(2.4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            shader = neonShader
            alpha = 245
        }
        canvas.drawPath(silhouette, rim)

        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.008f).coerceAtLeast(1.3f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(235, 255, 252, 255)
        }
        canvas.drawPath(silhouette, core)
    }

    private fun drawGroundGlow(canvas: Canvas, s: Float, cx: Float, groundY: Float, bodyW: Float, bounce: Float) {
        val factor = (1f - bounce / (s * 0.2f)).coerceIn(0.45f, 1f)
        val halfW = bodyW * 0.66f * factor
        val grad = LinearGradient(
            cx - halfW, groundY, cx + halfW, groundY,
            intArrayOf(
                Color.argb(0, 88, 234, 255),
                Color.argb(140, 96, 236, 255),
                Color.argb(165, 255, 224, 178),
                Color.argb(140, 255, 168, 224),
                Color.argb(0, 255, 168, 224),
            ),
            floatArrayOf(0f, 0.24f, 0.50f, 0.76f, 1f),
            Shader.TileMode.CLAMP,
        )
        val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = grad
            alpha = (155 * factor).toInt()
            maskFilter = BlurMaskFilter((s * 0.022f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawOval(RectF(cx - halfW, groundY - s * 0.022f, cx + halfW, groundY + s * 0.024f), soft)
    }

    private fun drawSymmetricInnerEars(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, earSpread: Float) {
        val rx = w * 0.50f
        val earPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                cx, cy - h * 0.72f, cx, cy - h * 0.34f,
                Color.parseColor("#F8CEE3"),
                Color.parseColor("#5A4266"),
                Shader.TileMode.CLAMP,
            )
        }
        listOf(-1f, 1f).forEach { dir ->
            val inner = Path().apply {
                moveTo(cx + dir * rx * 0.72f, cy - h * 0.36f)
                quadTo(cx + dir * rx * (0.72f + earSpread * 0.6f), cy - h * 0.56f, cx + dir * rx * (0.66f + earSpread * 0.7f), cy - h * 0.66f)
                quadTo(cx + dir * rx * 0.48f, cy - h * 0.56f, cx + dir * rx * 0.38f, cy - h * 0.42f)
                close()
            }
            canvas.drawPath(inner, earPaint)
        }
    }

    private fun drawSymmetricWhiskers(
        canvas: Canvas,
        s: Float,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        clip: PetClipId,
        wave: Float,
    ) {
        val twitch = if (clip == PetClipId.Poke || clip == PetClipId.Error) wave * h * 0.045f else wave * h * 0.012f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.0085f).coerceAtLeast(1.3f)
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(215, 246, 242, 255)
        }
        val rows = listOf(-0.07f to -0.10f, 0.00f to 0.01f, 0.07f to 0.12f)
        listOf(-1f, 1f).forEach { dir ->
            rows.forEach { (dyStart, dyEnd) ->
                val path = Path().apply {
                    moveTo(cx + dir * w * 0.43f, cy - h * 0.02f + h * dyStart)
                    quadTo(
                        cx + dir * w * 0.56f, cy - h * 0.03f + h * dyStart + twitch * dir,
                        cx + dir * w * 0.65f, cy - h * 0.01f + h * dyEnd + twitch * dir,
                    )
                }
                canvas.drawPath(path, p)
            }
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
            PetClipId.Walk, PetClipId.Working -> w * 0.048f
            PetClipId.Peek -> w * 0.07f
            PetClipId.Thinking -> wave * w * 0.035f
            else -> 0f
        }
        val lookY = if (clip == PetClipId.Thinking) -h * 0.05f else 0f
        val eyeY = cy - h * 0.08f + lookY
        val eyeSep = w * 0.175f
        val eyeR = w * 0.062f

        val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val eyeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 215, 242, 255)
            maskFilter = BlurMaskFilter((s * 0.016f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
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
                        canvas.drawCircle(ex, eyeY, eyeR * 1.28f, eyeGlow)
                        canvas.drawCircle(ex, eyeY, eyeR, whiteFill)
                    }
                }
            }
        }

        val mouthY = eyeY + h * 0.055f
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
                    moveTo(cx + lookX - w * 0.068f, mouthY)
                    quadTo(cx + lookX - w * 0.034f, mouthY + h * 0.058f, cx + lookX, mouthY + h * 0.01f)
                    quadTo(cx + lookX + w * 0.034f, mouthY + h * 0.058f, cx + lookX + w * 0.068f, mouthY)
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
