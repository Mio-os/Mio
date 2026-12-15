package com.mine.mio.core.repository.di

import com.mine.mio.core.database.di.databaseModule
import com.mine.mio.core.datastore.ProfileMirror
import com.mine.mio.core.datastore.di.clientPrefsModule
import com.mine.mio.core.datastore.di.dataStoreCoreModule
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.network.di.networkCoreModule
import com.mine.mio.core.repository.PrivateImageCleaner
import com.mine.mio.core.repository.android.AndroidProfileKeyVaults
import com.mine.mio.core.repository.android.AndroidSyncMirrorPrefs
import com.mine.mio.core.repository.android.androidImageBoundsDecoder
import com.mine.mio.core.repository.android.androidMediaContentReader
import com.mine.mio.core.repository.android.androidVideoFileInspector
import com.mine.mio.core.repository.daylight.AndroidCoarseLocationSource
import com.mine.mio.core.repository.security.KeystoreApiKeyCipher
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module
import java.io.File

// Android 仓储装配总入口：聚合 databaseModule + networkCoreModule + repositoryCoreModule（服务端真核仓）+
// dataStoreCoreModule + clientPrefsModule（Android 客户端本机偏好与冷启镜像）。
val repositoryModule: Module = module {
    includes(
        databaseModule,
        dataStoreCoreModule(
            dir = { File(androidContext().filesDir, "datastore") },
            mirrors = { AndroidSyncMirrorPrefs(androidContext()) },
        ),
        networkCoreModule { androidContext().cacheDir },
        repositoryCoreModule(
            paths = {
                val ctx = androidContext()
                RepositoryPaths(
                    filesDir = ctx.filesDir,
                    cacheDir = ctx.cacheDir,
                    noBackupDir = ctx.noBackupFilesDir,
                )
            },
            cipher = { KeystoreApiKeyCipher() },
            imageProfileKeys = { AndroidProfileKeyVaults.imageProfileKeys(sharedCipher = get()) },
            videoProfileKeys = { AndroidProfileKeyVaults.videoProfileKeys(sharedCipher = get()) },
            locationSource = { AndroidCoarseLocationSource(androidContext()) },
            mediaContentReader = { androidMediaContentReader(androidContext()) },
            imageBoundsDecoder = { androidImageBoundsDecoder },
            videoFileInspector = { androidVideoFileInspector },
            initialUserProfile = { ProfileMirror(AndroidSyncMirrorPrefs(androidContext())).snapshot() },
            onUserProfileChanged = {
                val mirror = ProfileMirror(AndroidSyncMirrorPrefs(androidContext()))
                mirror::write
            },
            referencedBackgrounds = {
                val koin = getKoin()
                val provider: () -> Collection<String> = {
                    val bg = koin.getOrNull<SettingsRepository>()?.chatBackgroundSettingsSnapshot()
                    if (bg == null) emptyList() else bg.savedBackgrounds + bg.activeBackground
                }
                provider
            },
        ),
        clientPrefsModule(
            onAvatarReplaced = {
                val cleaner = get<PrivateImageCleaner>()
                val callback: suspend (String) -> Unit = { old -> cleaner.deleteIfUnreferenced(old) }
                callback
            },
            onBackgroundRemoved = {
                val cleaner = get<PrivateImageCleaner>()
                val callback: suspend (String) -> Unit = { old -> cleaner.deleteIfUnreferenced(old) }
                callback
            },
        ),
    )
}
