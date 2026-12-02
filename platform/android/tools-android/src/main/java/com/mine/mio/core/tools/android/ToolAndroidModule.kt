package com.mine.mio.core.tools.android

import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.tools.di.toolCoreModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.dsl.module

// Android 端工具适配装配：提供 AndroidMediaCodec（BitmapFactory/ExifInterface/MediaExtractor）
// 并以 androidContext().cacheDir 挂载纯 JVM toolCoreModule。
fun toolAndroidModule(localQualifier: Qualifier? = null): Module = module {
    single<PlatformMediaCodec> { AndroidMediaCodec }
    includes(toolCoreModule(cacheDir = { androidContext().cacheDir }, localQualifier = localQualifier))
}

val toolAndroidModule: Module
    get() = toolAndroidModule(localQualifier = null)
