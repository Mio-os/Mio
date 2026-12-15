package com.mine.mio.generation

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.repository.generation.VideoTasks
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext

internal object VideoQueue {
    private const val JOB = 0x564944
    suspend fun run(context: Context, queue: VideoTasks) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        while (currentCoroutineContext().isActive) {
            try {
                val due = queue.next.first()
                if (due == null) {
                    scheduler.cancel(JOB)
                    queue.next.first { it != null }
                    continue
                }
                if (scheduler.getPendingJob(JOB) == null) {
                    scheduler.schedule(JobInfo.Builder(JOB, ComponentName(context, VideoQueueJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                        .setPeriodic(15 * 60_000L).build())
                }
                val wait = due - System.currentTimeMillis()
                when {
                    MaintenanceGate.isActive() -> delay(5000)
                    wait > 0 -> withTimeoutOrNull(wait) { queue.next.first { it != due } }
                    else -> queue.processDue(connectivity.activeNetwork != null)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                com.mine.mio.core.model.log.MineLog.w("VideoQueue", "视频任务队列暂不可用", e)
                delay(10000)
            }
        }
    }
}

// 系统唤醒进程时，Application 中的同一个消费者继续处理已入库任务。
class VideoQueueJob : JobService() {
    private var wait: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        if (!com.mine.mio.server.LocalNodeServerConfigStore.isJvmLocalKernelFast(applicationContext)) {
            return false
        }
        wait = CoroutineScope(Dispatchers.Main).launch {
            withTimeoutOrNull(120000) { GlobalContext.get().get<VideoTasks>().next.first { it == null } }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        wait?.cancel()
        return false
    }
}
