package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 技能域模型（全局文件资产，Agent Skills 开放标准形态：skills/<name>/SKILL.md + 附属文件）。
// 存储 = 文件系统即真相（app filesDir/skills），无 Room；本文件只放跨层可见的纯数据。

// 技能摘要（列表页/编目用）：name = 目录名（kebab-case），description 来自 frontmatter
@Serializable
data class SkillSummary(
    val name: String,
    val description: String,
    // 附属文件总数（含 SKILL.md；目录树递归计数）
    val fileCount: Int,
    // SKILL.md 是否在场（frontmatter 解析失败仍列出，description 给可读降级文案）
    val hasSkillMd: Boolean,
    val lastModifiedMillis: Long,
)

// 技能目录内一条文件资产（详情页浏览用；relPath 相对技能根，正斜杠分隔）
@Serializable
data class SkillFileEntry(
    val relPath: String,
    val name: String,
    val isDir: Boolean,
    val sizeBytes: Long,
)
