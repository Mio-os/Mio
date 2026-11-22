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
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.PetInteraction
import com.mine.minechat.feature.pets.PetTaskTraceReader
import com.mine.minechat.feature.pets.model
import com.mine.minechat.feature.pets.model.PetModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

class PetOverlayService : Service() {
    private val controller: PetOverlayController by inject()
    private val configuration: PetConfiguration by inject()
    private val interaction: PetInteraction by inject()
    private val traces: PetTaskTraceReader by inject()
    private val models: PetModelStore by inject()
    private val settings: SettingsRepository by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing: Job? = null
    private var window: PetOverlayWindow? = null
    private var controls: PetOverlayControls? = null
    private var owners: PetOverlayOwners? = null
    private var permissionMonitor: AppOpsManager? = null
    private val permissionListener = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch { if (!Settings.canDrawOverlays(this@PetOverlayService)) fail("悬浮窗权限已关闭") }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == StopPetAction || !controller.state.value.active) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (observing != null) return START_NOT_STICKY
        if (!Settings.canDrawOverlays(this)) {
            fail("需要悬浮窗权限")
            return START_NOT_STICKY
        }
        try {
            publishNotification()
            permissionMonitor = getSystemService(AppOpsManager::class.java)?.also {
                it.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionListener)
            }
            observeModel()
            scope.launch { controller.activityVisible.filter { it }.collect { controls?.onActivityVisible() } }
        } catch (e: RuntimeException) {
            fail("无法启动桌宠", e)
        }
        return START_NOT_STICKY
    }

    private fun observeModel() {
        observing = scope.launch {
            configuration.catalog.filter { it.loaded }
                .map { catalog ->
                    catalog.model?.path?.takeIf { catalog.binding != null }?.let { it to catalog.settings.resolution }
                }
                .distinctUntilChanged().collectLatest { selected ->
                    try {
                        val model = models.load(selected?.first)
                        if (model == null || selected == null) {
                            fail("请检查桌宠模型和绑定目标")
                            return@collectLatest
                        }
                        if (!controller.state.value.active) return@collectLatest
                        controller.loading()
                        controller.renderedPath = selected.first
                        val host = window ?: createWindow().also { window = it }
                        host.show(model, selected.second.pixels, controller::running) { fail("模型无法显示，可在模型页更换模型") }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail("无法显示悬浮桌宠", e)
                    }
                }
        }
    }

    private fun createWindow(): PetOverlayWindow {
        val display = PetOverlayDisplay(this)
        val owner = PetOverlayOwners().also { owners = it }
        val surface = PetOverlayControls(this, display, owner, controller, interaction, settings, traces).also { controls = it }
        scope.launch { interaction.state.map { it.badge() }.distinctUntilChanged().collect(surface::showStatus) }
        return PetOverlayWindow(
            display, { interaction.volume },
            onClick = { if (controller.state.value.phase == PetOverlayPhase.Running) surface.onPetClick() },
            onDismiss = surface::onOutsideTouch,
            onAnchor = surface::onAnchor,
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.reposition()
    }

    private fun fail(message: String, cause: Throwable? = null) {
        if (cause != null) MineLog.w("Pets", message, cause)
        controller.stoppingWithError(message)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        permissionMonitor?.stopWatchingMode(permissionListener)
        controls?.dispose()
        window?.close()
        owners?.close()
        controller.stopped()
        super.onDestroy()
    }

    private fun publishNotification() {
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(PetChannel, "桌宠", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, petPanelIntent(this), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, PetOverlayService::class.java).setAction(StopPetAction),
            PendingIntent.FLAG_IMMUTABLE)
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
