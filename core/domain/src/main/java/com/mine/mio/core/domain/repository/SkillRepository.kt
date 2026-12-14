package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.UnifiedSkillItem

// 技能仓库（用户侧管理面 + AI 工具面共用实现，实现住 core:skill）：
// 技能 = 全局文件资产（filesDir/skills/<name>/SKILL.md + 附属文件），文件系统即真相，无 Room。
// 契约：失败一律 null/false + 可读错误文本（errorMessage 承载），绝不向调用方抛异常。
interface SkillRepository {
    // 技能摘要列表（目录名序）；扫描失败 = 空列表 + errorMessage
    suspend fun list(): ListSkillResult

    // 创建技能：只建目录（名称即目录名）；SKILL.md 与附属文件由用户在详情页自建——不自动生成
    suspend fun create(name: String): Boolean

    // SKILL.md frontmatter 模板（用户在详情页新建 SKILL.md 时预填；name = 技能目录名，description 占位待编辑）
    fun skillMdTemplate(skillName: String): String

    // 删除整个技能目录；false = 不存在
    suspend fun delete(name: String): Boolean

    // 技能目录浏览（relPath 相对技能根；目录优先 + 名称序）；null = 技能或路径不存在/越界
    suspend fun tree(name: String, relPath: String): List<SkillFileEntry>?

    // 读文本文件全文；null = 不存在/非文件/越界/超限
    suspend fun readText(name: String, relPath: String): String?

    // 写文本（文件不存在即创建；目录不存在 = 失败）；false = 越界/IO 失败
    suspend fun writeText(name: String, relPath: String, content: String): Boolean

    // 新建文件夹（父目录必须已存在）；false = 撞名/越界/IO 失败
    suspend fun createFolder(name: String, relPath: String): Boolean

    // 删文件或目录（递归；拒删技能根与 SKILL.md 之外的整目录仍允许）；false = 不存在/越界
    suspend fun deleteEntry(name: String, relPath: String): Boolean

    // 错误文本（最近一次操作的失败原因；操作成功即清空）
    val errorMessage: String?

    // 只读随包技能（如已启用插件自带的 skills/）：不进入用户全局编辑列表，自动并入 {{skill}} 目录与 skill 工具。
    suspend fun listBundled(): List<BundledSkill> = emptyList()

    // 按 id 读取随包技能 SKILL.md 全文；null = 不存在或已停用。
    suspend fun readBundled(id: String): String? = null

    // 4 合 1 统一渐进式技能目录（local / plugin / mcp / builtin）。
    suspend fun listUnifiedCatalog(): List<UnifiedSkillItem> = emptyList()
}

// 随包技能摘要（来源可为已启用插件包等只读资产）。
data class BundledSkill(
    val id: String,
    val name: String,
    val description: String,
    val sourceLabel: String,
)

// 列表结果：摘要 + 最近一次扫描错误（目录不可读等）
data class ListSkillResult(
    val summaries: List<SkillSummary>,
    val errorMessage: String? = null,
)
