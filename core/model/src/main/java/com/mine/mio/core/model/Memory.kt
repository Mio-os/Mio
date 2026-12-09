package com.mine.mio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// 记忆域模型（纯数据）；markdown 解析/拼装住 core:memory 实现层
enum class MemoryScopeType { SESSION, WORKSPACE, GLOBAL }

// 一个记忆作用域：GLOBAL（id 恒空串）/ WORKSPACE（id = 工作区 id）/ SESSION（id = 会话 id）
@Serializable
data class MemoryScope(
    val type: MemoryScopeType,
    val id: String = "",
) {
    companion object {
        fun global() = MemoryScope(MemoryScopeType.GLOBAL, "")
        fun session(sessionId: String) = MemoryScope(MemoryScopeType.SESSION, sessionId)
        fun workspace(workspaceId: String) = MemoryScope(MemoryScopeType.WORKSPACE, workspaceId)
    }
}

// 记忆栏（按对象分）：用户画像（专记用户本人）/ 综合记忆（什么都记）；是文件的一等字段
enum class MemoryCategory { PROFILE, COMPREHENSIVE }

// 记忆库里的一个文件：级 + 栏 + 名 + 内容；name = 显示标题，content = 模型读写的唯一真身；
// version = SHA-256(content) 前 12 hex（乐观锁）；pinned/sortOrder 只影响注入池拼池
@Serializable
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
@Serializable
sealed interface MemoryWriteResult {
    // file 为 null 表示文件已删除
    @Serializable
    @SerialName("success")
    data class Success(val file: MemoryFile?) : MemoryWriteResult

    // 版本对不上；current 是最新文件（供模型同轮合并重试），null = 文件不存在
    @Serializable
    @SerialName("conflict")
    data class Conflict(val current: MemoryFile?) : MemoryWriteResult

    @Serializable
    @SerialName("rejected")
    data class Rejected(val reason: String) : MemoryWriteResult
}
