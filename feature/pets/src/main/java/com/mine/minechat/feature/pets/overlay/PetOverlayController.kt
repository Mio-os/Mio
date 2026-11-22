package com.mine.minechat.feature.pets.overlay

import android.content.Context
import android.content.Intent
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class PetOverlayPhase { Stopped, Starting, Running, Stopping }

internal data class PetOverlayStatus(val phase: PetOverlayPhase = PetOverlayPhase.Stopped, val error: String? = null) {
    val busy get() = phase == PetOverlayPhase.Starting || phase == PetOverlayPhase.Stopping
    val active get() = phase == PetOverlayPhase.Starting || phase == PetOverlayPhase.Running
}

internal class PetOverlayController(
    private val launchService: () -> Unit,
    private val haltService: () -> Boolean,
) {
    constructor(context: Context) : this(
        launchService = { context.startForegroundService(Intent(context, PetOverlayService::class.java)) },
        haltService = { context.stopService(Intent(context, PetOverlayService::class.java)) },
    )

    private val status = MutableStateFlow(PetOverlayStatus())
    val state = status.asStateFlow()
    val anchor = MutableStateFlow<PetAnchor?>(null)
    val activityVisible = MutableStateFlow(false)
    var renderedPath: String? = null

    fun start() {
        if (status.value.phase != PetOverlayPhase.Stopped) return
        loading()
        try {
            launchService()
        } catch (e: RuntimeException) {
            MineLog.w("Pets", "无法启动桌宠服务", e)
            reportFailure("无法启动桌宠")
        }
    }

    fun stop() {
        if (!status.value.active) return
        status.value = PetOverlayStatus(PetOverlayPhase.Stopping)
        if (!haltService()) stopped()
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
