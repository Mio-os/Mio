package com.mine.mio.core.domain.workspace

import kotlinx.serialization.Serializable
import java.security.MessageDigest

// 工作区外来资产（如陌生仓库自带的 .agents/skills、.claude/skills）零信任状态。
@Serializable
enum class WorkspaceTrustState {
    PENDING,
    TRUSTED,
    DENIED,
}

@Serializable
data class WorkspaceTrustEntry(
    val id: String,
    val workspaceRoot: String,
    val relativePath: String,
    val assetType: String = "SKILL",
    val sha256: String,
    val state: WorkspaceTrustState = WorkspaceTrustState.PENDING,
    val updatedAt: Long = 0L,
)

// 工作区零信任门存储口（纯 JVM，Android 与桌面共用）：
// 首次发现工作区自带 SKILL.md 或其内容 SHA-256 发生变化时自动置为 PENDING 并阻断加载，
// 仅用户显式放行（TRUSTED）且哈希未变时放行注入模型。
interface WorkspaceTrustStore {
    suspend fun checkOrRegister(
        workspaceRoot: String,
        relativePath: String,
        sha256: String,
        assetType: String = "SKILL",
    ): WorkspaceTrustState

    suspend fun setState(id: String, state: WorkspaceTrustState): WorkspaceTrustEntry?

    suspend fun listAll(state: WorkspaceTrustState? = null): List<WorkspaceTrustEntry>

    suspend fun reset()
}

object WorkspaceHashes {
    fun sha256Hex(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            digest.forEach { b ->
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }
    }
}
