package com.mine.minechat.feature.knowledge.di

import com.mine.minechat.feature.knowledge.KnowledgeBaseViewModel
import com.mine.minechat.feature.knowledge.KnowledgeDetailViewModel
import com.mine.minechat.feature.knowledge.KnowledgeDocumentViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 知识库 feature 装配：列表页 + 详情页 ViewModel（app 壳 includes 汇聚）
val knowledgeFeatureModule = module {
    viewModelOf(::KnowledgeBaseViewModel)
    viewModelOf(::KnowledgeDetailViewModel)
    viewModelOf(::KnowledgeDocumentViewModel)
}
