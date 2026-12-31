package com.mine.mio.feature.automation.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.automation.AutomationBindingsViewModel
import com.mine.mio.feature.automation.AutomationEditorViewModel
import com.mine.mio.feature.automation.AutomationScopePickerViewModel
import com.mine.mio.feature.automation.AutomationTaskViewModel
import com.mine.mio.feature.automation.AutomationViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val automationFeatureModule = module {
    viewModel {
        val api = get<MioApi>()
        AutomationViewModel(
            repo = api.automation.automations,
            sessions = api.chat.sessions,
        )
    }
    viewModel {
        val api = get<MioApi>()
        AutomationTaskViewModel(
            repo = api.automation.automations,
            assistantRepo = api.chat.assistants,
            modelRepo = api.chat.models,
            presetRepo = api.assets.presets,
            sessions = api.chat.sessions,
        )
    }
    viewModel {
        val api = get<MioApi>()
        AutomationEditorViewModel(
            repo = api.automation.automations,
            assistantRepo = api.chat.assistants,
            modelRepo = api.chat.models,
            presetRepo = api.assets.presets,
            sessions = api.chat.sessions,
        )
    }
    viewModel {
        val api = get<MioApi>()
        AutomationBindingsViewModel(
            automation = api.automation.automations,
            presets = api.assets.presets,
            regexes = api.assets.regexGroups,
            sessions = api.chat.sessions,
            knowledge = api.assets.knowledgeBases,
            models = api.chat.models,
            workspaces = api.assets.containers,
            videos = api.media.videoProfiles,
            advanced = api.media.advancedImageProfiles,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        AutomationScopePickerViewModel(
            assistants = api.chat.assistants,
            sessions = api.chat.sessions,
        )
    }
}
