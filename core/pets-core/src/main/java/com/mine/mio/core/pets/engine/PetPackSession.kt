package com.mine.mio.core.pets.engine

import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetFrame
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PetSpriteFrameState<Img>(
    val frame: PetFrame<Img>? = null,
    val clipId: PetClipId = PetClipId.Idle,
    val flipX: Boolean = false,
    val tiltDeg: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val revision: Long = 0L,
)

/**
 * 跨平台纯 JVM 2D 帧播放会话（泛型化图像载体，Android 传 Bitmap，桌面 JVM 传 BufferedImage）：
 * - 持有当前 [LoadedPetPack]，按状态机当前 clip 与 FPS 步进帧号；
 * - 仅使用单调时钟 `System.nanoTime()`，零 Android 依赖。
 */
class PetPackSession<Img>(
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _frameState = MutableStateFlow(PetSpriteFrameState<Img>())
    val frameState: StateFlow<PetSpriteFrameState<Img>> = _frameState.asStateFlow()

    private var pack: LoadedPetPack<Img>? = null
    private var paused = true
    private var activeClipId = PetClipId.Idle
    private var frameIndex = 0
    private var lastFrameSwitchMs = 0L
    private var lastTickMs = 0L
    private var tickerJob: Job? = null
    private var onStep: ((Long, Float) -> PetBehaviorSnapshot)? = null
    private var revisionCounter = 0L

    fun bindStep(stepper: (Long, Float) -> PetBehaviorSnapshot) {
        onStep = stepper
    }

    fun setPack(next: LoadedPetPack<Img>) {
        val old = pack
        pack = next
        activeClipId = PetClipId.Idle
        frameIndex = 0
        lastFrameSwitchMs = clockMs()
        lastTickMs = lastFrameSwitchMs
        emitFrame(PetBehaviorSnapshot(), force = true)
        old?.recycle()
        ensureTicker()
    }

    fun currentPack(): LoadedPetPack<Img>? = pack

    fun setPaused(pause: Boolean) {
        if (paused == pause) return
        paused = pause
        if (paused) {
            tickerJob?.cancel()
            tickerJob = null
        } else {
            lastTickMs = clockMs()
            lastFrameSwitchMs = lastTickMs
            ensureTicker()
        }
    }

    fun stepNow() {
        val now = clockMs()
        val snap = onStep?.invoke(now, 0f) ?: return
        emitFrame(snap, force = true)
    }

    fun release() {
        paused = true
        tickerJob?.cancel()
        tickerJob = null
        val old = pack
        pack = null
        _frameState.value = PetSpriteFrameState()
        old?.recycle()
    }

    private fun ensureTicker() {
        if (paused || pack == null || tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive && !paused && pack != null) {
                val now = clockMs()
                val dt = ((now - lastTickMs).coerceIn(0L, 60L)) / 1000f
                lastTickMs = now
                val snap = onStep?.invoke(now, dt) ?: PetBehaviorSnapshot()
                val delayMs = advanceAndEmit(snap, now)
                delay(delayMs)
            }
        }
    }

    private fun advanceAndEmit(snap: PetBehaviorSnapshot, nowMs: Long): Long {
        val loaded = pack ?: return IdlePollMs
        val clip = loaded.clipFor(snap.clipId)
        var changed = false
        if (snap.clipId != activeClipId) {
            activeClipId = snap.clipId
            frameIndex = 0
            lastFrameSwitchMs = nowMs
            changed = true
        } else if (clip.frames.size > 1 && nowMs - lastFrameSwitchMs >= clip.frameDurationMs) {
            val nextIdx = frameIndex + 1
            frameIndex = if (nextIdx < clip.frames.size) nextIdx else if (clip.loop) 0 else clip.frames.lastIndex
            lastFrameSwitchMs = nowMs
            changed = true
        }
        emitFrame(snap, force = changed)
        return if (snap.highFrequency) HighFreqTickMs else clip.frameDurationMs.coerceIn(MinIdleTickMs, MaxIdleTickMs)
    }

    private fun emitFrame(snap: PetBehaviorSnapshot, force: Boolean) {
        val loaded = pack ?: return
        val clip = loaded.clipFor(snap.clipId)
        val safeIdx = frameIndex.coerceIn(0, clip.frames.lastIndex)
        val frame = clip.frames[safeIdx]
        val flipX = snap.facing != loaded.defaultFacing
        val prev = _frameState.value
        if (!force && prev.frame === frame && prev.flipX == flipX &&
            prev.tiltDeg == snap.tiltDeg && prev.scaleX == snap.scaleX && prev.scaleY == snap.scaleY
        ) {
            return
        }
        _frameState.value = PetSpriteFrameState(
            frame = frame,
            clipId = clip.id,
            flipX = flipX,
            tiltDeg = snap.tiltDeg,
            scaleX = snap.scaleX,
            scaleY = snap.scaleY,
            revision = ++revisionCounter,
        )
    }
}

private const val HighFreqTickMs = 16L
private const val MinIdleTickMs = 50L
private const val MaxIdleTickMs = 160L
private const val IdlePollMs = 100L
