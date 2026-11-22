package com.mine.mio.core.datastore.di

import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.PetSettingsDataStore
import com.mine.mio.core.datastore.SelectionDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.datastore.ToolDescriptionDataStore
import com.mine.mio.core.datastore.ToolSettingsDataStore
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import org.koin.core.qualifier.named
import com.mine.mio.core.datastore.advancedImageProfiles
import com.mine.mio.core.datastore.videoProfiles

// Preferences DataStore 五个实例：主题/颜色/自定义主题+特效/档案/字体（settings）+ 偏好开关
// + 当前模型/助手（selection）+ 工具描述覆盖（tool_descriptions）+ 工具级配置（tool_settings）
val dataStoreModule = module {
    single { SettingsDataStore(androidContext()) }
    single { PreferenceSettingsDataStore(androidContext()) }
    single { PetSettingsDataStore(androidContext()) }
    single { SelectionDataStore(androidContext()) }
    single { com.mine.mio.core.datastore.SessionPermissionDataStore(androidContext()) }
    single(named("advanced_image_profiles")) { androidContext().advancedImageProfiles }
    single(named("video_profiles")) { androidContext().videoProfiles }
    single { com.mine.mio.core.datastore.AdvancedImageProfileStore(get(named("advanced_image_profiles"))) }
    single { com.mine.mio.core.datastore.VideoProfileStore(get(named("video_profiles"))) }
    single { ToolDescriptionDataStore(androidContext()) }
    single { ToolSettingsDataStore(androidContext()) }
}
