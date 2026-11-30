package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.domain.harness.ServiceKey
import kotlinx.coroutines.flow.StateFlow

// 后台作业家族类型（JobProvider 扩展插槽的来源标识）
enum class JobKind { SHELL, MCP, MEDIA }

// 提供者声明该作业实际支持的停止动作，避免把本地停止跟踪当作远端取消。
enum class JobCancelAction { CANCEL, STOP_TRACKING, UNSUPPORTED }

// 标准产物引用箱：上下游机器按结构接货，不靠正则猜自然语言文案。
data class JobArtifact(
    val kind: String,
    val uri: String,
    val label: String = "",
)

// 后台作业快照（UI 与模型侧统一只读投影；state = running/finished/failed/cancelled）
data class BackgroundJobSnapshot(
    val id: String,
    val envId: String = "",
    val command: String = "",
    val state: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val exit: Int? = null,
    val error: String? = null,
    val kind: JobKind = JobKind.SHELL,
    val title: String = command,
    val sessionId: String? = null,
    val summary: String = "",
    val artifacts: List<JobArtifact> = emptyList(),
    val cancelAction: JobCancelAction = JobCancelAction.CANCEL,
)

// 后台作业提供者插槽：每个异步家族实现一个 Provider，经 CompositeBackgroundJobCenter 自动汇入中心与工具面。
interface JobProvider {
    val kind: JobKind
    val jobs: StateFlow<List<BackgroundJobSnapshot>>
    suspend fun readOutput(id: String): String
    fun cancel(id: String)
}

// 后台作业统一可见面：聚合全部 JobProvider（startedAt 降序，新作业在前）。
interface BackgroundJobCenter {
    val jobs: StateFlow<List<BackgroundJobSnapshot>>
    suspend fun readOutput(id: String): String
    fun cancel(id: String)
}

// 支持运行期动态插拔 JobProvider 的后台作业中心：插件或扩展模块挂载后立即可见，dispose 自动反注册。
interface MutableBackgroundJobCenter : BackgroundJobCenter {
    fun registerProvider(provider: JobProvider): HarnessDisposable

    companion object {
        val SERVICE_KEY: ServiceKey<MutableBackgroundJobCenter> = ServiceKey("runtime.background_jobs")
    }
}
