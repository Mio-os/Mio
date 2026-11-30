package com.mine.mio.core.datastore.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.mine.mio.core.datastore.AdvancedImageProfileStore
import com.mine.mio.core.datastore.ClientActivityDataStore
import com.mine.mio.core.datastore.NoOpSyncMirrorPrefs
import com.mine.mio.core.datastore.PetSettingsDataStore
import com.mine.mio.core.datastore.PreferenceSettingsDataStore
import com.mine.mio.core.datastore.SelectionDataStore
import com.mine.mio.core.datastore.SessionPermissionDataStore
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.datastore.SyncMirrorPrefs
import com.mine.mio.core.datastore.ToolDescriptionDataStore
import com.mine.mio.core.datastore.ToolSettingsDataStore
import com.mine.mio.core.datastore.VideoProfileStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toPath
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// 进程级 Preferences DataStore 缓存（仅在未传受管 scope 时启用，如 Android 端）：
// 满足 Jetpack DataStore 同进程同文件严格单实例约束，避免 :mio_server 重建 Koin 时撞 activeFiles 异常。
private val processScopedStores = ConcurrentHashMap<String, DataStore<Preferences>>()

// 跨平台 Preferences DataStore 装配（Android / Windows / Linux 共用）：
// 落地文件与旧 Context.preferencesDataStore(name) 完全同径：<dir>/<name>.preferences_pb（Android 传 filesDir/datastore）。
// settings 实例全局单建一次，供 SettingsDataStore 与 PreferenceSettingsDataStore 共用。
fun dataStoreCoreModule(
    dir: Scope.() -> File,
    mirrors: Scope.() -> SyncMirrorPrefs = { NoOpSyncMirrorPrefs },
    scope: (Scope.() -> CoroutineScope)? = null,
): Module = module {
    fun Scope.openStore(name: String): DataStore<Preferences> {
        val root = dir()
        root.mkdirs()
        val file = File(root, "$name.preferences_pb").canonicalFile
        if (scope != null) {
            return PreferenceDataStoreFactory.createWithPath(
                scope = scope(),
                produceFile = { file.absolutePath.toPath() },
            )
        }
        return processScopedStores.computeIfAbsent(file.absolutePath) {
            PreferenceDataStoreFactory.createWithPath(
                scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
                produceFile = { file.absolutePath.toPath() },
            )
        }
    }

    single<SyncMirrorPrefs> { mirrors() }
    single<DataStore<Preferences>>(named("ds_settings")) { openStore("settings") }

    single {
        val shared: DataStore<Preferences> = get(named("ds_settings"))
        SettingsDataStore(shared, get<SyncMirrorPrefs>())
    }
    single {
        val shared: DataStore<Preferences> = get(named("ds_settings"))
        PreferenceSettingsDataStore(shared, get<SyncMirrorPrefs>())
    }
    single {
        val store = openStore("pet_settings")
        PetSettingsDataStore(store)
    }
    single {
        val store = openStore("selection")
        SelectionDataStore(store, get<SyncMirrorPrefs>())
    }
    single {
        val store = openStore("session_permissions")
        SessionPermissionDataStore(store)
    }
    single {
        val store = openStore("advanced_image_profiles")
        AdvancedImageProfileStore(store)
    }
    single {
        val store = openStore("video_profiles")
        VideoProfileStore(store)
    }
    single {
        val store = openStore("tool_descriptions")
        ToolDescriptionDataStore(store)
    }
    single {
        val store = openStore("tool_settings")
        ToolSettingsDataStore(store)
    }
    single {
        val shared: DataStore<Preferences> = get(named("ds_settings"))
        ClientActivityDataStore(shared)
    }
}
