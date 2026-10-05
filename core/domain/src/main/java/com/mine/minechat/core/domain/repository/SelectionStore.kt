package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow

/**
 * 「当前选中」持久化接口（只定义，实现在 data 模块）。
 * 模型 / 助手「当前指向哪一个」需在重启后恢复；会话指针同样持久（空串 = 无选中），
 * 供启动恢复「回到退出前会话」消费（受设置 restoreLastSession 开关门控，2026-09-21）。
 *
 * 启动预填快照两口（2026-09-21 冷启动提速，见 [StartupSnapshot] KDoc）：
 * [startupSnapshot] 同步读 SP 镜像供 ChatSelection 构造期首帧预填；
 * [syncStartupMirror] 由 BootstrapService 每次冷启动以 DataStore 权威值回填镜像。
 * DataStore 仍是唯一权威源，镜像只是只读缓存。
 */
interface SelectionStore {
    val modelId: Flow<String>
    val assistantId: Flow<String>
    val sessionId: Flow<String>

    suspend fun setModelId(id: String)
    suspend fun setAssistantId(id: String)
    suspend fun setSessionId(id: String)

    /**
     * 助手 + 会话指针**一次落盘**（单次 DataStore `edit{}` 写双键 + 单次 SP 镜像提交，2026-09-25）。
     * 供切助手用：原先「写助手键 → 查 Room 校验 → 写会话键」是两次独立写 + 两次镜像提交，
     * **崩在中间**会留下「新助手 + 旧助手会话」的跨助手串台态（只能靠下次启动纠偏）；
     * 合并后语义 = **要么都没写、要么一次写对**（代价：助手键的落盘从「校验前」推迟到「校验后」，
     * 多等一次 Room 单主键读，<1ms）。
     */
    suspend fun setAssistantAndSession(assistantId: String, sessionId: String)

    /** 首帧预填快照（同步读 SP 镜像，非 suspend）：镜像空白回默认值，预填不生效等同旧行为。 */
    fun startupSnapshot(): StartupSnapshot

    /** 权威回填镜像（每次冷启动以 DataStore 读出值整体覆盖，兜升级首启空白 / 镜像漂移）。 */
    fun syncStartupMirror(snapshot: StartupSnapshot)
}