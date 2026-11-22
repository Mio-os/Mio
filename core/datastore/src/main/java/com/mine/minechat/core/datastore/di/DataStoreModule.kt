package com.mine.minechat.core.datastore.di

import com.mine.minechat.core.datastore.PreferenceSettingsDataStore
import com.mine.minechat.core.datastore.PetSettingsDataStore
import com.mine.minechat.core.datastore.SelectionDataStore
import com.mine.minechat.core.datastore.SettingsDataStore
import com.mine.minechat.core.datastore.ToolDescriptionDataStore
import com.mine.minechat.core.datastore.ToolSettingsDataStore
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import org.koin.core.qualifier.named
import com.mine.minechat.core.datastore.advancedImageProfiles
import com.mine.minechat.core.datastore.videoProfiles

// Preferences DataStore 五个实例：主题/颜色/自定义主题+特效/档案/字体（settings）+ 偏好开关
// + 当前模型/助手（selection）+ 工具描述覆盖（tool_descriptions）+ 工具级配置（tool_settings）
val dataStoreModule = module {
    single { SettingsDataStore(androidContext()) }
    single { PreferenceSettingsDataStore(androidContext()) }
    single { PetSettingsDataStore(androidContext()) }
    single { SelectionDataStore(androidContext()) }
    single { com.mine.minechat.core.datastore.SessionPermissionDataStore(androidContext()) }
    single(named("advanced_image_profiles")) { androidContext().advancedImageProfiles }
    single(named("video_profiles")) { androidContext().videoProfiles }
    single { com.mine.minechat.core.datastore.AdvancedImageProfileStore(get(named("advanced_image_profiles"))) }
    single { com.mine.minechat.core.datastore.VideoProfileStore(get(named("video_profiles"))) }
    single { ToolDescriptionDataStore(androidContext()) }
    single { ToolSettingsDataStore(androidContext()) }
}
