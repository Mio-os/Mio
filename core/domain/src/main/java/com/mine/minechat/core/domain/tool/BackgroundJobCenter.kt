package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.StateFlow

// 后台作业快照（UI 只读投影；state 字符串 = running/finished/failed/cancelled，与 workenv 引擎枚举同名）
data class BackgroundJobSnapshot(
    val id: String,
    val envId: String,
    val command: String,
    val state: String,
    val startedAt: Long,
    val finishedAt: Long?,
    val exit: Int?,
    val error: String?,
)

// 后台作业可见面：接口住 domain；实现 = core:workenv（包装 BackgroundJobRegistry 状态流）；
// UI 消费 = feature:chat 后台中心（同 ToolApprovalGate 先例）。作业零持久化口径不变：进程重启即清空。
interface BackgroundJobCenter {

    // 全部作业（startedAt 降序，新作业在前）；进程内内存态。
    val jobs: StateFlow<List<BackgroundJobSnapshot>>

    // 读取已结束作业的日志正文。
    suspend fun readOutput(id: String): String

    // 取消运行中的作业；id 未知或已结束为幂等 no-op。
    fun cancel(id: String)
}
