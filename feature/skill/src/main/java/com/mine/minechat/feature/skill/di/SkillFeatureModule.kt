package com.mine.minechat.feature.skill.di

import com.mine.minechat.feature.skill.SkillDetailViewModel
import com.mine.minechat.feature.skill.SkillFileEditViewModel
import com.mine.minechat.feature.skill.SkillListViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 技能 feature 装配：列表 + 详情 + 文件编辑三 ViewModel（app 壳 includes 汇聚）
val skillFeatureModule = module {
    viewModelOf(::SkillListViewModel)
    viewModelOf(::SkillDetailViewModel)
    viewModelOf(::SkillFileEditViewModel)
}
