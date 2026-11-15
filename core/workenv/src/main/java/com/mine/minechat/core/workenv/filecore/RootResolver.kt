package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WorkEnvFileEntry
import java.io.File

// 三根虚拟路径解析：默认根 = 工作区 files/；外部根用 ext/ 前缀；全局技能根用 skills/ 前缀。
// 只做「根 + 相对路径」拆分，越界校验仍归 FileOps（每根各自过 PathGuard）。
object RootResolver {

    const val EXT_PREFIX = "ext"
    const val WORKSPACE_PREFIX = "workspace"
    const val SKILLS_PREFIX = "skills"

    data class Resolved(
        val root: File,
        val rel: String,
        val external: Boolean,
        // 命中全局技能根（skills/ 前缀）；跨根 move 判据用
        val skills: Boolean = false,
        val qualifyWorkspace: Boolean = false,
    ) {
        val prefix: String get() = when {
            external -> "$EXT_PREFIX/"
            skills -> "$SKILLS_PREFIX/"
            qualifyWorkspace -> "$WORKSPACE_PREFIX/"
            else -> ""
        }
    }

    fun isExternal(raw: String): Boolean {
        val normalized = raw.trim().replace('\\', '/')
        return normalized == EXT_PREFIX || normalized.startsWith("$EXT_PREFIX/")
    }

    fun isSkills(raw: String): Boolean {
        val normalized = raw.trim().replace('\\', '/')
        return normalized == SKILLS_PREFIX || normalized.startsWith("$SKILLS_PREFIX/")
    }

    fun resolve(workspace: File, external: File?, raw: String): Resolved =
        resolve(workspace, external, null, raw)

    // skills = 全局技能根（app filesDir/skills；AI 可读可写的一等目录，与 workspace/ext 平级）
    fun resolve(workspace: File, external: File?, skills: File?, raw: String, defaultExternal: Boolean = false): Resolved {
        val input = raw.trim().replace('\\', '/')
        val unprefixed = input.removePrefix("/")
        val normalized = when (unprefixed.substringBefore('/')) {
            EXT_PREFIX, SKILLS_PREFIX, WORKSPACE_PREFIX -> unprefixed
            else -> input
        }
        if (isExternal(normalized)) {
            val root = external ?: throw WorkEnvFileException(
                "未开启外部目录（工作区详情 → 配置 → 工作区拓展）",
            )
            return Resolved(root, normalized.removePrefix(EXT_PREFIX).trimStart('/'), true)
        }
        if (isSkills(normalized)) {
            val root = skills ?: throw WorkEnvFileException(
                "技能目录不可用",
            )
            return Resolved(root, normalized.removePrefix(SKILLS_PREFIX).trimStart('/'), false, skills = true)
        }
        val rel = when {
            normalized == WORKSPACE_PREFIX -> ""
            normalized.startsWith("$WORKSPACE_PREFIX/") -> normalized.removePrefix("$WORKSPACE_PREFIX/")
            else -> normalized
        }
        if (defaultExternal && normalized.substringBefore('/') != WORKSPACE_PREFIX) {
            val root = external ?: throw WorkEnvFileException("项目目录已失效，请重新选择。")
            return Resolved(root, rel, true)
        }
        return Resolved(workspace, rel, false, qualifyWorkspace = defaultExternal)
    }

    // 外部根的结果回填 ext/ 前缀，保证 UI 与 AI 的相对路径一致
    fun prefix(entry: WorkEnvFileEntry, external: Boolean): WorkEnvFileEntry =
        if (external) entry.copy(relPath = "$EXT_PREFIX/${entry.relPath}") else entry

    fun prefix(hit: GrepHit, external: Boolean): GrepHit =
        if (external) hit.copy(relPath = "$EXT_PREFIX/${hit.relPath}") else hit

    // 技能根的结果回填 skills/ 前缀（list/grep 返回路径与 AI 相对路径一致）
    fun skillsPrefix(entry: WorkEnvFileEntry): WorkEnvFileEntry =
        entry.copy(relPath = "$SKILLS_PREFIX/${entry.relPath}")

    fun skillsPrefix(hit: GrepHit): GrepHit =
        hit.copy(relPath = "$SKILLS_PREFIX/${hit.relPath}")

    // 按解析结果统一回填前缀（ext/ 或 skills/；workspace 不带前缀）
    fun prefix(entry: WorkEnvFileEntry, resolved: Resolved): WorkEnvFileEntry =
        entry.copy(relPath = resolved.prefix + entry.relPath)

    fun prefix(hit: GrepHit, resolved: Resolved): GrepHit =
        hit.copy(relPath = resolved.prefix + hit.relPath)
}
