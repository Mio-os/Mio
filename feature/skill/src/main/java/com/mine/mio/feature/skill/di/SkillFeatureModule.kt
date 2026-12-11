package com.mine.mio.feature.skill.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.skill.SkillDetailViewModel
import com.mine.mio.feature.skill.SkillFileEditViewModel
import com.mine.mio.feature.skill.SkillListViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

// 技能 feature 装配：统一走 MioApi.assets.skills
val skillFeatureModule = module {
    viewModel { SkillListViewModel(get<MioApi>().assets.skills) }
    viewModel { SkillDetailViewModel(get<MioApi>().assets.skills) }
    viewModel { SkillFileEditViewModel(get<MioApi>().assets.skills) }
}
