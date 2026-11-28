package com.mine.mio.core.tools.android

import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.tools.di.toolCoreModule
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Android 端工具适配装配：提供 AndroidMediaCodec（BitmapFactory/ExifInterface/MediaExtractor）
// 并以 androidContext().cacheDir 挂载纯 JVM toolCoreModule。
val toolAndroidModule = module {
    single<PlatformMediaCodec> { AndroidMediaCodec }
    includes(toolCoreModule { androidContext().cacheDir })
}
