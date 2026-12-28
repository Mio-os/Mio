package com.mine.mio.core.pets.engine

import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetContentInsets
import com.mine.mio.core.pets.pack.PetFacing
import com.mine.mio.core.pets.pack.PetRect
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

enum class PetAgentMood { Idle, Thinking, Working, Waiting, Done, Error }

data class PetBubbleMessage(
    val text: String,
    val clickable: Boolean = false,
    val expiresAtMs: Long? = null,
)

data class PetBehaviorSnapshot(
    val x: Int = 0,
    val y: Int = 0,
    val clipId: PetClipId = PetClipId.Idle,
    val facing: PetFacing = PetFacing.Right,
    val tiltDeg: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val peekingEdge: PetEdge? = null,
    val bubble: PetBubbleMessage? = null,
    val highFrequency: Boolean = false,
)

class PetBehaviorEngine(
    private val randomFloat: () -> Float = { Random.nextFloat() },
) {
    private sealed interface Mode {
        data class Idle(val untilMs: Long) : Mode
        data class Walk(val dir: Int, val untilMs: Long, val manual: Boolean = false) : Mode
        data class Climb(val edge: PetEdge, val dirY: Int, val untilMs: Long) : Mode
        data class Peek(val edge: PetEdge) : Mode
        data class Drag(val tiltDeg: Float) : Mode
        data class Fling(val vx: Float, val vy: Float) : Mode
        data class Action(val clip: PetClipId, val untilMs: Long, val squash: Boolean = false) : Mode
        data class AgentBurst(val clip: PetClipId, val untilMs: Long) : Mode
    }

    private var metrics = PetDisplayMetrics(1080, 2400, PetRect(0, 0, 1080, 2400))
    private var size = PetWindowSize(240, 240)
    private var autoRoam = true
    private var hasClimbClip = false
    private var hasPeekClip = false
    private var contentInsets = PetContentInsets()
    private var posX = 0f
    private var posY = 0f
    private var facing = PetFacing.Right
    private var mode: Mode = Mode.Idle(0L)
    private var agentMood = PetAgentMood.Idle
    private var bubble: PetBubbleMessage? = null

    private fun playBounds(): PetRect = petPlayBounds(metrics, size, contentInsets)

    fun configure(nextMetrics: PetDisplayMetrics, nextSize: PetWindowSize, keepPosition: Boolean, nowMs: Long) {
        metrics = nextMetrics
        size = nextSize
        val bounds = playBounds()
        if (!keepPosition) {
            val (dx, dy) = defaultPetPosition(size, metrics.safeArea)
            posX = dx.toFloat()
            posY = dy.toFloat()
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        } else {
            val currentMode = mode
            if (currentMode is Mode.Peek) {
                posX = peekWindowX(currentMode.edge, size, metrics.screenWidth).toFloat()
                val (_, cy) = clampPetPosition(0, posY.roundToInt(), size, bounds)
                posY = cy.toFloat()
            } else {
                val (cx, cy) = clampPetPosition(posX.roundToInt(), posY.roundToInt(), size, bounds)
                posX = cx.toFloat()
                posY = cy.toFloat()
            }
        }
    }

    fun setPosition(x: Int, y: Int, nowMs: Long) {
        val bounds = playBounds()
        val edge = if (hasPeekClip) peekEdgeIfNear(x, size, metrics.screenWidth, contentInsets) else null
        if (edge != null) {
            posX = peekWindowX(edge, size, metrics.screenWidth).toFloat()
            val (_, cy) = clampPetPosition(0, y, size, bounds)
            posY = cy.toFloat()
            facing = if (edge == PetEdge.Left) PetFacing.Right else PetFacing.Left
            mode = Mode.Peek(edge)
        } else {
            val (cx, cy) = clampPetPosition(x, y, size, bounds)
            posX = cx.toFloat()
            posY = cy.toFloat()
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        }
    }

    fun setAutoRoam(enabled: Boolean, nowMs: Long) {
        autoRoam = enabled
        if (!enabled && (mode is Mode.Walk || mode is Mode.Climb)) {
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        }
    }

    fun setCapabilities(
        hasClimbClip: Boolean,
        hasPeekClip: Boolean = false,
        contentInsets: PetContentInsets = PetContentInsets(),
        nowMs: Long,
    ) {
        this.hasClimbClip = hasClimbClip
        this.hasPeekClip = hasPeekClip
        this.contentInsets = contentInsets
        val bounds = playBounds()
        if (!hasClimbClip && mode is Mode.Climb) {
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        }
        val peek = mode as? Mode.Peek
        if (!hasPeekClip && peek != null) {
            posX = unpeekWindowX(peek.edge, size, bounds).toFloat()
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        } else if (peek == null) {
            val (cx, cy) = clampPetPosition(posX.roundToInt(), posY.roundToInt(), size, bounds)
            posX = cx.toFloat()
            posY = cy.toFloat()
        }
    }

    fun onAgentMood(mood: PetAgentMood, summary: String?, line: String?, nowMs: Long) {
        when (mood) {
            PetAgentMood.Done -> {
                agentMood = PetAgentMood.Idle
                if (mode !is Mode.Drag && mode !is Mode.Fling && mode !is Mode.Peek) {
                    mode = Mode.AgentBurst(PetClipId.Done, nowMs + AgentBurstMs)
                }
                val text = summary?.takeIf { it.isNotBlank() } ?: line
                if (!text.isNullOrBlank()) {
                    bubble = PetBubbleMessage(text, clickable = summary != null, expiresAtMs = nowMs + ResultBubbleMs)
                }
            }
            PetAgentMood.Error -> {
                agentMood = PetAgentMood.Idle
                if (mode !is Mode.Drag && mode !is Mode.Fling && mode !is Mode.Peek) {
                    mode = Mode.AgentBurst(PetClipId.Error, nowMs + AgentBurstMs)
                }
                val text = summary?.takeIf { it.isNotBlank() } ?: line
                if (!text.isNullOrBlank()) {
                    bubble = PetBubbleMessage(text, clickable = summary != null, expiresAtMs = nowMs + ResultBubbleMs)
                }
            }
            PetAgentMood.Waiting -> {
                agentMood = mood
                val text = summary ?: line ?: "待确认"
                bubble = PetBubbleMessage(text, clickable = true, expiresAtMs = null)
            }
            PetAgentMood.Thinking, PetAgentMood.Working -> {
                agentMood = mood
                if (mode is Mode.Walk || mode is Mode.Climb) {
                    mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
                }
                if (bubble?.clickable == false) bubble = null
            }
            PetAgentMood.Idle -> {
                agentMood = mood
                if (bubble?.expiresAtMs == null && bubble?.clickable == true) {
                    bubble = null
                }
            }
        }
    }

    fun onDragStart() {
        mode = Mode.Drag(0f)
    }

    fun onDragMove(rawX: Int, rawY: Int, vx: Float) {
        val bounds = playBounds()
        val peekMargin = (size.width * 0.55f).roundToInt()
        val minX = if (hasPeekClip) minOf(bounds.left, -peekMargin) else bounds.left
        val maxX = if (hasPeekClip) maxOf(bounds.right - size.width, metrics.screenWidth - size.width + peekMargin)
            else (bounds.right - size.width).coerceAtLeast(minX)
        val minY = bounds.top
        val maxY = (bounds.bottom - size.height).coerceAtLeast(minY)
        posX = rawX.coerceIn(minX, maxX).toFloat()
        posY = rawY.coerceIn(minY, maxY).toFloat()
        if (abs(vx) > 60f) facing = if (vx > 0f) PetFacing.Right else PetFacing.Left
        val tilt = (vx / 1400f * 14f).coerceIn(-16f, 16f)
        mode = Mode.Drag(tilt)
    }

    fun onDragEnd(vx: Float, vy: Float, nowMs: Long): Boolean {
        val bounds = playBounds()
        val edge = if (hasPeekClip) peekEdgeIfNear(posX.roundToInt(), size, metrics.screenWidth, contentInsets) else null
        if (edge != null) {
            posX = peekWindowX(edge, size, metrics.screenWidth).toFloat()
            val (_, cy) = clampPetPosition(0, posY.roundToInt(), size, bounds)
            posY = cy.toFloat()
            facing = if (edge == PetEdge.Left) PetFacing.Right else PetFacing.Left
            mode = Mode.Peek(edge)
            return true
        }
        val speedSq = vx * vx + vy * vy
        if (speedSq >= FlingThresholdSq) {
            mode = Mode.Fling(vx.coerceIn(-MaxFlingSpeed, MaxFlingSpeed), vy.coerceIn(-MaxFlingSpeed, MaxFlingSpeed))
            return false
        }
        val (cx, cy) = clampPetPosition(posX.roundToInt(), posY.roundToInt(), size, bounds)
        posX = cx.toFloat()
        posY = cy.toFloat()
        mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        return true
    }

    /** 若处于贴边探头态则滑回屏内并消费点击；否则返回 false 交由宿主展开菜单。 */
    fun onTap(nowMs: Long): Boolean {
        val current = mode as? Mode.Peek ?: return false
        posX = unpeekWindowX(current.edge, size, playBounds()).toFloat()
        mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        return true
    }

    fun onPoke(line: String?, nowMs: Long) {
        playAction(PetClipId.Poke, line, PokeDurationMs, nowMs)
    }

    fun playAction(clip: PetClipId, line: String?, durationMs: Long = ActionDurationMs, nowMs: Long) {
        if (mode is Mode.Peek) onTap(nowMs)
        when (clip) {
            PetClipId.Idle -> mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
            PetClipId.Walk -> startWalk(nowMs)
            else -> mode = Mode.Action(clip, nowMs + durationMs, squash = clip == PetClipId.Poke)
        }
        if (!line.isNullOrBlank()) {
            bubble = PetBubbleMessage(line, clickable = false, expiresAtMs = nowMs + LineBubbleMs)
        }
    }

    private fun startWalk(nowMs: Long) {
        val bounds = playBounds()
        val minX = bounds.left
        val maxX = (bounds.right - size.width).coerceAtLeast(minX)
        val dir = when {
            posX <= minX + EdgeSnapPx -> 1
            posX >= maxX - EdgeSnapPx -> -1
            else -> if (facing == PetFacing.Right) 1 else -1
        }
        facing = if (dir > 0) PetFacing.Right else PetFacing.Left
        mode = Mode.Walk(dir, nowMs + randomRangeMs(WalkMinMs, WalkMaxMs), manual = true)
    }

    fun dismissBubble() {
        bubble = null
    }

    fun tick(nowMs: Long, dtSec: Float): PetBehaviorSnapshot {
        val dt = dtSec.coerceIn(0f, MaxTickDtSec)
        bubble?.expiresAtMs?.let { exp -> if (nowMs >= exp) bubble = null }

        when (val current = mode) {
            is Mode.Fling -> {
                val step = stepFlingPhysics(posX, posY, current.vx, current.vy, dt, size, playBounds())
                posX = step.x
                posY = step.y
                if (abs(step.vx) > 25f) facing = if (step.vx > 0f) PetFacing.Right else PetFacing.Left
                mode = if (step.settled) {
                    Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
                } else {
                    Mode.Fling(step.vx, step.vy)
                }
            }
            is Mode.Action -> {
                if (nowMs >= current.untilMs) {
                    mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
                }
            }
            is Mode.AgentBurst -> {
                if (nowMs >= current.untilMs) {
                    mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
                }
            }
            is Mode.Walk -> stepWalk(current, nowMs, dt)
            is Mode.Climb -> stepClimb(current, nowMs, dt)
            is Mode.Idle -> {
                if (autoRoam && agentMood == PetAgentMood.Idle && nowMs >= current.untilMs) {
                    startNextRoam(nowMs)
                }
            }
            is Mode.Drag, is Mode.Peek -> Unit
        }
        return snapshot()
    }

    fun snapshot(): PetBehaviorSnapshot {
        val current = mode
        val clip = resolveClip(current)
        val tilt = (current as? Mode.Drag)?.tiltDeg ?: 0f
        val (sx, sy) = when (current) {
            is Mode.Drag -> 0.96f to 1.05f
            is Mode.Action -> if (current.squash) 1.06f to 0.94f else 1f to 1f
            else -> 1f to 1f
        }
        val highFreq = current is Mode.Fling || current is Mode.Walk || current is Mode.Climb || current is Mode.Drag
        return PetBehaviorSnapshot(
            x = posX.roundToInt(),
            y = posY.roundToInt(),
            clipId = clip,
            facing = facing,
            tiltDeg = tilt,
            scaleX = sx,
            scaleY = sy,
            peekingEdge = (current as? Mode.Peek)?.edge,
            bubble = bubble,
            highFrequency = highFreq,
        )
    }

    private fun resolveClip(current: Mode): PetClipId = when (current) {
        is Mode.Drag -> PetClipId.Drag
        is Mode.Fling -> PetClipId.Fall
        is Mode.Peek -> PetClipId.Peek
        is Mode.Action -> current.clip
        is Mode.AgentBurst -> current.clip
        is Mode.Climb -> PetClipId.Climb
        is Mode.Walk -> PetClipId.Walk
        is Mode.Idle -> when (agentMood) {
            PetAgentMood.Thinking -> PetClipId.Thinking
            PetAgentMood.Working -> PetClipId.Working
            PetAgentMood.Waiting -> PetClipId.Waiting
            PetAgentMood.Done -> PetClipId.Done
            PetAgentMood.Error -> PetClipId.Error
            PetAgentMood.Idle -> PetClipId.Idle
        }
    }

    private fun startNextRoam(nowMs: Long) {
        val bounds = playBounds()
        val minX = bounds.left
        val maxX = (bounds.right - size.width).coerceAtLeast(minX)
        val nearLeft = posX <= minX + EdgeSnapPx
        val nearRight = posX >= maxX - EdgeSnapPx
        if (hasClimbClip && (nearLeft || nearRight) && randomFloat() < ClimbProbability) {
            val edge = if (nearLeft) PetEdge.Left else PetEdge.Right
            val midY = bounds.top + bounds.height / 2
            val dirY = if (posY > midY) -1 else 1
            facing = if (edge == PetEdge.Left) PetFacing.Left else PetFacing.Right
            mode = Mode.Climb(edge, dirY, nowMs + randomRangeMs(ClimbMinMs, ClimbMaxMs))
            return
        }
        val dir = when {
            nearLeft -> 1
            nearRight -> -1
            else -> if (randomFloat() < 0.5f) -1 else 1
        }
        facing = if (dir > 0) PetFacing.Right else PetFacing.Left
        mode = Mode.Walk(dir, nowMs + randomRangeMs(WalkMinMs, WalkMaxMs))
    }

    private fun stepWalk(current: Mode.Walk, nowMs: Long, dt: Float) {
        if ((!current.manual && !autoRoam) || agentMood != PetAgentMood.Idle || nowMs >= current.untilMs) {
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
            return
        }
        val bounds = playBounds()
        val minX = bounds.left.toFloat()
        val maxX = (bounds.right - size.width).coerceAtLeast(bounds.left).toFloat()
        val nextX = posX + current.dir * walkSpeedPxPerSec() * dt
        when {
            nextX <= minX -> {
                posX = minX
                mode = if (!current.manual && hasClimbClip && randomFloat() < ClimbProbability) {
                    facing = PetFacing.Left
                    Mode.Climb(PetEdge.Left, -1, nowMs + randomRangeMs(ClimbMinMs, ClimbMaxMs))
                } else if (current.untilMs - nowMs < EdgeTurnMinRemainMs) {
                    Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
                } else {
                    facing = PetFacing.Right
                    Mode.Walk(1, current.untilMs, manual = current.manual)
                }
            }
            nextX >= maxX -> {
                posX = maxX
                mode = if (!current.manual && hasClimbClip && randomFloat() < ClimbProbability) {
                    facing = PetFacing.Right
                    Mode.Climb(PetEdge.Right, -1, nowMs + randomRangeMs(ClimbMinMs, ClimbMaxMs))
                } else if (current.untilMs - nowMs < EdgeTurnMinRemainMs) {
                    Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
                } else {
                    facing = PetFacing.Left
                    Mode.Walk(-1, current.untilMs, manual = current.manual)
                }
            }
            else -> posX = nextX
        }
    }

    private fun walkSpeedPxPerSec(): Float =
        (metrics.screenWidth * WalkSpeedScreenRatio).coerceIn(MinWalkSpeedPxPerSec, MaxWalkSpeedPxPerSec)

    private fun stepClimb(current: Mode.Climb, nowMs: Long, dt: Float) {
        if (!autoRoam || agentMood != PetAgentMood.Idle || nowMs >= current.untilMs) {
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
            return
        }
        val bounds = playBounds()
        val minY = bounds.top.toFloat()
        val maxY = (bounds.bottom - size.height).coerceAtLeast(bounds.top).toFloat()
        posX = if (current.edge == PetEdge.Left) {
            bounds.left.toFloat()
        } else {
            (bounds.right - size.width).coerceAtLeast(bounds.left).toFloat()
        }
        val nextY = posY + current.dirY * ClimbSpeedPxPerSec * dt
        if (nextY <= minY || nextY >= maxY) {
            posY = nextY.coerceIn(minY, maxY)
            mode = Mode.Idle(nowMs + randomRangeMs(IdleMinMs, IdleMaxMs))
        } else {
            posY = nextY
        }
    }

    private fun randomRangeMs(minMs: Long, maxMs: Long): Long =
        minMs + ((maxMs - minMs) * randomFloat().coerceIn(0f, 1f)).toLong()
}

private const val MaxTickDtSec = 0.05f
private const val IdleMinMs = 5_000L
private const val IdleMaxMs = 12_000L
private const val WalkMinMs = 2_800L
private const val WalkMaxMs = 6_000L
private const val ClimbMinMs = 2_200L
private const val ClimbMaxMs = 4_800L
private const val PokeDurationMs = 900L
private const val ActionDurationMs = 2_400L
private const val EdgeTurnMinRemainMs = 400L
private const val AgentBurstMs = 2_600L
private const val LineBubbleMs = 3_200L
private const val ResultBubbleMs = 6_500L
private const val EdgeSnapPx = 28
private const val ClimbProbability = 0.38f
private const val WalkSpeedScreenRatio = 0.20f
private const val MinWalkSpeedPxPerSec = 140f
private const val MaxWalkSpeedPxPerSec = 260f
private const val ClimbSpeedPxPerSec = 78f
private const val FlingThresholdSq = 450f * 450f
private const val MaxFlingSpeed = 2400f
