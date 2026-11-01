package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WorkEnvFileEntry
import java.io.File

/**
 * 双根虚拟路径解析（M7）：默认根 = 工作区 `files/`；外部根用 `ext/` 前缀。
 *
 * - `""` / `a/b` / `workspace/a/b` → workspace 根
 * - `ext` / `ext/Download` → 外部根（未开启时由调用方给可读错误）
 *
 * 只做“根 + 相对路径”的拆分，真正的越界校验仍归 [FileOps]（每根各自过 [PathGuard]）。
 */
object RootResolver {

    const val EXT_PREFIX = "ext"
    const val WORKSPACE_PREFIX = "workspace"

    data class Resolved(
        val root: File,
        val rel: String,
        val external: Boolean,
    )

    fun isExternal(raw: String): Boolean {
        val normalized = raw.trim().replace('\\', '/')
        return normalized == EXT_PREFIX || normalized.startsWith("$EXT_PREFIX/")
    }

    fun resolve(workspace: File, external: File?, raw: String): Resolved {
        val normalized = raw.trim().replace('\\', '/')
        if (isExternal(normalized)) {
            val root = external ?: throw WorkEnvFileException(
                "未开启外部目录（工作区详情 → 配置 → 工作区拓展）",
            )
            return Resolved(root, normalized.removePrefix(EXT_PREFIX).trimStart('/'), true)
        }
        val rel = when {
            normalized == WORKSPACE_PREFIX -> ""
            normalized.startsWith("$WORKSPACE_PREFIX/") -> normalized.removePrefix("$WORKSPACE_PREFIX/")
            else -> normalized
        }
        return Resolved(workspace, rel, false)
    }

    /** 外部根的结果回填 `ext/` 前缀，保证 UI 与 AI 的相对路径一致。 */
    fun prefix(entry: WorkEnvFileEntry, external: Boolean): WorkEnvFileEntry =
        if (external) entry.copy(relPath = "$EXT_PREFIX/${entry.relPath}") else entry

    fun prefix(hit: GrepHit, external: Boolean): GrepHit =
        if (external) hit.copy(relPath = "$EXT_PREFIX/${hit.relPath}") else hit
}
