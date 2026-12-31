package com.mine.mio.feature.pets.runtime

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.ui.unit.IntRect
import com.mine.mio.core.model.PetSize
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.pets.engine.PetAgentMood
import com.mine.mio.core.pets.engine.PetBehaviorEngine
import com.mine.mio.core.pets.engine.PetBehaviorSnapshot
import com.mine.mio.core.pets.engine.PetDisplayMetrics
import com.mine.mio.core.pets.engine.PetPackSession
import com.mine.mio.core.pets.engine.PetWindowSize
import com.mine.mio.core.pets.engine.petVisibleRect
import com.mine.mio.core.pets.engine.solvePetWindowSize
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetContentInsets
import com.mine.mio.feature.pets.PetConfiguration
import com.mine.mio.feature.pets.PetInteraction
import com.mine.mio.feature.pets.PetProgress
import com.mine.mio.feature.pets.model
import com.mine.mio.feature.pets.overlay.PetAnchor
import com.mine.mio.feature.pets.overlay.PetOverlayController
import com.mine.mio.feature.pets.overlay.PetOverlayPhase
import com.mine.mio.feature.pets.overlay.PetOverlayService
import com.mine.mio.feature.pets.pack.PetPackStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 桌宠双宿主运行时总控：
 * - 单例持有 [PetPackSession] 与 [PetBehaviorEngine]；
 * - 响应 Agent 实时阶段、物理拖拽/甩抛/贴边探头、自主漫游，并在应用内与后台悬浮窗间瞬时切换。
 */
