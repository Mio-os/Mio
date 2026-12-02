package com.mine.mio.core.pets.pack

import kotlin.math.roundToInt
import kotlin.random.Random

data class PetRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

data class PetFrame<Img>(
    val image: Img,
    val srcRect: PetRect,
)

data class LoadedPetClip<Img>(
    val id: PetClipId,
    val frames: List<PetFrame<Img>>,
    val fps: Float,
    val loop: Boolean,
) {
    val frameDurationMs: Long get() = (1000f / fps.coerceAtLeast(1f)).roundToInt().coerceAtLeast(16).toLong()
}

/** 帧画布四边透明留白占比（0f..0.42f），用于把活动与反弹墙精准对齐角色真实可见边缘。 */
data class PetContentInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

class LoadedPetPack<Img>(
    val entry: PetPackEntry,
    val frameWidth: Int,
    val frameHeight: Int,
    val anchor: PetAnchorRatio,
    val defaultFacing: PetFacing,
    val clips: Map<PetClipId, LoadedPetClip<Img>>,
    val lines: Map<PetClipId, List<String>>,
    val contentInsets: PetContentInsets = PetContentInsets(),
    private val onRecycle: () -> Unit = {},
) {
    val aspectRatio: Float get() = frameWidth.toFloat() / frameHeight.coerceAtLeast(1).toFloat()

    fun clipFor(id: PetClipId): LoadedPetClip<Img> {
        for (candidate in PetClipId.fallbackOrder(id)) {
            clips[candidate]?.let { return it }
        }
        return clips.values.first()
    }

    fun hasClip(id: PetClipId): Boolean = id in clips

    fun randomLine(id: PetClipId): String? {
        val pool = lines[id].orEmpty()
        return if (pool.isEmpty()) null else pool[Random.nextInt(pool.size)]
    }

    fun recycle() {
        onRecycle()
    }
}
