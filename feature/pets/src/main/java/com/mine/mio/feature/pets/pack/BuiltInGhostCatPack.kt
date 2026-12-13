package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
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
import kotlin.math.sin

/**
 * 内置原创小宠「幽灵小猫」：
 * 毛茸茸的半透明发光浮空小幽灵猫，带独立飘浮尾尖、粉腮红与抖动小线条，离屏绘制 12 套透明状态帧。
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
            PetClipId.Walk -> abs(wave) * s * 0.055f + s * 0.04f
            PetClipId.Done -> abs(wave) * s * 0.095f + s * 0.05f
            PetClipId.Working -> wave * s * 0.035f + s * 0.05f
            PetClipId.Poke -> if (frame in 1..2) s * 0.015f else s * 0.05f
            else -> wave * s * 0.028f + s * 0.048f
        }
        val squashX = when (clip) {
            PetClipId.Drag -> 0.89f
            PetClipId.Poke -> if (frame in 1..2) 1.12f else 0.98f
            PetClipId.Walk -> 1.03f
            else -> 1f + wave * 0.018f
        }
        val squashY = when (clip) {
            PetClipId.Drag -> 1.12f
            PetClipId.Poke -> if (frame in 1..2) 0.88f else 1.02f
            else -> 1f - wave * 0.018f
        }

        val cx = s * 0.53f
        val bodyW = s * 0.50f * squashX
        val bodyH = s * 0.50f * squashY
        val cy = s * 0.84f - hoverOffset - bodyH * 0.5f

        if (clip != PetClipId.Drag && clip != PetClipId.Fall && clip != PetClipId.Climb && clip != PetClipId.Peek) {
            val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 86, 108, 146) }
            val sr = bodyW * (0.42f - hoverOffset / s * 0.65f).coerceIn(0.24f, 0.44f)
            canvas.drawOval(RectF(cx - sr, s * 0.855f, cx + sr, s * 0.925f), shadow)
        }

        canvas.save()
        if (clip == PetClipId.Drag) canvas.rotate(wave * 8f, cx, cy - bodyH * 0.4f)
        if (clip == PetClipId.Climb) canvas.rotate(-12f, cx, cy)
        if (clip == PetClipId.Walk) canvas.rotate(5f + wave * 3f, cx, cy)
        if (clip == PetClipId.Peek) canvas.translate(s * 0.07f, 0f)
        if (clip == PetClipId.Error || clip == PetClipId.Poke) canvas.translate(wave * s * 0.014f, 0f)

        val bodyPath = buildGhostSilhouette(cx, cy, bodyW, bodyH, wave)
        val tailPath = buildFloatingTail(cx - bodyW * 0.72f, cy + bodyH * 0.06f + tailWave * s * 0.025f, bodyW * 0.25f, bodyH * 0.14f)

        drawGhostShape(canvas, tailPath, s, cx - bodyW * 0.72f, cy, bodyH * 0.35f)
        drawGhostShape(canvas, bodyPath, s, cx, cy, bodyH)
        drawEarTufts(canvas, s, cx, cy, bodyW, bodyH)
        drawFace(canvas, s, cx + bodyW * 0.04f, cy - bodyH * 0.03f, bodyW, bodyH, clip, frame, wave)
        drawShiverLines(canvas, s, cx, cy, bodyW, bodyH, clip, frame, wave)
        drawProps(canvas, s, cx, cy - bodyH * 0.60f, clip, frame, wave)

        canvas.restore()
    }

    private fun buildGhostSilhouette(cx: Float, cy: Float, w: Float, h: Float, wave: Float): Path {
        val top = cy - h * 0.42f
        val bottom = cy + h * 0.48f
        val tailBumpX = cx - w * 0.56f
        val tailBumpY = cy + h * 0.14f + wave * h * 0.03f

        return Path().apply {
            // 从底部偏右圆弧顺时针绘制：底部 → 左侧蓬松后摆 → 左脸颊毛尖 → 左耳 → 头顶绒毛 → 右耳 → 右脸颊毛尖 → 右侧身
            moveTo(cx + w * 0.06f, bottom)
            cubicTo(cx - w * 0.28f, bottom, cx - w * 0.46f, cy + h * 0.36f, tailBumpX + w * 0.08f, cy + h * 0.24f)
            // 左侧蓬松尾摆小波浪
            quadTo(tailBumpX - w * 0.08f, tailBumpY + h * 0.06f, tailBumpX, tailBumpY - h * 0.04f)
            quadTo(cx - w * 0.44f, cy - h * 0.02f, cx - w * 0.34f, cy - h * 0.08f)
            // 左脸颊两撮绒毛
            lineTo(cx - w * 0.41f, cy - h * 0.18f)
            lineTo(cx - w * 0.34f, cy - h * 0.24f)
            lineTo(cx - w * 0.39f, cy - h * 0.33f)
            // 左大毛耳
            quadTo(cx - w * 0.34f, cy - h * 0.56f, cx - w * 0.26f, cy - h * 0.72f)
            quadTo(cx - w * 0.16f, cy - h * 0.62f, cx - w * 0.10f, top + h * 0.02f)
            // 头顶三撮小绒毛
            lineTo(cx - w * 0.03f, top - h * 0.04f)
            lineTo(cx + w * 0.03f, top + h * 0.02f)
            lineTo(cx + w * 0.10f, top - h * 0.03f)
            lineTo(cx + w * 0.15f, top + h * 0.02f)
            // 右大毛耳
            quadTo(cx + w * 0.24f, cy - h * 0.62f, cx + w * 0.34f, cy - h * 0.70f)
            quadTo(cx + w * 0.42f, cy - h * 0.52f, cx + w * 0.41f, cy - h * 0.32f)
            // 右脸颊绒毛
            lineTo(cx + w * 0.47f, cy - h * 0.24f)
            lineTo(cx + w * 0.42f, cy - h * 0.14f)
            lineTo(cx + w * 0.48f, cy - h * 0.04f)
            // 右侧圆润收拢到底部
            cubicTo(cx + w * 0.46f, cy + h * 0.24f, cx + w * 0.32f, bottom, cx + w * 0.06f, bottom)
            close()
        }
    }

    private fun buildFloatingTail(cx: Float, cy: Float, rw: Float, rh: Float): Path = Path().apply {
        moveTo(cx + rw * 0.9f, cy + rh * 0.4f)
        quadTo(cx + rw * 0.1f, cy + rh * 0.9f, cx - rw * 0.85f, cy - rh * 0.1f)
        quadTo(cx - rw * 0.95f, cy - rh * 0.75f, cx - rw * 0.2f, cy - rh * 0.65f)
        quadTo(cx + rw * 0.5f, cy - rh * 0.45f, cx + rw * 0.95f, cy + rh * 0.05f)
        close()
    }

    private fun drawGhostShape(canvas: Canvas, path: Path, s: Float, cx: Float, cy: Float, h: Float) {
        // 1. 外层柔紫幽光
        val outerAura = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = s * 0.052f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(46, 152, 138, 232)
        }
        canvas.drawPath(path, outerAura)

        // 2. 浅底可视保护柔边（保证白底聊天界面也清晰可见）
        val softEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.024f).coerceAtLeast(2.6f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(135, 114, 118, 166)
        }
        canvas.drawPath(path, softEdge)

        // 3. 通透雾紫到冰蓝白主体填充
        val bodyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                cx, cy - h * 0.72f, cx, cy + h * 0.50f,
                intArrayOf(
                    Color.argb(232, 126, 126, 164),
                    Color.argb(238, 178, 188, 224),
                    Color.argb(248, 236, 248, 255),
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(path, bodyFill)

        // 4. 冰白亮边
        val whiteRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.014f).coerceAtLeast(2f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(242, 246, 252, 255)
        }
        canvas.drawPath(path, whiteRim)
    }

    private fun drawEarTufts(canvas: Canvas, s: Float, cx: Float, cy: Float, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.013f).coerceAtLeast(1.8f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(220, 244, 248, 255)
        }
        // 左右耳内可爱的 m 形小耳毛
        listOf(cx - w * 0.21f to cy - h * 0.44f, cx + w * 0.26f to cy - h * 0.43f).forEach { (ex, ey) ->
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
            PetClipId.Walk, PetClipId.Working -> w * 0.05f
            PetClipId.Peek -> w * 0.07f
            PetClipId.Thinking -> wave * w * 0.03f
            else -> 0f
        }
        val lookY = if (clip == PetClipId.Thinking) -h * 0.05f else 0f
        val eyeY = cy - h * 0.06f + lookY
        val eyeSep = w * 0.17f
        val eyeRx = w * 0.062f
        val eyeRy = h * 0.088f

        // 粉嫩腮红 + 白色绒毛胡须簇
        val blush = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(195, 255, 178, 198) }
        val whiskFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(240, 250, 253, 255) }
        canvas.drawOval(RectF(cx - w * 0.30f, eyeY + h * 0.04f, cx - w * 0.15f, eyeY + h * 0.15f), blush)
        canvas.drawOval(RectF(cx + w * 0.15f, eyeY + h * 0.04f, cx + w * 0.30f, eyeY + h * 0.15f), blush)

        // 左右两侧各两片萌萌白色毛须
        drawCheekFluff(canvas, cx - w * 0.29f, eyeY + h * 0.06f, -1f, w * 0.12f, h * 0.045f, whiskFill)
        drawCheekFluff(canvas, cx + w * 0.29f, eyeY + h * 0.06f, 1f, w * 0.12f, h * 0.045f, whiskFill)

        val eyeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6E74A6")
            style = Paint.Style.STROKE
            strokeWidth = (s * 0.018f).coerceAtLeast(2.2f)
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

        // 标志性小波浪嘴
        val mouthY = eyeY + h * 0.085f
        val mouthPaint = Paint(eyeRing).apply {
            color = Color.parseColor("#6A709E")
            strokeWidth = (s * 0.016f).coerceAtLeast(2f)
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
        canvas.drawOval(RectF(-len * 0.1f, -thick, dir * len, thick * 0.6f).let {
            if (dir < 0f) RectF(dir * len, -thick, len * 0.1f, thick * 0.6f) else it
        }, paint)
        canvas.rotate(dir * 38f)
        canvas.drawOval(RectF(-len * 0.1f, -thick * 0.7f, dir * len * 0.85f, thick * 0.7f).let {
            if (dir < 0f) RectF(dir * len * 0.85f, -thick * 0.7f, len * 0.1f, thick * 0.7f) else it
        }, paint)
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
            strokeWidth = (s * 0.010f).coerceAtLeast(1.5f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(if (showAlways) 210 else 140, 142, 152, 204)
        }
        val jitter = wave * s * 0.008f
        // 右侧抖动小折线
        val rightZig = Path().apply {
            val rx = cx + w * 0.56f + jitter
            moveTo(rx, cy - h * 0.28f)
            lineTo(rx + s * 0.014f, cy - h * 0.16f)
            lineTo(rx - s * 0.008f, cy - h * 0.05f)
            lineTo(rx + s * 0.012f, cy + h * 0.05f)
        }
        canvas.drawPath(rightZig, p)
        // 顶部小抖动折线
        val topZig = Path().apply {
            val ty = cy - h * 0.56f + jitter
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
