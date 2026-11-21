package com.mine.minechat.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.feature.skill.SkillDetailScreen
import com.mine.minechat.feature.skill.SkillFileEditScreen
import com.mine.minechat.feature.skill.SkillListScreen
import com.mine.minechat.feature.skill.navigation.SkillDetailRoute
import com.mine.minechat.feature.skill.navigation.SkillFileEditRoute
import com.mine.minechat.feature.skill.navigation.SkillRoute

// 技能家族 entry 装配（skill M6：列表 → 详情 → 文件编辑三页；自 SettingsNavEntries 拆出守 300 硬门，
// 同 preferenceEntries/automationEntries delegate 手法）
internal fun EntryProviderScope<NavKey>.skillEntries(
    backStack: NavBackStack<NavKey>,
) {
    entry<SkillRoute> {
        SkillListScreen(
            onBack = { backStack.removeLastOrNull() },
            onSkillClick = { summary -> backStack.add(SkillDetailRoute(skillName = summary.name)) },
        )
    }
    entry<SkillDetailRoute> { key ->
        SkillDetailScreen(
            skillName = key.skillName,
            onBack = { backStack.removeLastOrNull() },
            onOpenFile = { skillName, relPath ->
                backStack.add(SkillFileEditRoute(skillName = skillName, relPath = relPath))
            },
        )
    }
    entry<SkillFileEditRoute> { key ->
        SkillFileEditScreen(
            skillName = key.skillName,
            relPath = key.relPath,
            onBack = { backStack.removeLastOrNull() },
        )
    }
}
