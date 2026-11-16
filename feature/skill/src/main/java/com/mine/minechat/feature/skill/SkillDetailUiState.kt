package com.mine.minechat.feature.skill

import com.mine.minechat.core.model.SkillFileEntry

// 技能详情页 UiState：文件资产树（当前目录级）+ 导航路径 + 删除瞬时态
// （新建弹窗 = 页面局部态 + 公共 NewEntryDialog，2026-11-11 对齐工作区格式）
data class SkillDetailUiState(
    val skillName: String = "",
    // 当前浏览目录（相对技能根，正斜杠分隔；空 = 技能根）
    val currentPath: String = "",
    val entries: List<SkillFileEntry> = emptyList(),
    val loading: Boolean = true,
    val deleteTarget: SkillFileEntry? = null,
    val error: String? = null,
) {
    val breadcrumb: List<String>
        get() = if (currentPath.isEmpty()) emptyList() else currentPath.split("/")
}
