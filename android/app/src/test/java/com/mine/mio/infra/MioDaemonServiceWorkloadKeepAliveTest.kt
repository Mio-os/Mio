package com.mine.mio.infra

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.di.agentRuntimeModule
import com.sun.net.httpserver.HttpServer
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class MioDaemonServiceWorkloadKeepAliveTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("mio_daemon_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        MioDaemonService.resetTransientWorkloadForTest()
        DaemonWatchdogScheduler.cancel(app)
        drainStartedServices()
        app.getSystemService(NotificationManager::class.java)?.cancelAll()
    }

    @After
    fun tearDown() {
        MioDaemonService.resetTransientWorkloadForTest()
        DaemonWatchdogScheduler.cancel(app)
    }

    @Test
    fun transientWorkloadStartsFgsAcquiresWakeLockIsolatesGroupAndNeverPollutesPrefsOrWatchdog() {
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val jobScheduler = app.getSystemService(JobScheduler::class.java)!!
        val alarmManager = app.getSystemService(AlarmManager::class.java)!!

        assertFalse(MioDaemonService.shouldPersistentlyKeepAlive(app))
        assertFalse(MioDaemonService.hasTransientWorkload())
        assertFalse(MioDaemonService.shouldKeepAlive(app))

        // 用户前台发起回合：瞬态 AI 任务 > 0，立即拉起 MioDaemonService
        MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 0, activeBackgroundJobs = 0)

        assertTrue(MioDaemonService.hasTransientWorkload())
        assertTrue(MioDaemonService.shouldKeepAlive(app))
        assertFalse("瞬态负载严禁把持久化常驻判据置 true", MioDaemonService.shouldPersistentlyKeepAlive(app))
        val prefs = app.getSharedPreferences("mio_daemon_prefs", Context.MODE_PRIVATE)
        assertFalse("瞬态负载严禁污染 mio_daemon_prefs.should_run", prefs.getBoolean("should_run", false))
        assertEquals(0, prefs.getInt("active_count", 0))
        assertNull("纯瞬态负载严禁注册 15 分钟持久化 Watchdog Job", jobScheduler.getPendingJob(0x4D4951))

        val startedIntent = shadowOf(app).nextStartedService
        assertNotNull("前台首次进入瞬态活跃态时应调用 startForegroundService 拉起 MioDaemonService", startedIntent)
        val controller = Robolectric.buildService(MioDaemonService::class.java, startedIntent)
        val service = controller.create().startCommand(0, 1).get()
        try {
            assertTrue(MioDaemonService.isRunning)
            assertTrue(MioDaemonService.state.value.running)
            assertTrue("前台服务启动后应持有 PARTIAL_WAKE_LOCK", ShadowPowerManager.getLatestWakeLock()?.isHeld == true)

            val notif = shadowOf(nm).getNotification(0x4D494F)
            assertNotNull("MioDaemonService 应发布前台通知", notif)
            assertEquals(
                "必须显式隔离 mio_daemon_service 通知组以防干扰流体云 ID_LIVE_UPDATE=1",
                "mio_daemon_service",
                notif!!.group,
            )
            assertEquals(
                NotificationManager.IMPORTANCE_LOW,
                nm.getNotificationChannel("mio_background_daemon")?.importance,
            )
            assertEquals(
                "正在执行 1 项 AI 任务",
                notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )

            // 划掉最近任务时：纯瞬态负载严禁预约 2s 重启闹钟或持久化 Watchdog，杜绝幽灵复活
            shadowOf(alarmManager).scheduledAlarms.clear()
            service.onTaskRemoved(Intent())
            assertTrue("纯瞬态负载划卡后严禁预约自恢复闹钟", shadowOf(alarmManager).scheduledAlarms.isEmpty())
            assertNull("纯瞬态负载划卡后严禁注册持久化 Watchdog", jobScheduler.getPendingJob(0x4D4951))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun backgroundWorkloadUpdateRefreshesNotificationInPlaceWithoutRestartingFgsAndStopsCleanlyOnZero() {
        val nm = app.getSystemService(NotificationManager::class.java)!!
        MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 0, activeBackgroundJobs = 0)
        val firstIntent = requireNotNull(shadowOf(app).nextStartedService)
        val controller = Robolectric.buildService(MioDaemonService::class.java, firstIntent)
        controller.create().startCommand(0, 1)
        drainStartedServices()

        // 退入后台后负载变化（派生 2 个子代理 + 1 个后台作业）：必须原位 notify 刷新，严禁再次调 startForegroundService
        MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 2, activeBackgroundJobs = 1)
        assertNull(
            "服务已运行时后台更新计数严禁重复调用 startForegroundService（防 Android 14-16 异常把 running 误置 false）",
            shadowOf(app).nextStartedService,
        )
        assertTrue(MioDaemonService.isRunning)
        assertEquals(
            "正在执行 3 项 AI 任务 · 1 个后台作业运行中",
            shadowOf(nm).getNotification(0x4D494F)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )

        // 瞬态负载全部归零且无持久化常驻需求：经防抖窗口期后干净停服并释放 WakeLock
        MioDaemonService.updateTransientWorkload(app, activeTurns = 0, activeSubagents = 0, activeBackgroundJobs = 0)
        assertFalse(MioDaemonService.hasTransientWorkload())
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000L))
        assertFalse(MioDaemonService.shouldKeepAlive(app))
        assertFalse("瞬态负载归零且无常驻需求时必须停止保活服务", MioDaemonService.isRunning)
        assertFalse("停服时必须释放 PARTIAL_WAKE_LOCK", ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
    }

    @Test
    fun transientWorkloadRapid1To0To1WithinDebounceWindowNeverDropsFgsAndBackgroundThreadSerializesOnMain() {
        val nm = app.getSystemService(NotificationManager::class.java)!!
        MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 0, activeBackgroundJobs = 0)
        val firstIntent = requireNotNull(shadowOf(app).nextStartedService)
        val controller = Robolectric.buildService(MioDaemonService::class.java, firstIntent)
        val service = controller.create().startCommand(0, 1).get()
        drainStartedServices()

        try {
            // 1) 后台回合间隙短暂归零 400ms（在 1.5s 防抖窗口内）：FGS 与 WakeLock 绝不能提前销毁！
            MioDaemonService.updateTransientWorkload(app, activeTurns = 0, activeSubagents = 0, activeBackgroundJobs = 0)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400L))
            assertTrue("防抖窗口内短暂归零不得立即销毁 FGS（防下一轮后台撞 Android 14-16 启动限制）", MioDaemonService.isRunning)
            assertTrue(ShadowPowerManager.getLatestWakeLock()?.isHeld == true)

            // 紧接着新回合到达（0 -> 1）：取消待执行停服，即使再过 2s 超过原防抖死线也绝不误停 FGS，且不重调 startForegroundService
            MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 0, activeBackgroundJobs = 0)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000L))
            assertTrue("新回合进入后原延迟停服任务必须被取消", MioDaemonService.isRunning)
            assertNull("FGS 未掉线，后台续跑无需重调 startForegroundService", shadowOf(app).nextStartedService)

            // 2) 防迟到 ACTION_STOP 竞态：当 shouldKeepAlive 已恢复为 true 时，迟到 ACTION_STOP 不得误杀运行中服务
            service.onStartCommand(Intent(app, MioDaemonService::class.java).setAction("com.mine.mio.ACTION_DAEMON_STOP"), 0, 2)
            assertTrue("shouldKeepAlive=true 时迟到 ACTION_STOP 不得误停服务", MioDaemonService.isRunning)

            // 3) 模拟 Rust mio-keepalive-sync 原生后台线程跨线程连续推送 (2,1,0) -> (0,0,0) -> (1,0,1)：
            //    hasTransientWorkload 立即跨线程可见，实际通知/启停串行投递到主线程且按最新状态收敛
            val bgError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val worker = Thread {
                try {
                    MioDaemonService.updateTransientWorkload(app, activeTurns = 2, activeSubagents = 1, activeBackgroundJobs = 0)
                    MioDaemonService.updateTransientWorkload(app, activeTurns = 0, activeSubagents = 0, activeBackgroundJobs = 0)
                    MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 0, activeBackgroundJobs = 1)
                } catch (t: Throwable) {
                    bgError.set(t)
                }
            }
            worker.start()
            worker.join(3_000L)
            assertNull("后台线程调用 updateTransientWorkload 不得抛异常", bgError.get())
            assertTrue("transientWorkload 原子状态应在调用当下立即可见", MioDaemonService.hasTransientWorkload())

            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000L))
            assertTrue(MioDaemonService.isRunning)
            assertEquals(
                "正在执行 1 项 AI 任务 · 1 个后台作业运行中",
                shadowOf(nm).getNotification(0x4D494F)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )

            // 4) 真正归零并超过防抖窗口后：干净停服并释放 WakeLock
            MioDaemonService.updateTransientWorkload(app, activeTurns = 0, activeSubagents = 0, activeBackgroundJobs = 0)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000L))
            assertFalse(MioDaemonService.isRunning)
            assertFalse(ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun persistentChannelKeepAliveRemainsRunningWhenTransientWorkloadDropsToZeroWithoutBackgroundFgsRestart() {
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val jobScheduler = app.getSystemService(JobScheduler::class.java)!!

        MioDaemonService.sync(app, activeCount = 2)
        assertTrue(MioDaemonService.shouldPersistentlyKeepAlive(app))
        assertNotNull(jobScheduler.getPendingJob(0x4D4951))
        val startIntent = requireNotNull(shadowOf(app).nextStartedService)
        val controller = Robolectric.buildService(MioDaemonService::class.java, startIntent)
        controller.create().startCommand(0, 1)
        drainStartedServices()

        try {
            MioDaemonService.updateTransientWorkload(app, activeTurns = 1, activeSubagents = 0, activeBackgroundJobs = 0)
            assertNull(shadowOf(app).nextStartedService)
            assertEquals(
                "正在执行 1 项 AI 任务 · 已托管 2 个后台扩展通道",
                shadowOf(nm).getNotification(0x4D494F)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )

            // 瞬态任务结束但本机仍有 2 个扩展通道：服务必须继续运行，且在后台原位恢复通道文案而不重调 startForegroundService
            MioDaemonService.updateTransientWorkload(app, activeTurns = 0, activeSubagents = 0, activeBackgroundJobs = 0)
            assertTrue(MioDaemonService.isRunning)
            assertNull("后台回落至常驻态时同样严禁重调 startForegroundService", shadowOf(app).nextStartedService)
            assertEquals(
                "已托管 2 个后台扩展通道",
                shadowOf(nm).getNotification(0x4D494F)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )
            assertNotNull(jobScheduler.getPendingJob(0x4D4951))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun agentRuntimeModuleKeepAliveControlNeverWritesRemoteNodePluginCountsIntoLocalDaemonPrefs() {
        val nodeStore = InMemoryServerNodeStore(
            listOf(ServerNodeProfile("remote-vps-node", "Remote VPS", "http://10.0.0.2:8080")),
        )
        runBlocking { nodeStore.setActiveNodeId("remote-vps-node") }
        val remoteAndLocalStatuses = MutableStateFlow(
            mapOf(
                "tg" to PluginRuntimeStatus("tg", PluginRuntimeStatus.State.RUNNING),
                "dc" to PluginRuntimeStatus("dc", PluginRuntimeStatus.State.RUNNING),
                "qq" to PluginRuntimeStatus("qq", PluginRuntimeStatus.State.RUNNING),
            ),
        )
        val router = BackendRouter(
            localClientLazy = lazy<MioClient> { error("unused") },
            nodeStore = nodeStore,
            cacheRoot = app.cacheDir.resolve("test_router_cache"),
            httpClientProvider = { OkHttpClient() },
            loopbackServerProfileProvider = { ServerNodeProfile(LOCAL_NODE_ID, "Local", "http://127.0.0.1:1") },
        )
        val statusProvider = object : PluginRuntimeStatusProvider {
            override val statuses: StateFlow<Map<String, PluginRuntimeStatus>> = remoteAndLocalStatuses
        }
        val fakeTools = object : MioDomainToolPorts by unused() {
            override val pluginRuntimeStatus: PluginRuntimeStatusProvider = statusProvider
        }
        val fakeApi = object : MioApi by unused() {
            override val tools: MioDomainToolPorts = fakeTools
        }

        val koinApp = koinApplication {
            androidContext(app)
            modules(
                module {
                    single { router }
                    single<MioApi> { fakeApi }
                },
                agentRuntimeModule,
            )
        }
        try {
            val keepAlive = koinApp.koin.get<KeepAliveControl>()

            // 1) 当前连接远端节点（activeNodeId != LOCAL_NODE_ID）：远端 3 个运行中插件严禁写入手机本机 mio_daemon_prefs
            keepAlive.syncDaemonState()
            assertEquals("远端节点插件数必须被隔离为 0", 0, MioDaemonService.savedActiveCount(app))
            assertFalse(MioDaemonService.shouldPersistentlyKeepAlive(app))
            assertNull("远端节点不得误拉起手机本地保活服务", shadowOf(app).nextStartedService)

            // 2) 切回本机节点（activeNodeId == LOCAL_NODE_ID）：本机 3 个运行中插件正常驱动本机持久化保活
            runBlocking { nodeStore.setActiveNodeId(LOCAL_NODE_ID) }
            keepAlive.syncDaemonState()
            assertEquals(3, MioDaemonService.savedActiveCount(app))
            assertTrue(MioDaemonService.shouldPersistentlyKeepAlive(app))
            val localStartIntent = requireNotNull(shadowOf(app).nextStartedService)
            val controller = Robolectric.buildService(MioDaemonService::class.java, localStartIntent)
            controller.create().startCommand(0, 1)
            drainStartedServices()
            try {
                // 3) 反向守护：本机已有 3 个通道插件持久化常驻时，用户将 UI 切去查看远端节点（远端 0 个插件）并触发 syncDaemonState，
                //    绝不可擦除手机本机 mio_daemon_prefs 或误杀本机通道保活服务！
                remoteAndLocalStatuses.value = emptyMap()
                runBlocking { nodeStore.setActiveNodeId("remote-vps-node") }
                keepAlive.syncDaemonState()
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000L))

                assertEquals("查看远端节点时严禁擦除手机本机已持久化的通道计数", 3, MioDaemonService.savedActiveCount(app))
                assertTrue("查看远端节点时严禁清除手机本机持久化常驻标志", MioDaemonService.shouldPersistentlyKeepAlive(app))
                assertTrue("查看远端节点时严禁误杀手机本机正在运行的保活服务", MioDaemonService.isRunning)
            } finally {
                controller.destroy()
            }
        } finally {
            koinApp.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun automationWakeupHoldsHeadlessLeasePast500msUntilTransientWorkloadClears() = runTest {
        // 模拟 Android 14-16 无头后台唤醒限制：backgroundContext.startForegroundService 抛异常未能拉起新 FGS
        val backgroundBlockedContext = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun startForegroundService(service: Intent?): ComponentName? {
                throw IllegalStateException("ForegroundServiceStartNotAllowedException: app is in background")
            }
        }
        val tickCount = AtomicInteger(0)
        val tickHandled = java.util.concurrent.CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/automations/tick") { exchange ->
            tickCount.incrementAndGet()
            MioDaemonService.updateTransientWorkload(
                backgroundBlockedContext,
                activeTurns = 1,
                activeSubagents = 0,
                activeBackgroundJobs = 0,
            )
            val body = """{"ok":true}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
            tickHandled.countDown()
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val wakeupDeferred = async {
                AutomationWakeupScheduler.dispatchAutomationTickAndHoldLease(
                    baseUrl = baseUrl,
                    token = "wakeup-token",
                    http = OkHttpClient(),
                )
            }
            runCurrent()
            assertTrue("真实 HTTP tick 应在 3s 内送达", tickHandled.await(3, java.util.concurrent.TimeUnit.SECONDS))
            // 等待 Dispatchers.IO HTTP 调用切回 TestDispatcher 挂起在 delay(500L)
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2)
            while (testScheduler.currentTime == 0L && System.nanoTime() < deadline) {
                runCurrent()
                if (MioDaemonService.hasTransientWorkload()) {
                    Thread.sleep(15L)
                    runCurrent()
                    break
                }
                Thread.sleep(10L)
            }

            // 推进 600ms（已过原先 500ms 固定延迟）：因瞬态回合仍在跑且 FGS 未接管，唤醒租约绝不能提前释放！
            advanceTimeBy(600L)
            runCurrent()
            assertEquals(1, tickCount.get())
            assertTrue(MioDaemonService.hasTransientWorkload())
            assertFalse(MioDaemonService.isRunning)
            assertFalse("瞬态负载未归零且 FGS 未接管前，无头唤醒租约不得在 500ms 后提前结束", wakeupDeferred.isCompleted)

            // 推进到 1100ms 仍保持租约
            advanceTimeBy(500L)
            runCurrent()
            assertFalse(wakeupDeferred.isCompleted)

            // 瞬态回合完成归零后，下一次 250ms 轮询立即释放唤醒租约
            MioDaemonService.updateTransientWorkload(
                backgroundBlockedContext,
                activeTurns = 0,
                activeSubagents = 0,
                activeBackgroundJobs = 0,
            )
            advanceTimeBy(300L)
            runCurrent()
            assertTrue("瞬态负载归零后应干净结束唤醒租约", wakeupDeferred.isCompleted)
            wakeupDeferred.await()
        } finally {
            server.stop(0)
        }
    }

    private fun drainStartedServices() {
        while (shadowOf(app).nextStartedService != null) {
            // drain queued started-service intents
        }
    }

    private companion object {
        inline fun <reified T : Any> unused(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                error("Unexpected ${T::class.simpleName}.${method.name}")
            } as T
    }
}
