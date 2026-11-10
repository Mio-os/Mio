package com.mine.minechat.feature.skill

import com.mine.minechat.core.model.SkillFileEntry

// 技能详情页 UiState：文件资产树（当前目录级）+ 导航路径 + 新建/删除瞬时态
data class SkillDetailUiState(
    val skillName: String = "",
    // 当前浏览目录（相对技能根，正斜杠分隔；空 = 技能根）
    val currentPath: String = "",
    val entries: List<SkillFileEntry> = emptyList(),
    val loading: Boolean = true,
    // 新建弹层与弹窗：sheet = 「+」动作层（文件/文件夹二选一）；kind 定 dialog 标题与动作
    val showCreateSheet: Boolean = false,
    val showCreateDialog: Boolean = false,
    val createFileKind: Boolean = true,
    val createName: String = "",
    val deleteTarget: SkillFileEntry? = null,
    val error: String? = null,
) {
    val canCreate: Boolean get() = createName.isNotBlank()
    val inSubFolder: Boolean get() = currentPath.isNotBlank()
}
