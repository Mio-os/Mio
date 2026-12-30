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
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import kotlinx.coroutines.CancellationException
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

class DaemonBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ALLOWED_ACTIONS) return
        if (!MioDaemonService.shouldPersistentlyKeepAlive(context)) return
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
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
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

class DaemonWatchdogJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!MioDaemonService.shouldPersistentlyKeepAlive(applicationContext)) {
            DaemonWatchdogScheduler.cancel(applicationContext)
            return false
        }
        job?.cancel()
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
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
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
