package com.mine.mio.infra

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.runtime.AgentRuntime
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import com.mine.mio.server.MioServerProcessService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext

// 持久化周期巡检调度器（15 分钟最小周期，跨重启持久化）：若服务被系统回收则自动补拉。
internal object DaemonWatchdogScheduler {
    private const val JOB_ID = 0x4D4951
    private const val PERIOD_MS = 15 * 60_000L

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, DaemonWatchdogJob::class.java))
            .setPeriodic(PERIOD_MS)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(job) }
            .onFailure { MineLog.w("MioDaemon", "注册 Watchdog 巡检失败", it) }
    }

    fun cancel(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching { scheduler.cancel(JOB_ID) }
    }
}

// 开机自启 / 覆盖更新 / 划卡自恢复广播接收器。
class DaemonBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ALLOWED_ACTIONS) return
        if (LocalNodeServerConfigStore.readModeFast(context).isServer) {
            MioServerProcessService.start(context)
            return
        }
        if (!MioDaemonService.shouldKeepAlive(context)) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                MioDaemonService.startSafe(context)
                DaemonWatchdogScheduler.schedule(context)
                withTimeoutOrNull(30_000L) {
                    val appCtx = context.applicationContext
                    val koin = GlobalContext.getOrNull() ?: return@withTimeoutOrNull
                    if (LocalNodeServerConfigStore.isEmbeddedRustFast(appCtx)) {
                        koin.get<LocalNodeServerControllerImpl>().bootstrapOnAppStart()
                        return@withTimeoutOrNull
                    }
                    if (!LocalNodeServerConfigStore.isJvmLocalKernelFast(appCtx)) return@withTimeoutOrNull
                    koin.get<AgentRuntime>().awaitReady()
                    koin.get<PluginDaemonRunner>()
                }
            } catch (e: Throwable) {
                MineLog.w("MioDaemon", "开机/自恢复拉起异常：$action", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val ALLOWED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            MioDaemonService.ACTION_RESTART,
        )
    }
}

// 后台巡检 JobService：进程被系统回收或低电量释放后自动唤醒并重建通道与前台服务。
class DaemonWatchdogJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!MioDaemonService.shouldKeepAlive(applicationContext)) {
            DaemonWatchdogScheduler.cancel(applicationContext)
            return false
        }
        job = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (!MioDaemonService.isRunning) {
                    MioDaemonService.startSafe(applicationContext)
                }
                withTimeoutOrNull(30_000L) {
                    val appCtx = applicationContext
                    val koin = GlobalContext.getOrNull() ?: return@withTimeoutOrNull
                    if (LocalNodeServerConfigStore.isEmbeddedRustFast(appCtx)) {
                        koin.get<LocalNodeServerControllerImpl>().bootstrapOnAppStart()
                        return@withTimeoutOrNull
                    }
                    if (!LocalNodeServerConfigStore.isJvmLocalKernelFast(appCtx)) return@withTimeoutOrNull
                    koin.get<AgentRuntime>().awaitReady()
                    koin.get<PluginDaemonRunner>()
                }
            } catch (e: Throwable) {
                MineLog.w("MioDaemon", "Watchdog 巡检异常", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }
}
