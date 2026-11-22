package com.mine.minechat.feature.pets.overlay

import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class PetOverlayPhase { Stopped, Starting, Running, Stopping }

internal data class PetOverlayStatus(val phase: PetOverlayPhase = PetOverlayPhase.Stopped, val error: String? = null) {
    val busy get() = phase == PetOverlayPhase.Starting || phase == PetOverlayPhase.Stopping
    val active get() = phase == PetOverlayPhase.Starting || phase == PetOverlayPhase.Running
}

internal class PetOverlayController(
    private val launchService: () -> Unit = {},
    private val haltService: () -> Boolean = { true },
) {
    private var runtimeStart: (() -> Unit)? = null
    private var runtimeStop: (() -> Unit)? = null

    private val status = MutableStateFlow(PetOverlayStatus())
    val state = status.asStateFlow()
    val anchor = MutableStateFlow<PetAnchor?>(null)
    val activityVisible = MutableStateFlow(false)
    var renderedPath: String? = null

    fun bindRuntime(onStart: () -> Unit, onStop: () -> Unit) {
        runtimeStart = onStart
        runtimeStop = onStop
    }

    fun start() {
        if (status.value.phase != PetOverlayPhase.Stopped) return
        loading()
        try {
            val runner = runtimeStart
            if (runner != null) runner() else launchService()
        } catch (e: RuntimeException) {
            MineLog.w("Pets", "无法启动桌宠", e)
            reportFailure("无法启动桌宠")
        }
    }

    fun stop() {
        if (!status.value.active) return
        status.value = PetOverlayStatus(PetOverlayPhase.Stopping)
        val stopper = runtimeStop
        if (stopper != null) {
            stopper()
        } else if (!haltService()) {
            stopped()
        }
    }

    fun loading() { status.value = PetOverlayStatus(PetOverlayPhase.Starting) }

    fun running() {
        if (status.value.phase == PetOverlayPhase.Starting) status.value = PetOverlayStatus(PetOverlayPhase.Running)
    }

    fun stopped() {
        renderedPath = null
        anchor.value = null
        activityVisible.value = false
        status.value = status.value.copy(phase = PetOverlayPhase.Stopped)
    }

    fun reportFailure(message: String) { status.value = PetOverlayStatus(error = message) }
    fun stoppingWithError(message: String) { status.value = PetOverlayStatus(PetOverlayPhase.Stopping, message) }
}