internal class PetRuntime(
    context: Context,
    private val configuration: PetConfiguration,
    private val interaction: PetInteraction,
    private val store: PetPackStore,
    private val controller: PetOverlayController,
    private val foreground: PetForegroundTracker,
    private val positionStore: PetPositionStore,
    val packSession: PetPackSession<Bitmap>,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine = PetBehaviorEngine()

    private val _renderState = MutableStateFlow(PetHostRenderState())
    val renderState: StateFlow<PetHostRenderState> = _renderState.asStateFlow()

    private var packObserveJob: Job? = null
    private var agentObserveJob: Job? = null
    private var outcomeObserveJob: Job? = null
    private var serviceStarted = false
    private var screenOff = false
    private var currentMetrics = positionStore.displayMetrics()
    private val screenPower = PetScreenPowerObserver(appContext) { off ->
        screenOff = off
        updatePauseState()
    }

    init {
        packSession.bindStep(::stepBehavior)
        controller.bindRuntime(onStart = ::activate, onStop = ::deactivate)
        scope.launch {
            combine(
                controller.state.map { it.active }.distinctUntilChanged(),
                foreground.state,
                configuration.catalog.map { it.settings.showInApp to it.settings.showOutsideApp }.distinctUntilChanged(),
            ) { active, lifecycle, (inApp, outside) -> HostInputs(active, lifecycle, inApp, outside) }
                .collect { inputs ->
                    if (inputs.active && !inputs.showInApp && !inputs.showOutsideApp) controller.stop()
                    else syncHosts()
                }
        }
        scope.launch {
            configuration.catalog.map { it.settings.autoRoam }.distinctUntilChanged().collect { roam ->
                engine.setAutoRoam(roam, SystemClock.uptimeMillis())
            }
        }
    }

    fun onOverlayPermissionRevoked() {
        syncOverlayService(need = false)
        if (!configuration.catalog.value.settings.showInApp) fail("悬浮窗权限已关闭") else syncHosts()
    }

    fun onOverlayServiceDestroyed() {
        serviceStarted = false
        if (!controller.state.value.active) return
        if (!configuration.catalog.value.settings.showInApp) controller.stop() else syncHosts()
    }

    fun onDragStart() {
        engine.onDragStart()
        packSession.stepNow()
    }

    fun onDragMove(rawX: Int, rawY: Int, vx: Float) {
        engine.onDragMove(rawX, rawY, vx)
        packSession.stepNow()
    }

    fun onDragEnd(vx: Float, vy: Float) {
        val settled = engine.onDragEnd(vx, vy, SystemClock.uptimeMillis())
        packSession.stepNow()
        if (settled) {
            val snap = engine.snapshot()
            positionStore.save(snap.x, snap.y)
        }
    }

    /** 返回 true 表示点击已被「解除贴边探头」消费，宿主无需再弹快捷菜单。 */
    fun onTapPet(): Boolean {
        val consumed = engine.onTap(SystemClock.uptimeMillis())
        if (consumed) {
            packSession.stepNow()
            val snap = engine.snapshot()
            positionStore.save(snap.x, snap.y)
        }
        return consumed
    }

    fun onPokePet() {
        val line = packSession.currentPack()?.randomLine(PetClipId.Poke)
        engine.onPoke(line, SystemClock.uptimeMillis())
        packSession.stepNow()
    }

    fun availableClips(): List<PetClipId> {
        val keys = packSession.currentPack()?.clips?.keys ?: return listOf(PetClipId.Idle)
        return PetClipId.entries.filter { it in keys }
    }

    fun triggerRandomInteraction() {
        val pack = packSession.currentPack() ?: return
        val candidates = InteractiveClips.filter { it in pack.clips }
        val clip = if (candidates.isNotEmpty()) candidates.random() else PetClipId.Poke
        val line = pack.randomLine(clip) ?: pack.randomLine(PetClipId.Poke)
        engine.playAction(clip, line, nowMs = SystemClock.uptimeMillis())
        packSession.stepNow()
    }

    fun playAction(clip: PetClipId) {
        val line = packSession.currentPack()?.randomLine(clip)
        engine.playAction(clip, line, nowMs = SystemClock.uptimeMillis())
        packSession.stepNow()
    }

    fun dismissBubble() {
        engine.dismissBubble()
        packSession.stepNow()
    }

    fun refreshDisplayMetrics() {
        currentMetrics = positionStore.displayMetrics()
        val loaded = packSession.currentPack() ?: return
        val size = solvePetWindowSize(
            loaded.frameWidth,
            loaded.frameHeight,
            currentMetrics.screenWidth,
            currentMetrics.screenHeight,
            configuration.catalog.value.settings.effectiveSizePercent,
        )
        engine.configure(currentMetrics, size, keepPosition = true, nowMs = SystemClock.uptimeMillis())
        val snap = engine.snapshot()
        _renderState.update { it.copy(windowSize = size, windowX = snap.x, windowY = snap.y, peekingEdge = snap.peekingEdge) }
        publishAnchor(size, snap.x, snap.y, currentMetrics)
    }

    private fun activate() {
        screenPower.start()
        currentMetrics = positionStore.displayMetrics()
        engine.setAutoRoam(configuration.catalog.value.settings.autoRoam, SystemClock.uptimeMillis())
        packObserveJob?.cancel()
        packObserveJob = scope.launch {
            configuration.catalog.filter { it.loaded }
                .map { c -> c.model?.path?.takeIf { c.binding != null }?.let { it to c.settings.effectiveSizePercent } }
                .distinctUntilChanged()
                .collectLatest { selected -> loadSelectedPack(selected?.first, selected?.second) }
        }
        observeAgentState()
        syncHosts()
    }

    private fun observeAgentState() {
        agentObserveJob?.cancel()
        agentObserveJob = scope.launch {
            interaction.state.map { it.tasks.active?.progress }.distinctUntilChanged().collect { progress ->
                val mood = when (progress) {
                    PetProgress.Request, PetProgress.Thinking -> PetAgentMood.Thinking
                    PetProgress.Calling, PetProgress.Replying -> PetAgentMood.Working
                    PetProgress.Confirmation -> PetAgentMood.Waiting
                    null -> PetAgentMood.Idle
                }
                val clipForLine = when (mood) {
                    PetAgentMood.Thinking -> PetClipId.Thinking
                    PetAgentMood.Working -> PetClipId.Working
                    PetAgentMood.Waiting -> PetClipId.Waiting
                    else -> null
                }
                val line = clipForLine?.let { packSession.currentPack()?.randomLine(it) }
                engine.onAgentMood(mood, summary = progress?.label.takeIf { mood == PetAgentMood.Waiting }, line = line, nowMs = SystemClock.uptimeMillis())
                packSession.stepNow()
            }
        }
        outcomeObserveJob?.cancel()
        outcomeObserveJob = scope.launch {
            interaction.outcomes.collect { outcome ->
                val clip = if (outcome.success) PetClipId.Done else PetClipId.Error
                val line = packSession.currentPack()?.randomLine(clip)
                engine.onAgentMood(
                    mood = if (outcome.success) PetAgentMood.Done else PetAgentMood.Error,
                    summary = outcome.summary,
                    line = line,
                    nowMs = SystemClock.uptimeMillis(),
                )
                packSession.stepNow()
            }
        }
    }

    private suspend fun loadSelectedPack(path: String?, sizePercent: Int?) {
        try {
            if (path == null || sizePercent == null) {
                fail("请检查桌宠动画包和绑定目标")
                return
            }
            if (!controller.state.value.active) return
            controller.loading()
            controller.renderedPath = path
            currentMetrics = positionStore.displayMetrics()
            val nominalSize = solvePetWindowSize(256, 256, currentMetrics.screenWidth, currentMetrics.screenHeight, sizePercent)
            val loaded = store.load(path, nominalSize.height)
            if (!controller.state.value.active) {
                loaded.recycle()
                return
            }
            val size = solvePetWindowSize(loaded.frameWidth, loaded.frameHeight, currentMetrics.screenWidth, currentMetrics.screenHeight, sizePercent)
            val now = SystemClock.uptimeMillis()
            val hadWindow = _renderState.value.windowSize != null
            engine.configure(currentMetrics, size, keepPosition = hadWindow, nowMs = now)
            engine.setCapabilities(
                hasClimbClip = PetClipId.Climb in loaded.clips,
                hasPeekClip = PetClipId.Peek in loaded.clips,
                contentInsets = loaded.contentInsets,
                nowMs = now,
            )
            if (!hadWindow) {
                positionStore.load()?.let { (sx, sy) -> engine.setPosition(sx, sy, now) }
            }
            packSession.setPack(loaded)
            val snap = engine.snapshot()
            _renderState.update {
                it.copy(
                    active = true,
                    windowSize = size,
                    windowX = snap.x,
                    windowY = snap.y,
                    peekingEdge = snap.peekingEdge,
                    bubble = snap.bubble,
                    revision = it.revision + 1,
                )
            }
            publishAnchor(size, snap.x, snap.y, currentMetrics)
            syncHosts()
            controller.running()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("Pets", "加载桌宠动画包失败", e)
            fail("动画包无法加载，请在模型页重新选择")
        }
    }

    private fun stepBehavior(nowMs: Long, dtSec: Float): PetBehaviorSnapshot {
        val snap = engine.tick(nowMs, dtSec)
        val cur = _renderState.value
        val size = cur.windowSize
        if (size != null && (cur.windowX != snap.x || cur.windowY != snap.y ||
                cur.peekingEdge != snap.peekingEdge || cur.bubble != snap.bubble)
        ) {
            _renderState.update {
                it.copy(windowX = snap.x, windowY = snap.y, peekingEdge = snap.peekingEdge, bubble = snap.bubble)
            }
            publishAnchor(size, snap.x, snap.y, currentMetrics)
        }
        return snap
    }

    private fun deactivate() {
        packObserveJob?.cancel()
        packObserveJob = null
        agentObserveJob?.cancel()
        agentObserveJob = null
        outcomeObserveJob?.cancel()
        outcomeObserveJob = null
        screenPower.stop()
        _renderState.value = PetHostRenderState()
        syncOverlayService(need = false)
        packSession.release()
        controller.stopped()
    }

    private fun fail(message: String) {
        controller.stoppingWithError(message)
        deactivate()
    }

    private fun syncHosts() {
        val active = controller.state.value.active
        val settings = configuration.catalog.value.settings
        val hasPerm = Settings.canDrawOverlays(appContext)
        val lifecycle = foreground.state.value
        val target = resolvePetHost(active, lifecycle.inForeground, settings.showInApp, settings.showOutsideApp, hasPerm)
        syncOverlayService(need = active && settings.showOutsideApp && hasPerm)

        val transition = transitionPetHost(_renderState.value, target, active, lifecycle.windowFocused)
        _renderState.value = transition.nextState
        if (transition.markRunningNow && controller.state.value.phase == PetOverlayPhase.Starting) {
            controller.running()
        }
        updatePauseState()
    }

    private fun updatePauseState() {
        val state = _renderState.value
        packSession.setPaused(screenOff || !state.active || (!state.inAppMounted && !state.overlayMounted))
    }

    private fun publishAnchor(size: PetWindowSize, windowX: Int, windowY: Int, metrics: PetDisplayMetrics) {
        val insets = packSession.currentPack()?.contentInsets ?: PetContentInsets()
        val rect = petVisibleRect(windowX, windowY, size, insets).toIntRect()
        controller.anchor.value = PetAnchor(rect, metrics.safeArea.toIntRect(), metrics.screenHeight)
    }

    private fun syncOverlayService(need: Boolean) {
        if (need && !serviceStarted) {
            runCatching {
                appContext.startForegroundService(Intent(appContext, PetOverlayService::class.java))
                serviceStarted = true
            }.onFailure { MineLog.w("Pets", "启动后台悬浮窗服务失败", it) }
        } else if (!need && serviceStarted) {
            serviceStarted = false
            runCatching { appContext.stopService(Intent(appContext, PetOverlayService::class.java)) }
        }
    }

    private data class HostInputs(
        val active: Boolean,
        val lifecycle: PetAppLifecycle,
        val showInApp: Boolean,
        val showOutsideApp: Boolean,
    )
}

internal val InteractiveClips = listOf(
    PetClipId.Poke,
    PetClipId.Done,
    PetClipId.Thinking,
    PetClipId.Working,
    PetClipId.Waiting,
    PetClipId.Error,
)
