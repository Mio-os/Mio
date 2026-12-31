package com.mine.mio.feature.pets.overlay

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
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.pets.PetInteraction
import com.mine.mio.feature.pets.PetTaskTraceReader
import com.mine.mio.feature.pets.runtime.PetHostRenderState
import com.mine.mio.feature.pets.runtime.PetRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * 后台系统悬浮窗前台服务：
 * - 仅在开启「应用外显示」且具备悬浮窗权限时运行；
 * - 前台期间待命不挂窗口，退至后台时按 [PetRuntime.renderState] 同步挂载 2D 动画包悬浮窗。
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
            runtime.packSession.frameState.collect { frameState ->
                if (runtime.renderState.value.overlayMounted) {
                    window?.updateFrame(frameState)
                }
            }
        }
        scope.launch {
            controller.anchor.collect { anchor ->
                if (anchor != null && runtime.renderState.value.overlayMounted) {
                    controls?.onAnchor(anchor)
                }
            }
        }
        scope.launch {
            combine(
                interaction.state,
                runtime.renderState.map { it.bubble }.distinctUntilChanged(),
            ) { ui, bubble -> ui.badge(bubble) }.distinctUntilChanged().collect { badge ->
                if (runtime.renderState.value.overlayMounted) controls?.showStatus(badge)
            }
        }
        scope.launch {
            controller.activityVisible.filter { it }.collect { controls?.onActivityVisible() }
        }
    }

    private fun applyRenderState(state: PetHostRenderState) {
        val size = state.windowSize
        if (state.overlayMounted && size != null) {
            if (!Settings.canDrawOverlays(this)) {
                runtime.onOverlayPermissionRevoked()
                stopSelf()
                return
            }
            ensureOverlayShell()
            window?.mount(size, state.windowX, state.windowY, runtime.packSession.frameState.value)
            if (!wasOverlayMounted) {
                wasOverlayMounted = true
                controller.anchor.value?.let { controls?.onAnchor(it) }
                controls?.showStatus(interaction.state.value.badge(state.bubble))
            }
        } else if (wasOverlayMounted || window != null) {
            wasOverlayMounted = false
            controls?.dismiss(keepKeyboard = true)
            controls?.hideBadge()
            window?.unmount()
        }
    }

    private fun ensureOverlayShell() {
        if (window != null) return
        val display = PetOverlayDisplay(this)
        val lifecycleOwners = PetOverlayOwners()
        val overlayControls = PetOverlayControls(
            service = this,
            display = display,
            owners = lifecycleOwners,
            controller = controller,
            interaction = interaction,
            settings = settings,
            traces = traces,
            onRandomInteract = runtime::triggerRandomInteraction,
            availableClips = runtime::availableClips,
            onPlayClip = runtime::playAction,
            onDismissBubble = runtime::dismissBubble,
        )
        owners = lifecycleOwners
        controls = overlayControls
        window = PetOverlayWindow(
            display = display,
            runtime = runtime,
            onTap = overlayControls::onPetTap,
            onLongPress = overlayControls::onPetLongPress,
            onDismiss = overlayControls::onOutsideTouch,
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        runtime.refreshDisplayMetrics()
    }

    override fun onDestroy() {
        permissionMonitor?.stopWatchingMode(permissionListener)
        permissionMonitor = null
        scope.cancel()
        controls?.dispose()
        controls = null
        window?.unmount()
        window = null
        owners?.close()
        owners = null
        runtime.onOverlayServiceDestroyed()
        super.onDestroy()
    }

    private fun publishNotification() {
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(
            NotificationChannel(ChannelId, "桌宠运行中", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PetOverlayService::class.java).setAction(StopPetAction),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, ChannelId)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle("桌宠运行中")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止桌宠", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NotificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NotificationId, notification)
        }
    }

    companion object {
        const val StopPetAction = "com.mine.mio.feature.pets.action.STOP_PET"
        private const val ChannelId = "mio_pet_overlay"
        private const val NotificationId = 4102
    }
}
