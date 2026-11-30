package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.SessionConfig
import kotlin.reflect.KProperty1
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import kotlinx.coroutines.flow.Flow

// 自动化任务仓库接口（实现在 data 模块）：任务配置、触发认领和运行记录
interface AutomationRepository {

    // 全部任务（含系统内置，按 kind+updatedAt 排序）
    val tasks: Flow<List<AutomationTask>>

    // 单任务
    suspend fun getById(id: String): AutomationTask?

    // 新增或更新
    suspend fun upsert(task: AutomationTask)

    fun observeConfigBase(anchorType: String, anchorId: String): Flow<AgentConfigBaseline?>

    /** 保存新任务与它的稀疏覆盖，并在同一事务中验证显式预设及会话范围。 */
    suspend fun createWithBindings(
        task: AutomationTask,
        overrides: AgentConfigOverrides,
        sessionAssistantId: String? = null,
    ): AutomationCreateResult

    /** 将任务定义及绑定复制到默认停用的新用户任务。 */
    suspend fun copyTask(id: String, title: String)

    suspend fun setScope(id: String, target: AutomationTarget): AutomationScopeResult

    suspend fun updateTask(id: String, change: (AutomationTask) -> AutomationTask) {
        val task = getById(id) ?: return
        val updated = change(task)
        if (updated != task) upsert(updated.copy(updatedAt = maxOf(System.currentTimeMillis(), task.updatedAt + 1)))
    }

    /** 在任务的显式覆盖上应用修改。transform 为空时移除该字段。 */
    suspend fun updateBinding(
        id: String, field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)?,
    ) = Unit

    /** 按字段名直接写入或清空单个绑定覆盖（供远端代理与服务端路由共用）。 */
    suspend fun patchBindingField(id: String, fieldName: String, values: SessionConfig?) = Unit

    // 原子领取普通轮次任务的一个到期批次。时间戳按升序传入。
    suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean

    // 只更新调度观测字段，由旧配置版本和到期点约束。
    suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean

    // 删除（系统任务拒删）
    suspend fun delete(id: String)

    fun observeExecutionError(sessionId: String): Flow<String?>

    // 记录一次 run
    suspend fun recordRun(run: AutomationRun)

    // 按锚清理（删会话/助手时联动清该锚名下全部任务）
    suspend fun deleteByAnchor(anchorId: String)

    // 全局 TTL 清扫：过期 run 历史
    suspend fun sweepRuns(cutoff: Long)

    // 后台 run 记录变更信号（服务端 SSE 桥接用于刷新远端执行错误与运行态）
    val runChanges: Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()
}

enum class AutomationCreateResult { CREATED, PRESET_REQUIRED, MISSING_SESSION }

enum class AutomationScopeResult { APPLIED, MISSING_TASK, MISSING_SESSION }
