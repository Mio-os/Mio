package com.mine.minechat.core.model

/**
 * 记忆域模型（方案 D1：两域三档）。纯数据，markdown 解析/拼装住 core:memory（实现层）。
 */
enum class MemoryScopeType { SESSION, ASSISTANT, GLOBAL }

/** 一个记忆作用域：GLOBAL（id 恒空串）/ SESSION（id = 会话 id）/ ASSISTANT（id = 助手 id，M2）。 */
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
 * 记忆库里的一个 markdown 文件（GLOBAL / ASSISTANT 域）。
 * [content] = frontmatter + 正文全文（模型读写的唯一真身）；title/description/aliases/body
 * 为实现层解析出的字段（UI 消费面）；[version] = SHA-256(content) 前 12 hex，乐观锁用（内容不变版本不变）。
 */
data class MemoryFile(
    val path: String,
    val content: String,
    val title: String = "",
    val description: String = "",
    val aliases: List<String> = emptyList(),
    val body: String = "",
    val updatedAt: Long,
) {
    val version: String = versionOf(content)

    /** 所在目录，根目录下为 "/"（清单分组用）。 */
    val directory: String get() = path.substringBeforeLast('/').ifEmpty { "/" }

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

/** 会话状态卡（SESSION 域）的一个版本：content = frontmatter（present/location/time/status）+ 正文关键事件。 */
data class MemorySceneCard(
    val sessionId: String,
    val anchorMessageId: String,
    val content: String,
    val createdAt: Long,
)

/** 记忆写操作结果（乐观锁三态）。 */
sealed interface MemoryWriteResult {
    /** [file] 为 null 表示文件已删除。 */
    data class Success(val file: MemoryFile?) : MemoryWriteResult

    /** 版本对不上；[current] 是最新文件（含内容与版本，供模型同轮合并重试），null = 文件不存在。 */
    data class Conflict(val current: MemoryFile?) : MemoryWriteResult

    data class Rejected(val reason: String) : MemoryWriteResult
}

/** 一次沉淀整理的结果。 */
data class MemoryConsolidationRun(
    val scope: MemoryScope,
    val finishedAt: Long,
    /** 是否顺带做了全库清理（手动触发）。 */
    val fullReview: Boolean,
    val changedPaths: List<String> = emptyList(),
    val deletedPaths: List<String> = emptyList(),
    /** changedPaths 里各文件在界面上显示的标题。 */
    val titles: Map<String, String> = emptyMap(),
    val durationMs: Long = 0,
    val error: String? = null,
)

/** 一个域的沉淀状态（记忆页 / 状态卡消费）。 */
data class MemoryConsolidationStatus(
    val pendingTurns: Int = 0,
    val running: Boolean = false,
    val lastRun: MemoryConsolidationRun? = null,
)
