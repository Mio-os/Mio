package com.mine.mio.feature.globalconfig.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.globalconfig.GlobalConfigViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val globalConfigModule = module {
    viewModel {
        val api = get<MioApi>()
        GlobalConfigViewModel(
            configRepository = api.chat.config,
            assistantRepository = api.chat.assistants,
            presetRepository = api.assets.presets,
            regexRepository = api.assets.regexGroups,
            knowledgeBaseRepository = api.assets.knowledgeBases,
            containerRepository = api.assets.containers,
            modelRepository = api.chat.models,
            videos = api.media.videoProfiles,
            advanced = api.media.advancedImageProfiles,
            serverNodes = getOrNull(),
        )
    }
}
