package com.mine.mio.feature.knowledge.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.knowledge.KnowledgeBaseViewModel
import com.mine.mio.feature.knowledge.KnowledgeDetailViewModel
import com.mine.mio.feature.knowledge.KnowledgeDocumentViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

// 知识库 feature 装配：全部经由统一 MioApi 总出口取 assets / chat 子门面
val knowledgeFeatureModule = module {
    viewModel {
        val assets = get<MioApi>().assets
        KnowledgeBaseViewModel(assets.knowledgeBases, assets.knowledgeIndex)
    }
    viewModel {
        val api = get<MioApi>()
        KnowledgeDetailViewModel(
            knowledgeBaseRepo = api.assets.knowledgeBases,
            indexRepo = api.assets.knowledgeIndex,
            modelRepo = api.chat.models,
            serverNodes = getOrNull(),
        )
    }
    viewModel { KnowledgeDocumentViewModel(get<MioApi>().assets.knowledgeIndex) }
}
