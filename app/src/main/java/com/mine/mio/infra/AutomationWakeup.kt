package com.mine.mio.infra

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.runtime.AgentRuntime
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.koin.core.Koin
import org.koin.core.context.GlobalContext

// 自动化系统级唤醒调度器：AlarmManager（Doze 可穿透）+ 持久化 JobScheduler（跨重启兜底）。
// 不替代现有 TimeTriggerEngine / AutomationOrchestrator，仅负责在后台或杀进程后把进程叫醒执行 tickNow()。
internal object AutomationWakeupScheduler {
    const val ACTION_WAKEUP = "com.mine.mio.ACTION_AUTOMATION_WAKEUP"
    private const val ALARM_REQUEST_CODE = 0x415554
    private const val JOB_ID = 0x415555
    private const val MIN_DELAY_MS = 5_000L
    private const val JOB_FLEX_WINDOW_MS = 5 * 60_000L

    @Volatile private var lastScheduledAt: Long? = Long.MIN_VALUE

    fun attach(context: Context, engine: TimeTriggerEngine) {
        val appContext = context.applicationContext
        engine.setWakeupListener { nextFireAt ->
            schedule(appContext, nextFireAt)
        }
    }

    @Synchronized
    fun schedule(context: Context, nextFireAtMs: Long?) {
        if (lastScheduledAt == nextFireAtMs) return
        lastScheduledAt = nextFireAtMs
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val jobScheduler = context.getSystemService(JobScheduler::class.java)
        val pi = alarmPendingIntent(context)
        if (nextFireAtMs == null) {
            alarmManager?.cancel(pi)
            jobScheduler?.cancel(JOB_ID)
            return
        }
        val now = System.currentTimeMillis()
        val triggerAt = maxOf(nextFireAtMs, now + MIN_DELAY_MS)
        runCatching {
            alarmManager?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }.onFailure { MineLog.w("AutomationWakeup", "AlarmManager 调度失败", it) }

        val latency = (triggerAt - now).coerceAtLeast(MIN_DELAY_MS)
        runCatching {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, AutomationWakeupJob::class.java))
                .setMinimumLatency(latency)
                .setOverrideDeadline(latency + JOB_FLEX_WINDOW_MS)
                .setPersisted(true)
                .build()
            jobScheduler?.schedule(job)
        }.onFailure { MineLog.w("AutomationWakeup", "JobScheduler 调度失败", it) }
    }

    internal suspend fun triggerRustWakeup(koin: Koin) {
        koin.get<LocalNodeServerControllerImpl>().bootstrapOnAppStart()
        val info = koin.get<RustEmbeddedRuntime>().currentInfo ?: return
        if (info.baseUrl.isBlank()) return
        val http = koin.get<OkHttpClient>()
        val req = Request.Builder()
            .url("${info.baseUrl.trimEnd('/')}/api/v1/automations/tick")
            .header("Authorization", "Bearer ${info.token}")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    MineLog.w("AutomationWakeup", "Rust 自动化唤醒 tick 返回 HTTP ${resp.code}")
                }
            }
        }.onFailure { MineLog.w("AutomationWakeup", "Rust 自动化唤醒 tick 调用失败", it) }
        // 留出短暂窗口让刚派发的后台协程进入调度，防止系统立即重入 Doze
        delay(500L)
    }

    private fun alarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, AutomationWakeupReceiver::class.java).setAction(ACTION_WAKEUP)
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

// 系统闹钟与开机广播接收器：拉起进程后等待 AgentRuntime 就绪并立即执行一次 TimeTriggerEngine.tickNow()。
class AutomationWakeupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != AutomationWakeupScheduler.ACTION_WAKEUP && action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(45_000L) {
                    val appCtx = context.applicationContext
                    val koin = GlobalContext.getOrNull() ?: return@withTimeoutOrNull
                    if (LocalNodeServerConfigStore.isEmbeddedRustFast(appCtx)) {
                        AutomationWakeupScheduler.triggerRustWakeup(koin)
                        return@withTimeoutOrNull
                    }
                    if (!LocalNodeServerConfigStore.isJvmLocalKernelFast(appCtx)) return@withTimeoutOrNull
                    koin.get<AgentRuntime>().awaitReady()
                    val next = koin.get<TimeTriggerEngine>().tickNow()
                    AutomationWakeupScheduler.schedule(appCtx, next)
                }
            } catch (e: Exception) {
                MineLog.w("AutomationWakeup", "唤醒执行异常", e)
            } finally {
                pending.finish()
            }
        }
    }
}

// 持久化 JobService 兜底：进程重启或 Doze 窗口恢复后补偿执行一次定时扫描。
class AutomationWakeupJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(60_000L) {
                    val appCtx = applicationContext
                    val koin = GlobalContext.getOrNull() ?: return@withTimeoutOrNull
                    if (LocalNodeServerConfigStore.isEmbeddedRustFast(appCtx)) {
                        AutomationWakeupScheduler.triggerRustWakeup(koin)
                        return@withTimeoutOrNull
                    }
                    if (!LocalNodeServerConfigStore.isJvmLocalKernelFast(appCtx)) return@withTimeoutOrNull
                    koin.get<AgentRuntime>().awaitReady()
                    val next = koin.get<TimeTriggerEngine>().tickNow()
                    AutomationWakeupScheduler.schedule(appCtx, next)
                }
            } catch (e: Exception) {
                MineLog.w("AutomationWakeup", "Job 唤醒执行异常", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return false
    }
}
