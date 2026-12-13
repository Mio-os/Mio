package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 内置原创小宠「幽灵小猫」：
 * 密集弧线绒毛簇 + 柔焦幽紫外光 + 通透雾紫到冰蓝白发光机身 + 浮空毛绒小尾巴，离屏绘制 12 套透明状态帧。
 */
internal object BuiltInGhostCatPack {
    private val defaultLines = mapOf(
        PetClipId.Poke to listOf("呜哇别戳我！", "飘走啦~", "吓我一跳喵…", "我可是幽灵哦~"),
        PetClipId.Thinking to listOf("飘着想想…", "灵光一闪中…"),
        PetClipId.Working to listOf("呼呼干活中~", "幽灵加速！"),
        PetClipId.Waiting to listOf("等你确认喵…", "点一下我就继续~"),
        PetClipId.Done to listOf("飘飘然搞定啦！", "大成功~"),
        PetClipId.Error to listOf("呜呜吓散架了…", "稍微出点小状况…"),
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
        val tailWave = cos(phase).toFloat()

        val hoverOffset = when (clip) {
            PetClipId.Walk -> abs(wave) * s * 0.055f + s * 0.042f
            PetClipId.Done -> abs(wave) * s * 0.095f + s * 0.052f
            PetClipId.Working -> wave * s * 0.035f + s * 0.052f
            PetClipId.Poke -> if (frame in 1..2) s * 0.015f else s * 0.052f
            else -> wave * s * 0.032f + s * 0.050f
        }
        val squashX = when (clip) {
            PetClipId.Drag -> 0.89f
            PetClipId.Poke -> if (frame in 1..2) 1.13f else 0.98f
            PetClipId.Walk -> 1.03f
            else -> 1f + wave * 0.020f
        }
        val squashY = when (clip) {
            PetClipId.Drag -> 1.12f
            PetClipId.Poke -> if (frame in 1..2) 0.87f else 1.02f
            else -> 1f - wave * 0.020f
        }

        val cx = s * 0.54f
        val bodyW = s * 0.50f * squashX
        val bodyH = s * 0.50f * squashY
        val cy = s * 0.835f - hoverOffset - bodyH * 0.5f

        if (clip != PetClipId.Drag && clip != PetClipId.Fall && clip != PetClipId.Climb && clip != PetClipId.Peek) {
            val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(65, 86, 108, 146)
                maskFilter = BlurMaskFilter((s * 0.018f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            val sr = bodyW * (0.43f - hoverOffset / s * 0.65f).coerceIn(0.24f, 0.45f)
            canvas.drawOval(RectF(cx - sr, s * 0.858f, cx + sr, s * 0.922f), shadow)
        }

        canvas.save()
        if (clip == PetClipId.Drag) canvas.rotate(wave * 8f, cx, cy - bodyH * 0.4f)
        if (clip == PetClipId.Climb) canvas.rotate(-12f, cx, cy)
        if (clip == PetClipId.Walk) canvas.rotate(5f + wave * 3f, cx, cy)
        if (clip == PetClipId.Peek) canvas.translate(s * 0.07f, 0f)
        if (clip == PetClipId.Error || clip == PetClipId.Poke) canvas.translate(wave * s * 0.014f, 0f)

        val tailCx = cx - bodyW * 0.72f
        val tailCy = cy + bodyH * 0.07f + tailWave * s * 0.028f
        val tailPath = buildFluffyFloatingTail(tailCx, tailCy, bodyW * 0.26f, bodyH * 0.145f, tailWave)
        val bodyPath = buildFluffyGhostBody(cx, cy, bodyW, bodyH, wave, tailWave)

        drawGhostShape(canvas, tailPath, s, tailCx, tailCy, bodyH * 0.42f)
        drawGhostShape(canvas, bodyPath, s, cx, cy, bodyH)
        drawEarTufts(canvas, s, cx, cy, bodyW, bodyH, wave)
        drawFace(canvas, s, cx + bodyW * 0.05f, cy - bodyH * 0.04f, bodyW, bodyH, clip, frame, wave)
        drawShiverLines(canvas, s, cx, cy, bodyW, bodyH, clip, frame, wave)
        drawProps(canvas, s, cx, cy - bodyH * 0.64f, clip, frame, wave)

        canvas.restore()
    }

    /**
     * 沿两点间连续生成多撮柔软的弧线绒毛尖（带法线方向与大小错落变化），彻底消除硬直线锯齿感。
     */
    private fun Path.appendFluffyArcs(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        tufts: List<Float>,
        outwardSign: Float,
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = hypot(dx, dy).coerceAtLeast(1f)
        val nx = (-dy / len) * outwardSign
        val ny = (dx / len) * outwardSign
        val n = tufts.size
        for (i in 0 until n) {
            val t0 = i.toFloat() / n
            val tMid = (i + 0.52f) / n
            val t1 = (i + 1f) / n
            val h = tufts[i]
            val tipX = x0 + dx * tMid + nx * h
            val tipY = y0 + dy * tMid + ny * h
            val endX = x0 + dx * t1
            val endY = y0 + dy * t1
            val ctrl1X = x0 + dx * (t0 + 0.22f / n) + nx * (h * 0.48f)
            val ctrl1Y = y0 + dy * (t0 + 0.22f / n) + ny * (h * 0.48f)
            val ctrl2X = x0 + dx * (t1 - 0.16f / n) + nx * (h * 0.36f)
            val ctrl2Y = y0 + dy * (t1 - 0.16f / n) + ny * (h * 0.36f)
            quadTo(ctrl1X, ctrl1Y, tipX, tipY)
            quadTo(ctrl2X, ctrl2Y, endX, endY)
        }
    }

    /** 密集毛茸茸的幽灵小猫主体轮廓：耳尖分叉毛、额头 5 撮炸毛、双颊密集绒毛、云朵卷尾摆。 */
    private fun buildFluffyGhostBody(
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        wave: Float,
        tailWave: Float,
    ): Path {
        val top = cy - h * 0.42f
        val bot = cy + h * 0.48f
        val sway = tailWave * h * 0.032f
        val earWiggle = wave * w * 0.018f

        val lTailX = cx - w * 0.58f
        val lTailY = cy + h * 0.10f + sway
        val lCheekBotX = cx - w * 0.34f
        val lCheekBotY = cy - h * 0.04f
        val lEarOutX = cx - w * 0.36f
        val lEarOutY = cy - h * 0.36f
        val lEarTipX = cx - w * 0.24f + earWiggle
        val lEarTipY = cy - h * 0.74f
        val lEarInX = cx - w * 0.11f
        val lEarInY = top + h * 0.02f

        val rEarInX = cx + w * 0.16f
        val rEarInY = top + h * 0.01f
        val rEarTipX = cx + w * 0.33f - earWiggle
        val rEarTipY = cy - h * 0.72f
        val rEarOutX = cx + w * 0.41f
        val rEarOutY = cy - h * 0.34f
        val rCheekBotX = cx + w * 0.44f
        val rCheekBotY = cy + h * 0.05f

        return Path().apply {
            // 从底部圆润处出发，顺时针描画整圈密集弧线绒毛
            moveTo(cx + w * 0.06f, bot)
            // 底部左侧柔和收向蓬松云朵尾摆
            cubicTo(cx - w * 0.24f, bot, cx - w * 0.44f, cy + h * 0.38f, cx - w * 0.50f, cy + h * 0.24f + sway * 0.6f)
            // 左侧云朵尾摆 3 撮柔和弧线绒毛
            appendFluffyArcs(
                cx - w * 0.50f, cy + h * 0.24f + sway * 0.6f,
                lTailX, lTailY - h * 0.06f,
                listOf(w * 0.055f, w * 0.072f, w * 0.050f),
                outwardSign = -1f,
            )
            // 尾摆上缘柔过渡到左脸颊底部
            quadTo(cx - w * 0.46f, cy - h * 0.02f + sway * 0.4f, lCheekBotX, lCheekBotY)
            // 左脸颊 4 撮密集蓬松绒毛
            appendFluffyArcs(
                lCheekBotX, lCheekBotY,
                lEarOutX, lEarOutY,
                listOf(w * 0.052f, w * 0.070f, w * 0.058f, w * 0.048f),
                outwardSign = -1f,
            )
            // 左耳外侧 3 撮细碎耳毛直达耳尖
            appendFluffyArcs(
                lEarOutX, lEarOutY,
                lEarTipX, lEarTipY,
                listOf(w * 0.040f, w * 0.048f, w * 0.044f),
                outwardSign = -1f,
            )
            // 左耳尖软圆弧 + 内侧 2 撮小毛
            appendFluffyArcs(
                lEarTipX, lEarTipY,
                lEarInX, lEarInY,
                listOf(w * 0.036f, w * 0.028f),
                outwardSign = -1f,
            )
            // 头顶 5 撮大小错落的蓬松额毛
            appendFluffyArcs(
                lEarInX, lEarInY,
                rEarInX, rEarInY,
                listOf(h * 0.052f, h * 0.072f, h * 0.048f, h * 0.068f, h * 0.046f),
                outwardSign = -1f,
            )
            // 右耳内侧 2 撮小毛直达右耳尖
            appendFluffyArcs(
                rEarInX, rEarInY,
                rEarTipX, rEarTipY,
                listOf(w * 0.030f, w * 0.038f),
                outwardSign = -1f,
            )
            // 右耳外侧 3 撮细碎耳毛
            appendFluffyArcs(
                rEarTipX, rEarTipY,
                rEarOutX, rEarOutY,
                listOf(w * 0.044f, w * 0.050f, w * 0.040f),
                outwardSign = -1f,
            )
            // 右脸颊 5 撮密集蓬松绒毛
            appendFluffyArcs(
                rEarOutX, rEarOutY,
                rCheekBotX, rCheekBotY,
                listOf(w * 0.048f, w * 0.066f, w * 0.058f, w * 0.070f, w * 0.046f),
                outwardSign = -1f,
            )
            // 右下柔和圆润收拢到底部
            cubicTo(cx + w * 0.45f, cy + h * 0.28f, cx + w * 0.30f, bot, cx + w * 0.06f, bot)
            close()
        }
    }

    /** 四周带细软小绒毛的独立浮空小尾巴尖。 */
    private fun buildFluffyFloatingTail(cx: Float, cy: Float, rw: Float, rh: Float, tailWave: Float): Path {
        val lift = tailWave * rh * 0.22f
        val xLeft = cx - rw * 0.90f
        val yLeft = cy - rh * 0.12f - lift
        val xRight = cx + rw * 0.88f
        val yRight = cy + rh * 0.28f + lift * 0.4f
        return Path().apply {
            moveTo(xRight, yRight)
            appendFluffyArcs(
                xRight, yRight,
                xLeft, yLeft,
                listOf(rh * 0.42f, rh * 0.56f, rh * 0.48f),
                outwardSign = -1f,
            )
            appendFluffyArcs(
                xLeft, yLeft,
                xRight, yRight,
                listOf(rh * 0.46f, rh * 0.58f, rh * 0.40f),
                outwardSign = -1f,
            )
            close()
        }
    }

    /** 柔焦幽紫光晕 + 通透雾紫到冰蓝白发光身体（彻底去掉死板硬边框）。 */
    private fun drawGhostShape(canvas: Canvas, path: Path, s: Float, cx: Float, cy: Float, h: Float) {
        // 1. 广域柔焦幽紫光晕（同时在白底和黑底都提供柔和边缘分离度）
        val outerAura = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = s * 0.044f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(115, 134, 126, 212)
            maskFilter = BlurMaskFilter((s * 0.036f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, outerAura)

        // 2. 紧贴轮廓的极轻雾紫柔光边（取代硬灰边框）
        val softHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.016f).coerceAtLeast(1.8f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(120, 118, 122, 178)
            maskFilter = BlurMaskFilter((s * 0.008f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, softHalo)

        // 3. 通透雾紫到冰蓝白发光机身
        val bodyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                cx, cy - h * 0.72f, cx, cy + h * 0.50f,
                intArrayOf(
                    Color.argb(232, 122, 122, 166),
                    Color.argb(240, 174, 186, 226),
                    Color.argb(250, 238, 249, 255),
                ),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(path, bodyFill)

        // 4. 机身底部内部柔和冰白荧光
        canvas.save()
        canvas.clipPath(path)
        val innerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy + h * 0.36f, h * 0.58f,
                intArrayOf(Color.argb(150, 245, 252, 255), Color.argb(0, 245, 252, 255)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy + h * 0.36f, h * 0.58f, innerGlow)
        canvas.restore()

        // 5. 轻盈冰白发光细边
        val whiteRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.011f).coerceAtLeast(1.6f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(235, 246, 252, 255)
        }
        canvas.drawPath(path, whiteRim)
    }

    private fun drawEarTufts(canvas: Canvas, s: Float, cx: Float, cy: Float, w: Float, h: Float, wave: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.013f).coerceAtLeast(1.7f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(225, 244, 248, 255)
        }
        val dy = wave * h * 0.01f
        listOf(cx - w * 0.20f to cy - h * 0.45f + dy, cx + w * 0.27f to cy - h * 0.44f - dy).forEach { (ex, ey) ->
            val path = Path().apply {
                moveTo(ex - w * 0.055f, ey + h * 0.04f)
                quadTo(ex - w * 0.025f, ey - h * 0.06f, ex, ey + h * 0.01f)
                quadTo(ex + w * 0.025f, ey - h * 0.06f, ex + w * 0.055f, ey + h * 0.04f)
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
            PetClipId.Walk, PetClipId.Working -> w * 0.045f
            PetClipId.Peek -> w * 0.065f
            PetClipId.Thinking -> wave * w * 0.03f
            else -> 0f
        }
        val lookY = if (clip == PetClipId.Thinking) -h * 0.05f else 0f
        val eyeY = cy - h * 0.06f + lookY
        val eyeSep = w * 0.168f
        val eyeRx = w * 0.060f
        val eyeRy = h * 0.088f

        // 柔焦晕染粉嫩腮红
        val blush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(195, 255, 172, 196)
            maskFilter = BlurMaskFilter((s * 0.014f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawOval(RectF(cx - w * 0.30f, eyeY + h * 0.04f, cx - w * 0.14f, eyeY + h * 0.15f), blush)
        canvas.drawOval(RectF(cx + w * 0.14f, eyeY + h * 0.04f, cx + w * 0.30f, eyeY + h * 0.15f), blush)

        val whiskFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(242, 250, 253, 255) }
        drawCheekFluff(canvas, cx - w * 0.28f, eyeY + h * 0.06f, -1f, w * 0.125f, h * 0.042f, whiskFill)
        drawCheekFluff(canvas, cx + w * 0.28f, eyeY + h * 0.06f, 1f, w * 0.125f, h * 0.042f, whiskFill)

        val eyeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6E74A6")
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.017f).coerceAtLeast(2.1f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val eyeWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        when (clip) {
            PetClipId.Poke -> {
                canvas.drawLine(cx - eyeSep - eyeRx, eyeY - eyeRx * 0.7f, cx - eyeSep + eyeRx * 0.6f, eyeY, eyeRing)
                canvas.drawLine(cx - eyeSep - eyeRx, eyeY + eyeRx * 0.7f, cx - eyeSep + eyeRx * 0.6f, eyeY, eyeRing)
                canvas.drawLine(cx + eyeSep + eyeRx, eyeY - eyeRx * 0.7f, cx + eyeSep - eyeRx * 0.6f, eyeY, eyeRing)
                canvas.drawLine(cx + eyeSep + eyeRx, eyeY + eyeRx * 0.7f, cx + eyeSep - eyeRx * 0.6f, eyeY, eyeRing)
            }
            PetClipId.Done -> {
                listOf(cx - eyeSep + lookX, cx + eyeSep + lookX).forEach { ex ->
                    canvas.drawArc(RectF(ex - eyeRx, eyeY - eyeRx * 0.6f, ex + eyeRx, eyeY + eyeRx), 200f, 140f, false, eyeRing)
                }
            }
            PetClipId.Error -> {
                listOf(cx - eyeSep, cx + eyeSep).forEach { ex ->
                    canvas.drawLine(ex - eyeRx * 0.75f, eyeY - eyeRx * 0.75f, ex + eyeRx * 0.75f, eyeY + eyeRx * 0.75f, eyeRing)
                    canvas.drawLine(ex + eyeRx * 0.75f, eyeY - eyeRx * 0.75f, ex - eyeRx * 0.75f, eyeY + eyeRx * 0.75f, eyeRing)
                }
            }
            else -> {
                val blinking = clip == PetClipId.Idle && frame == 4
                listOf(cx - eyeSep + lookX, cx + eyeSep + lookX).forEach { ex ->
                    if (blinking) {
                        canvas.drawLine(ex - eyeRx, eyeY, ex + eyeRx, eyeY, eyeRing)
                    } else {
                        val rect = RectF(ex - eyeRx, eyeY - eyeRy, ex + eyeRx, eyeY + eyeRy)
                        canvas.drawOval(rect, eyeWhite)
                        canvas.drawOval(rect, eyeRing)
                    }
                }
            }
        }

        val mouthY = eyeY + h * 0.088f
        val mouthPaint = Paint(eyeRing).apply {
            color = Color.parseColor("#6A709E")
            strokeWidth = (s * 0.015f).coerceAtLeast(1.9f)
        }
        when (clip) {
            PetClipId.Drag, PetClipId.Fall ->
                canvas.drawCircle(cx + lookX, mouthY + h * 0.01f, s * 0.018f, mouthPaint)
            PetClipId.Done -> {
                val p = Path().apply {
                    moveTo(cx + lookX - w * 0.075f, mouthY - h * 0.01f)
                    quadTo(cx + lookX - w * 0.035f, mouthY + h * 0.055f, cx + lookX, mouthY + h * 0.01f)
                    quadTo(cx + lookX + w * 0.035f, mouthY + h * 0.055f, cx + lookX + w * 0.075f, mouthY - h * 0.01f)
                }
                canvas.drawPath(p, mouthPaint)
            }
            else -> {
                val p = Path().apply {
                    moveTo(cx + lookX - w * 0.085f, mouthY + h * 0.015f)
                    quadTo(cx + lookX - w * 0.042f, mouthY - h * 0.04f, cx + lookX, mouthY + h * 0.015f)
                    quadTo(cx + lookX + w * 0.042f, mouthY + h * 0.055f, cx + lookX + w * 0.085f, mouthY + h * 0.005f)
                }
                canvas.drawPath(p, mouthPaint)
            }
        }
    }

    private fun drawCheekFluff(canvas: Canvas, x: Float, y: Float, dir: Float, len: Float, thick: Float, paint: Paint) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(dir * -20f)
        canvas.drawOval(
            if (dir < 0f) RectF(dir * len, -thick, len * 0.1f, thick * 0.6f)
            else RectF(-len * 0.1f, -thick, dir * len, thick * 0.6f),
            paint,
        )
        canvas.rotate(dir * 38f)
        canvas.drawOval(
            if (dir < 0f) RectF(dir * len * 0.85f, -thick * 0.7f, len * 0.1f, thick * 0.7f)
            else RectF(-len * 0.1f, -thick * 0.7f, dir * len * 0.85f, thick * 0.7f),
            paint,
        )
        canvas.restore()
    }

    private fun drawShiverLines(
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
        val showAlways = clip == PetClipId.Poke || clip == PetClipId.Drag || clip == PetClipId.Fall ||
            clip == PetClipId.Error || clip == PetClipId.Waiting
        if (!showAlways && frame % 2 != 0) return

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.0095f).coerceAtLeast(1.4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(if (showAlways) 205 else 135, 146, 156, 212)
        }
        val jitter = wave * s * 0.009f
        val rightZig = Path().apply {
            val rx = cx + w * 0.59f + jitter
            moveTo(rx, cy - h * 0.28f)
            lineTo(rx + s * 0.014f, cy - h * 0.16f)
            lineTo(rx - s * 0.008f, cy - h * 0.05f)
            lineTo(rx + s * 0.012f, cy + h * 0.05f)
        }
        canvas.drawPath(rightZig, p)
        val topZig = Path().apply {
            val ty = cy - h * 0.59f + jitter
            moveTo(cx - w * 0.04f, ty)
            lineTo(cx + w * 0.02f, ty - s * 0.014f)
            lineTo(cx + w * 0.08f, ty + s * 0.006f)
        }
        canvas.drawPath(topZig, p)
    }

    private fun drawProps(canvas: Canvas, s: Float, cx: Float, topY: Float, clip: PetClipId, frame: Int, wave: Float) {
        val lavender = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#9C8CFF") }
        val iceBlue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8CE4FF") }
        val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD266") }
        val coral = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF7A90") }
        when (clip) {
            PetClipId.Thinking -> {
                val activeDot = frame % 3
                for (i in 0..2) {
                    val r = s * (if (i == activeDot) 0.025f else 0.016f)
                    canvas.drawCircle(cx + s * (0.14f + i * 0.052f), topY - s * (0.04f + i * 0.026f), r, lavender)
                }
            }
            PetClipId.Working, PetClipId.Done -> {
                val dy = wave * s * 0.022f
                drawStar(canvas, cx + s * 0.25f, topY + s * 0.01f + dy, s * 0.040f, iceBlue)
                drawStar(canvas, cx - s * 0.25f, topY + s * 0.05f - dy, s * 0.032f, lavender)
            }
            PetClipId.Waiting -> {
                val badgeY = topY - s * 0.05f + wave * s * 0.018f
                canvas.drawCircle(cx + s * 0.22f, badgeY, s * 0.048f, gold)
                val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawRect(cx + s * 0.209f, badgeY - s * 0.027f, cx + s * 0.231f, badgeY + s * 0.007f, white)
                canvas.drawCircle(cx + s * 0.22f, badgeY + s * 0.022f, s * 0.011f, white)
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
