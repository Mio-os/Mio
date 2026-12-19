package com.mine.mio.di

import android.content.Context
import com.mine.mio.core.datastore.SyncMirrorEditor
import com.mine.mio.core.datastore.SyncMirrorPrefs
import com.mine.mio.core.datastore.di.clientPrefsModule
import com.mine.mio.core.datastore.di.dataStoreCoreModule
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.remote.RemoteHttpClient
import com.mine.mio.core.tools.android.AndroidMediaCodec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.module.Module
import org.koin.dsl.module

private const val AVATARS_DIR = "avatars"
private const val BACKGROUNDS_DIR = "backgrounds"

// Android 客户端本机存储与基础服务装配（替代已退役的 JVM repositoryModule）：
// 仅保留本机外观/交互偏好 DataStore、同步冷启镜像、Android Keystore 加密器、昼夜定位缓存与共享 OkHttp。
internal val clientStorageModule: Module = module {
    single<ApiKeyCipher> { KeystoreApiKeyCipher() }
    single<PlatformMediaCodec> { AndroidMediaCodec }
    single { HttpCaptureGate() }
    single<OkHttpClient> { RemoteHttpClient.defaultClient() }
    single<DaylightRepository> {
        DaylightRepositoryImpl(
            locationSource = AndroidCoarseLocationSource(androidContext()),
            cacheStore = DaylightCacheStore(File(androidContext().cacheDir, "daylight_cache.json")),
        )
    }
    includes(
        dataStoreCoreModule(
            dir = { File(androidContext().filesDir, "datastore") },
            mirrors = { AndroidSyncMirrorPrefs(androidContext()) },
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

internal class AndroidSyncMirrorPrefs(private val context: Context) : SyncMirrorPrefs {
    override fun getString(file: String, key: String, default: String?): String? =
        context.getSharedPreferences(file, Context.MODE_PRIVATE).getString(key, default)

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean =
        context.getSharedPreferences(file, Context.MODE_PRIVATE).getBoolean(key, default)

    override fun edit(file: String, commit: Boolean, block: SyncMirrorEditor.() -> Unit): Boolean {
        val raw = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
        val adapter = object : SyncMirrorEditor {
            override fun putString(key: String, value: String) = apply { raw.putString(key, value) }
            override fun putBoolean(key: String, value: Boolean) = apply { raw.putBoolean(key, value) }
            override fun remove(key: String) = apply { raw.remove(key) }
        }
        block(adapter)
        return if (commit) raw.commit() else {
            raw.apply()
            true
        }
    }
}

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
            File(filesDir, AVATARS_DIR).canonicalPath + File.separator
        }.getOrNull() ?: return null
        val bgRoot = runCatching {
            File(filesDir, BACKGROUNDS_DIR).canonicalPath + File.separator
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
