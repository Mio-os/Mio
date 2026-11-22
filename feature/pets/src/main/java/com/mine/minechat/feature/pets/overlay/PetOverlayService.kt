package com.mine.minechat.feature.pets.overlay

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.PetTaskTraceReader
import com.mine.minechat.feature.pets.runtime.PetHostMode
import com.mine.minechat.feature.pets.runtime.PetHostRenderState
import com.mine.minechat.feature.pets.runtime.PetRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * 后台系统悬浮窗前台服务：
 * - 仅在开启「应用外显示」且具备悬浮窗权限时运行；
 * - 前台期间待命不挂窗口，退至后台时按 [PetRuntime.renderState] 同步挂载并接管 Live2D 表面。
 */
class PetOverlayService : Service() {
    private val runtime: PetRuntime by inject()
    private val controller: PetOverlayController by inject()
    private val interaction: PetInteraction by inject()
    private val traces: PetTaskTraceReader by inject()
    private val settings: SettingsRepository by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var observing: Job? = null
    private var window: PetOverlayWindow? = null
    private var controls: PetOverlayControls? = null
    private var owners: PetOverlayOwners? = null
    private var permissionMonitor: AppOpsManager? = null
    private var wasOverlayMounted = false

    private val permissionListener = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch {
            if (!Settings.canDrawOverlays(this@PetOverlayService)) {
                runtime.onOverlayPermissionRevoked()
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == StopPetAction) {
            controller.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!controller.state.value.active) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (observing != null) return START_NOT_STICKY
        if (!Settings.canDrawOverlays(this)) {
            runtime.onOverlayPermissionRevoked()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            publishNotification()
            permissionMonitor = getSystemService(AppOpsManager::class.java)?.also {
                it.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionListener)
            }
            observeRuntime()
        } catch (e: RuntimeException) {
            MineLog.w("Pets", "无法启动后台悬浮窗服务", e)
            runtime.onOverlayPermissionRevoked()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun observeRuntime() {
        observing = scope.launch {
            runtime.renderState.collect(::applyRenderState)
        }
        scope.launch {
            controller.anchor.collect { anchor ->
                if (anchor != null && runtime.renderState.value.overlayMounted) {
                    controls?.onAnchor(anchor)
                }
            }
        }
        scope.launch {
            interaction.state.map { it.badge() }.distinctUntilChanged().collect { badge ->
                if (runtime.renderState.value.overlayMounted) controls?.showStatus(badge)
            }
        }
        scope.launch {
            controller.activityVisible.filter { it }.collect { controls?.onActivityVisible() }
        }
    }

    private fun applyRenderState(state: PetHostRenderState) {
        val fit = state.windowFit
        if (state.overlayMounted && fit != null) {
            if (!Settings.canDrawOverlays(this)) {
                runtime.onOverlayPermissionRevoked()
                stopSelf()
                return
            }
            val host = ensureWindow()
            val reclaim = state.targetHost == PetHostMode.Overlay && wasOverlayMounted
            try {
                host.mount(fit, state.windowX, state.windowY, reclaimSurface = reclaim)
                wasOverlayMounted = true
                controller.anchor.value?.let { controls?.onAnchor(it) }
                controls?.showStatus(interaction.state.value.badge())
            } catch (e: RuntimeException) {
                MineLog.w("Pets", "挂载悬浮桌宠窗口失败", e)
                runtime.onOverlayPermissionRevoked()
                stopSelf()
            }
        } else if (wasOverlayMounted) {
            wasOverlayMounted = false
            controls?.dismiss(keepKeyboard = true)
            controls?.hideBadge()
            window?.unmount()
        }
    }

    private fun ensureWindow(): PetOverlayWindow {
        window?.let { return it }
        val display = PetOverlayDisplay(this)
        val owner = PetOverlayOwners().also { owners = it }
        val surface = PetOverlayControls(this, display, owner, controller, interaction, settings, traces)
            .also { controls = it }
        return PetOverlayWindow(
            display = display,
            runtime = runtime,
            onClick = { if (controller.state.value.phase == PetOverlayPhase.Running) surface.onPetClick() },
            onDismiss = surface::onOutsideTouch,
        ).also { window = it }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        runtime.refreshDisplayMetrics()
    }

    override fun onDestroy() {
        scope.cancel()
        permissionMonitor?.stopWatchingMode(permissionListener)
        controls?.dispose()
        window?.unmount()
        owners?.close()
        wasOverlayMounted = false
        runtime.onOverlayServiceDestroyed()
        super.onDestroy()
    }

    private fun publishNotification() {
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(PetChannel, "桌宠", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, petPanelIntent(this), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 0, Intent(this, PetOverlayService::class.java).setAction(StopPetAction),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = android.R.drawable.ic_menu_view
        val notification = Notification.Builder(this, PetChannel)
            .setSmallIcon(icon)
            .setContentTitle("桌宠正在运行")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), "停止桌宠", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(PetNotificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(PetNotificationId, notification)
        }
    }
}

private const val PetChannel = "pet_overlay"
private const val StopPetAction = "com.mine.minechat.pets.STOP"
private const val PetNotificationId = 2116
