package com.mine.mio.core.repository.di

import com.mine.mio.core.database.di.databaseModule
import com.mine.mio.core.datastore.ProfileMirror
import com.mine.mio.core.datastore.di.clientPrefsModule
import com.mine.mio.core.datastore.di.dataStoreCoreModule
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.attachment.AttachmentPaths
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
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
                val filesDir = androidContext().filesDir
                val koin = getKoin()
                val callback: suspend (String) -> Unit = { old ->
                    deleteManagedPrivateImageIfUnreferenced(filesDir, koin, old)
                }
                callback
            },
            onBackgroundRemoved = {
                val filesDir = androidContext().filesDir
                val koin = getKoin()
                val callback: suspend (String) -> Unit = { old ->
                    deleteManagedPrivateImageIfUnreferenced(filesDir, koin, old)
                }
                callback
            },
        ),
    )
}

/**
 * 延迟清理不再被引用的本机私密头像/背景图：通过 [MioApi] 与 [SettingsRepository] 检查引用，
 * 绝不在 Koin 冷启动或主进程 Rust 模式下急切实例化 JVM Room `MioDatabase` / `PrivateImageCleaner`。
 */
private suspend fun deleteManagedPrivateImageIfUnreferenced(
    filesDir: File,
    koin: Koin,
    candidatePath: String,
) {
    if (MaintenanceGate.isActive()) return
    fun resolveManaged(raw: String?): File? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val local = AttachmentPaths.localPathOf(trimmed) ?: trimmed
        val file = runCatching { File(local).canonicalFile }.getOrNull() ?: return null
        val avatarsRoot = runCatching {
            File(filesDir, PrivateImageCleaner.AVATARS_DIR).canonicalPath + File.separator
        }.getOrNull() ?: return null
        val bgRoot = runCatching {
            File(filesDir, PrivateImageCleaner.BACKGROUNDS_DIR).canonicalPath + File.separator
        }.getOrNull() ?: return null
        return file.takeIf { it.path.startsWith(avatarsRoot) || it.path.startsWith(bgRoot) }
    }

    val target = resolveManaged(candidatePath) ?: return
    val referenced = HashSet<String>()
    val settings = koin.getOrNull<SettingsRepository>()
    settings?.chatBackgroundSettingsSnapshot()?.let { bg ->
        (bg.savedBackgrounds + bg.activeBackground).forEach { raw ->
            resolveManaged(raw)?.let { referenced.add(it.canonicalPath) }
        }
    }
    resolveManaged(settings?.userProfileSnapshot()?.avatar)?.let { referenced.add(it.canonicalPath) }
    val assistants = runCatching { koin.getOrNull<MioApi>()?.chat?.assistants?.assistantsNow().orEmpty() }
        .getOrDefault(emptyList())
    assistants.forEach { a ->
        resolveManaged(a.avatar)?.let { referenced.add(it.canonicalPath) }
    }
    withContext(Dispatchers.IO) {
        if (target.exists() && target.isFile && target.canonicalPath !in referenced) {
            runCatching { target.delete() }
        }
    }
}
