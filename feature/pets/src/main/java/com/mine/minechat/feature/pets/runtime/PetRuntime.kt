package com.mine.minechat.feature.pets.runtime

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.unit.IntRect
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.model
import com.mine.minechat.feature.pets.model.PetEnvelope
import com.mine.minechat.feature.pets.model.PetGaze
import com.mine.minechat.feature.pets.model.PetGlSession
import com.mine.minechat.feature.pets.model.PetModelStore
import com.mine.minechat.feature.pets.overlay.PetAnchor
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.overlay.PetOverlayPhase
import com.mine.minechat.feature.pets.overlay.PetOverlayService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 桌宠双宿主运行时总控：单例持有唯一 [PetGlSession] 与物理屏幕坐标，按开关在前台应用内与后台悬浮窗间无缝移交。
 */
internal class PetRuntime(
    context: Context,
    private val configuration: PetConfiguration,
    private val interaction: PetInteraction,
    private val models: PetModelStore,
    private val controller: PetOverlayController,
    private val foreground: PetForegroundTracker,
    private val positionStore: PetPositionStore,
    val glSession: PetGlSession,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _renderState = MutableStateFlow(PetHostRenderState())
    val renderState: StateFlow<PetHostRenderState> = _renderState.asStateFlow()

    private var modelObserveJob: Job? = null
    private var handoffTimeoutJob: Job? = null
    private var serviceStarted = false
    private var screenOff = false
    private var currentMetrics = positionStore.displayMetrics()
    private val screenPower = PetScreenPowerObserver(appContext) { off ->
        screenOff = off
        updatePauseState()
    }

    init {
        glSession.volumeProvider = { interaction.volume }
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

    fun onHostFirstFrame(host: PetHostMode) {
        if (!controller.state.value.active) return
        handoffTimeoutJob?.cancel()
        handoffTimeoutJob = null
        _renderState.update { current ->
            when (host) {
                PetHostMode.InApp -> if (current.targetHost == PetHostMode.InApp) current.copy(overlayMounted = false) else current
                PetHostMode.Overlay -> if (current.targetHost == PetHostMode.Overlay) current.copy(inAppMounted = false) else current
                PetHostMode.None -> current
            }
        }
        controller.running()
        updatePauseState()
    }

    fun onHostRenderError(message: String = "模型无法显示，可在模型页更换模型") {
        if (controller.state.value.active) fail(message)
    }

    fun moveTo(rawX: Int, rawY: Int, persist: Boolean) {
        val fit = _renderState.value.windowFit ?: return
        val metrics = currentMetrics
        val (nx, ny) = fit.bodyBounds.clampWindowPosition(rawX, rawY, 0, 0, metrics.screenWidth, metrics.screenHeight)
        _renderState.update { it.copy(windowX = nx, windowY = ny) }
        publishAnchor(fit, nx, ny, metrics)
        if (persist) positionStore.save(nx, ny)
    }

    fun refreshDisplayMetrics() {
        currentMetrics = positionStore.displayMetrics()
        val state = _renderState.value
        val fit = state.windowFit ?: return
        val (nx, ny) = fit.bodyBounds.clampWindowPosition(
            state.windowX, state.windowY, 0, 0, currentMetrics.screenWidth, currentMetrics.screenHeight,
        )
        _renderState.update { it.copy(windowX = nx, windowY = ny) }
        publishAnchor(fit, nx, ny, currentMetrics)
    }

    fun lookAtScreenPoint(screenX: Float, screenY: Float) {
        val state = _renderState.value
        val fit = state.windowFit ?: return
        val body = fit.bodyBounds
        PetGaze.direction(
            screenX, screenY, state.windowX + body.left, state.windowY + body.top,
            body.width, body.height, currentMetrics.screenWidth, currentMetrics.screenHeight,
        )?.let(glSession::lookAt)
    }

    private fun activate() {
        screenPower.start()
        currentMetrics = positionStore.displayMetrics()
        modelObserveJob?.cancel()
        modelObserveJob = scope.launch {
            configuration.catalog.filter { it.loaded }
                .map { c -> c.model?.path?.takeIf { c.binding != null }?.let { it to c.settings.resolution } }
                .distinctUntilChanged()
                .collectLatest { selected -> loadSelectedModel(selected?.first, selected?.second?.pixels) }
        }
        syncHosts()
    }

    private suspend fun loadSelectedModel(path: String?, resolutionPixels: Int?) {
        try {
            val loaded = models.load(path)
            if (loaded == null || path == null) {
                fail("请检查桌宠模型和绑定目标")
                return
            }
            if (!controller.state.value.active) return
            controller.loading()
            controller.renderedPath = path
            currentMetrics = positionStore.displayMetrics()
            val nominal = (min(currentMetrics.screenWidth, currentMetrics.screenHeight) * DefaultSizeRatio)
                .roundToInt().coerceAtLeast(MinNominalPx)
            glSession.loadModel(loaded, resolutionPixels, nominal, ::onModelLoaded) {
                fail("模型无法显示，可在模型页更换模型")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("Pets", "加载桌宠模型失败", e)
            fail("无法启动桌宠")
        }
    }

    private fun onModelLoaded(fit: PetEnvelope.WindowFit) {
        if (!controller.state.value.active) return
        val metrics = currentMetrics
        val saved = positionStore.load()
        val (x, y) = if (saved != null) {
            fit.bodyBounds.clampWindowPosition(saved.first, saved.second, 0, 0, metrics.screenWidth, metrics.screenHeight)
        } else {
            fit.bodyBounds.defaultWindowPosition(
                metrics.safeArea.left, metrics.safeArea.top, metrics.safeArea.right, metrics.safeArea.bottom,
            )
        }
        _renderState.update {
            it.copy(active = true, windowFit = fit, windowX = x, windowY = y, revision = it.revision + 1)
        }
        publishAnchor(fit, x, y, metrics)
        syncHosts()
        if (_renderState.value.targetHost == PetHostMode.None) controller.running()
    }

    private fun deactivate() {
        handoffTimeoutJob?.cancel()
        handoffTimeoutJob = null
        modelObserveJob?.cancel()
        modelObserveJob = null
        screenPower.stop()
        _renderState.value = PetHostRenderState()
        syncOverlayService(need = false)
        glSession.release()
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
        if (transition.handoffTarget != null) {
            handoffTimeoutJob?.cancel()
            handoffTimeoutJob = scope.launch {
                delay(HandoffFallbackMillis)
                onHostFirstFrame(transition.handoffTarget)
            }
        } else if (transition.markRunningNow) {
            handoffTimeoutJob?.cancel()
            handoffTimeoutJob = null
            if (controller.state.value.phase == PetOverlayPhase.Starting) controller.running()
        }
        updatePauseState()
    }

    private fun updatePauseState() {
        val state = _renderState.value
        glSession.setPaused(screenOff || !state.active || (!state.inAppMounted && !state.overlayMounted))
    }

    private fun publishAnchor(fit: PetEnvelope.WindowFit, windowX: Int, windowY: Int, metrics: PetDisplayMetrics) {
        val body = fit.bodyBounds
        val bodyRect = IntRect(windowX + body.left, windowY + body.top, windowX + body.right, windowY + body.bottom)
        controller.anchor.value = PetAnchor(bodyRect, metrics.safeArea, metrics.screenHeight)
    }

    private fun syncOverlayService(need: Boolean) {
        if (need && !serviceStarted) {
            try {
                appContext.startForegroundService(Intent(appContext, PetOverlayService::class.java))
                serviceStarted = true
            } catch (e: RuntimeException) {
                MineLog.w("Pets", "无法启动后台悬浮窗服务", e)
            }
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

    private companion object {
        const val DefaultSizeRatio = 0.42f
        const val MinNominalPx = 120
        const val HandoffFallbackMillis = 240L
    }
}
