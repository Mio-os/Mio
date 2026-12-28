package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.mine.mio.core.pets.pack.BuiltInGhostCatPath
import com.mine.mio.core.pets.pack.BuiltInNeonCatPath
import com.mine.mio.core.pets.pack.LoadedPetClip
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetAnchorRatio
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetFacing
import com.mine.mio.core.pets.pack.PetFrame
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.core.pets.pack.PetRect
import java.io.InputStream

/**
 * 基于内置高清透明 WebP 精灵图（6 列 × 12 行，每帧 192×192）的内置桌宠加载器。
 */
internal object BuiltInSpritePack {
    private const val SheetCols = 12
    private const val SheetRows = 12

    private data class ClipRow(val id: PetClipId, val frames: Int, val fps: Float, val loop: Boolean)

    private val clipRows = listOf(
        ClipRow(PetClipId.Idle, 12, 10f, true),
        ClipRow(PetClipId.Walk, 8, 12f, true),
        ClipRow(PetClipId.Climb, 6, 10f, true),
        ClipRow(PetClipId.Peek, 6, 6f, true),
        ClipRow(PetClipId.Drag, 6, 10f, true),
        ClipRow(PetClipId.Fall, 6, 10f, true),
        ClipRow(PetClipId.Poke, 6, 12f, false),
        ClipRow(PetClipId.Thinking, 8, 8f, true),
        ClipRow(PetClipId.Working, 8, 12f, true),
        ClipRow(PetClipId.Waiting, 6, 8f, true),
        ClipRow(PetClipId.Done, 8, 12f, false),
        ClipRow(PetClipId.Error, 6, 10f, false),
    )

    private val neonCatLines = mapOf(
        PetClipId.Poke to listOf("喵呜~", "别压扁我啦！", "霓虹充能中~", "哼唧~"),
        PetClipId.Thinking to listOf("正在思考中…", "让我瞄一眼…"),
        PetClipId.Working to listOf("哒哒哒干活中~", "高速运转！"),
        PetClipId.Waiting to listOf("等你点头喵~", "这边需要确认！"),
        PetClipId.Done to listOf("搞定喵！", "漂亮收工~"),
        PetClipId.Error to listOf("呜哇晕乎乎的…", "稍微翻车了一下…"),
    )

    private val ghostCatLines = mapOf(
        PetClipId.Poke to listOf("呜哇别戳我！", "吓得炸毛啦~", "飘走咯~", "我可是小幽灵哦~"),
        PetClipId.Thinking to listOf("托腮想想…", "灵光一闪中…"),
        PetClipId.Working to listOf("呼呼飘着干活~", "幽灵加速！"),
        PetClipId.Waiting to listOf("等你确认喵…", "点一下我就继续~"),
        PetClipId.Done to listOf("飘飘然搞定啦！", "大成功~"),
        PetClipId.Error to listOf("呜呜吓塌耳朵了…", "稍微出点小状况…"),
    )

    fun assetPathFor(packPath: String): String? = when (packPath) {
        BuiltInNeonCatPath -> "pet_packs/neon_cat.webp"
        BuiltInGhostCatPath -> "pet_packs/ghost_cat.webp"
        else -> null
    }

    fun load(entry: PetPackEntry, stream: InputStream): LoadedPetPack<Bitmap> {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val sheet = stream.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("无法解码内置桌宠精灵图: ${entry.path}")
        val cellW = (sheet.width / SheetCols).coerceAtLeast(1)
        val cellH = (sheet.height / SheetRows).coerceAtLeast(1)

        val clips = LinkedHashMap<PetClipId, LoadedPetClip<Bitmap>>()
        clipRows.forEachIndexed { row, spec ->
            val frames = List(spec.frames) { col ->
                PetFrame(sheet, PetRect(col * cellW, row * cellH, (col + 1) * cellW, (row + 1) * cellH))
            }
            clips[spec.id] = LoadedPetClip(spec.id, frames, spec.fps, spec.loop)
        }

        val lines = if (entry.path == BuiltInGhostCatPath) ghostCatLines else neonCatLines
        val defaultFacing = if (entry.path == BuiltInGhostCatPath) PetFacing.Left else PetFacing.Right
        return LoadedPetPack(
            entry = entry,
            frameWidth = cellW,
            frameHeight = cellH,
            anchor = PetAnchorRatio(0.5f, 0.89f),
            defaultFacing = defaultFacing,
            clips = clips,
            lines = lines,
            contentInsets = measureContentInsets(clips[PetClipId.Idle]?.frames?.firstOrNull()),
            onRecycle = { if (!sheet.isRecycled) sheet.recycle() },
        )
    }
}
