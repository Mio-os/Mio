package com.mine.minechat.core.model

/**
 * 记忆域模型（3 级 × 2 栏，2026-10-20 用户拍板四元组：级 + 栏 + 名 + 内容）。纯数据，
 * markdown 解析/拼装住 core:memory（实现层）。
 */
enum class MemoryScopeType { SESSION, ASSISTANT, GLOBAL }

/** 一个记忆作用域：GLOBAL（id 恒空串）/ SESSION（id = 会话 id）/ ASSISTANT（id = 助手 id）。 */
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

/**
 * 记忆栏（按对象分）：用户画像（专记用户本人）/ 综合记忆（什么都记）。
 * 栏是文件的一等字段（工具显式参数 + UI 页签过滤），不再由路径前缀推导。
 */
enum class MemoryCategory { PROFILE, COMPREHENSIVE }

/**
 * 记忆库里的一个文件（四元组：级〔由仓库调用方给 scope〕+ 栏 [category] + 名 [name] + 内容 [content]）。
 * [name] = 中文主题词（即显示标题，改名 = 重命名文件）；[content] = frontmatter + 正文全文
 * （模型读写的唯一真身）；description/aliases/body 为实现层解析出的字段（UI 消费面）；
 * [version] = SHA-256(content) 前 12 hex，乐观锁用（内容不变版本不变）。
 *
 * [pinned]/[sortOrder] = 注入池开关与顺序（2026-10-23 记忆注入宏）：只影响 `{{memory_*}}` /
 * `{{profile_*}}` 六宏拼池——**不参与**列表展示序、不参与工具寻址、不进 content。
 */
data class MemoryFile(
    val category: MemoryCategory,
    val name: String,
    val content: String,
    val description: String = "",
    val aliases: List<String> = emptyList(),
    val body: String = "",
    val updatedAt: Long,
    /** 常驻开关：true = 该文件进对应「级 × 栏」注入池（默认关）。 */
    val pinned: Boolean = false,
    /** 池内注入顺序（升序，越小越前）。 */
    val sortOrder: Int = 0,
) {
    val version: String = versionOf(content)

    companion object {
        /** 单文件字节上限（超限回「合并重复、淘汰过时」指引；唯一权威住 model，对齐 WORKENV_READ_MAX_BYTES 先例）。 */
        const val MAX_BYTES = 48 * 1024

        /** 版本算法唯一权威（实现层乐观锁校验同用，防两处漂移）。 */
        fun versionOf(content: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(content.toByteArray())
                .joinToString("") { "%02x".format(it) }
                .take(12)
    }
}

/** 记忆写操作结果（乐观锁三态）。 */
sealed interface MemoryWriteResult {
    /** [file] 为 null 表示文件已删除。 */
    data class Success(val file: MemoryFile?) : MemoryWriteResult

    /** 版本对不上；[current] 是最新文件（含内容与版本，供模型同轮合并重试），null = 文件不存在。 */
    data class Conflict(val current: MemoryFile?) : MemoryWriteResult

    data class Rejected(val reason: String) : MemoryWriteResult
}

/** 一次沉淀整理的结果。[usage] = 本次 run 的 token 账（T2 落 memory_runs 两列；失败 run / 服务端不回 = null）。 */
data class MemoryConsolidationRun(
    val scope: MemoryScope,
    val finishedAt: Long,
    /** 是否顺带做了全库清理（手动触发）。 */
    val fullReview: Boolean = false,
    /** 本次更新过的文件名（同主题合并进已有文件的也算）。 */
    val changedFiles: List<String> = emptyList(),
    val deletedFiles: List<String> = emptyList(),
    val durationMs: Long = 0,
    val error: String? = null,
    val usage: TokenUsage? = null,
)

/**
 * 一个域的沉淀状态（记忆页 / 状态卡消费）。[progress] = D13 过程可见态——运行中的实时进度行
 * （如「第 3/32 步 · 正在写 背景」），非运行态恒 null（纯内存不落盘，重启即失）。
 */
data class MemoryConsolidationStatus(
    val pendingTurns: Int = 0,
    val running: Boolean = false,
    val lastRun: MemoryConsolidationRun? = null,
    val progress: String? = null,
)
