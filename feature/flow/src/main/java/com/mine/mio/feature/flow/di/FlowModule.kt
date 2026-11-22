package com.mine.mio.feature.flow.di

import com.mine.mio.feature.flow.FlowEditorViewModel
import com.mine.mio.feature.flow.FlowListViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 流程图 feature 装配：列表页 + 编辑页 ViewModel（app 壳 includes 汇聚）。
val flowFeatureModule = module {
    viewModelOf(::FlowListViewModel)
    viewModelOf(::FlowEditorViewModel)
}
