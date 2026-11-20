package com.mine.minechat.core.model

// 记忆域模型（纯数据）；markdown 解析/拼装住 core:memory 实现层
enum class MemoryScopeType { SESSION, ASSISTANT, GLOBAL }

// 一个记忆作用域：GLOBAL（id 恒空串）/ SESSION（id = 会话 id）/ ASSISTANT（id = 助手 id）
data class MemoryScope(
    val type: MemoryScopeType,
    val id: String = "",
) {
    companion object {
        fun global() = MemoryScope(MemoryScopeType.GLOBAL, "")
        fun session(sessionId: String) = MemoryScope(MemoryScopeType.SESSION, sessionId)
        fun assistant(assistantId: String) = MemoryScope(MemoryScopeType.ASSISTANT, assistantId)
    }
}

// 记忆栏（按对象分）：用户画像（专记用户本人）/ 综合记忆（什么都记）；是文件的一等字段
enum class MemoryCategory { PROFILE, COMPREHENSIVE }

// 记忆库里的一个文件：级 + 栏 + 名 + 内容；name = 显示标题，content = 模型读写的唯一真身；
// version = SHA-256(content) 前 12 hex（乐观锁）；pinned/sortOrder 只影响注入池拼池
data class MemoryFile(
    val category: MemoryCategory,
    val name: String,
    val content: String,
    val description: String = "",
    val aliases: List<String> = emptyList(),
    val body: String = "",
    val updatedAt: Long,
    // 常驻开关：true = 该文件进对应「级 × 栏」注入池（默认关；不影响列表序）
    val pinned: Boolean = false,
    // 全列列表序（升序，越小越前；注入池按此序挑常驻项拼接）
    val sortOrder: Int = 0,
) {
    val version: String = versionOf(content)

    companion object {
        // 单文件字节上限（超限回「合并重复、淘汰过时」指引）；唯一权威住 model
        const val MAX_BYTES = 48 * 1024

        // 版本算法唯一权威（实现层乐观锁校验同用）
        fun versionOf(content: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(content.toByteArray())
                .joinToString("") { "%02x".format(it) }
                .take(12)
    }
}

// 记忆写操作结果（乐观锁三态）
sealed interface MemoryWriteResult {
    // file 为 null 表示文件已删除
    data class Success(val file: MemoryFile?) : MemoryWriteResult

    // 版本对不上；current 是最新文件（供模型同轮合并重试），null = 文件不存在
    data class Conflict(val current: MemoryFile?) : MemoryWriteResult

    data class Rejected(val reason: String) : MemoryWriteResult
}

data class MemoryChange(
    val runId: String,
    val at: Long,
    val category: String,
    val file: String,
    val operation: String,
    val summary: String,
    val sourceSession: String,
    val sourceMessage: String,
    val sourceFile: String,
)

// 一次沉淀整理的结果；usage = 本次 run 的 token 账（失败 run / 服务端不回 = null）
data class MemoryConsolidationRun(
    val scope: MemoryScope,
    val finishedAt: Long,
    // 是否顺带做了全库清理（手动触发）
    val fullReview: Boolean = false,
    // 本次更新过的文件名（同主题合并进已有文件的也算）
    val changedFiles: List<String> = emptyList(),
    val deletedFiles: List<String> = emptyList(),
    val durationMs: Long = 0,
    val error: String? = null,
    val usage: TokenUsage? = null,
    // 跳过原因（无待整理/未启用等）：跳过 run 不进历史账本，只进状态面
    val skippedReason: String? = null,
)

// 一个域的沉淀状态（记忆页 / 状态卡消费）；progress = 运行中的实时进度行，非运行态恒 null
data class MemoryConsolidationStatus(
    val pendingTurns: Int = 0,
    val running: Boolean = false,
    val lastRun: MemoryConsolidationRun? = null,
    val progress: String? = null,
)
