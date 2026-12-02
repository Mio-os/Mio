package com.mine.mio.core.network.di

import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.network.media.JvmMediaCodec
import com.mine.mio.core.domain.repository.AsrRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.EmbeddingRepository
import com.mine.mio.core.domain.repository.GeminiVoicesRepository
import com.mine.mio.core.domain.repository.ImageGenerationRepository
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.domain.repository.RemoteModelRepository
import com.mine.mio.core.domain.repository.RerankRepository
import com.mine.mio.core.domain.repository.TtsRepository
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.tool.VercelGateway
import com.mine.mio.core.network.chat.ChatStreamRepositoryImpl
import com.mine.mio.core.network.chat.ImageEncoder
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.embedding.EmbeddingRepositoryImpl
import com.mine.mio.core.network.embedding.RerankRepositoryImpl
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.imagegen.ImageGenerationRepositoryImpl
import com.mine.mio.core.network.model.RemoteModelRepositoryImpl
import com.mine.mio.core.network.search.WebSearchClient
import com.mine.mio.core.network.vercel.VercelGatewayClient
import com.mine.mio.core.network.voice.AsrRepositoryImpl
import com.mine.mio.core.network.voice.GeminiVoicesRepositoryImpl
import com.mine.mio.core.network.voice.TtsRepositoryImpl
import okhttp3.OkHttpClient
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.io.File

// core:network 的纯 JVM Koin 装配：流式补全 / 模型目录 / 嵌入排序 / 生图 / 语音双向 / 网络抓包。
// 缓存目录由宿主注入（Android 传 androidContext().cacheDir；桌面/服务端传应用缓存目录）。
fun networkCoreModule(cacheDir: Scope.() -> File): Module = module {
    single {
        val media = getKoin()
        com.mine.mio.core.network.comfy.ComfyClient(get()) { reference ->
            val repo = media.getOrNull<com.mine.mio.core.domain.repository.MediaRepository>(named("local_backend"))
                ?: media.get()
            repo.saveLocal(reference)
        }
    }
    single<com.mine.mio.core.domain.generation.ComfyProfileTest>(named("local_backend")) {
        com.mine.mio.core.network.comfy.ComfyProfileVerifier(
            client = get(),
            cache = cacheDir(),
            mediaCodec = getOrNull<PlatformMediaCodec>() ?: JvmMediaCodec,
        )
    }
    single<com.mine.mio.core.domain.generation.ComfyProfileTest> {
        get<com.mine.mio.core.domain.generation.ComfyProfileTest>(named("local_backend"))
    }
    single<com.mine.mio.core.domain.generation.ComfyDefinitions>(named("local_backend")) {
        com.mine.mio.core.domain.generation.ComfyDefinitions(get<com.mine.mio.core.network.comfy.ComfyClient>()::definitions)
    }
    single<com.mine.mio.core.domain.generation.ComfyDefinitions> {
        get<com.mine.mio.core.domain.generation.ComfyDefinitions>(named("local_backend"))
    }
    single<com.mine.mio.core.domain.generation.VideoGateway> { com.mine.mio.core.network.videogen.VideoNetworkGateway(get(), get()) }
    single { NetworkLogStore(cacheDir().resolve("network-requests")) }
    single<NetworkLogRepository>(named("local_backend")) { get<NetworkLogStore>() }
    single<NetworkLogRepository> { get<NetworkLogStore>() }
    // 「记录 HTTP 响应体」的同步闸：app 启动时订阅偏好流写入，拦截器同步读
    single { HttpCaptureGate() }
    single { NetworkDebugInterceptor(get(), get()) }
    // 共享 OkHttp：各站点注入 HttpClients 派生读超时；core:tools 与 Coil 按类型取 base 共享连接池
    single { HttpClients(get()) }
    single<OkHttpClient> { get<HttpClients>().base }
    single { WebSearchClient(get()) }
    single<WebSearchRepository>(named("local_backend")) { get<WebSearchClient>() }
    single<WebSearchRepository> { get<WebSearchClient>() }
    single<VercelGateway>(named("local_backend")) {
        VercelGatewayClient(getOrNull(named("local_backend")) ?: get(), get<HttpClients>())
    }
    single<VercelGateway> { get<VercelGateway>(named("local_backend")) }
    single { com.mine.mio.core.network.chat.ChatProtocolRegistry.withBuiltins() }
    single {
        val koin = getKoin()
        getOrNull<PlatformMediaCodec>()?.let { ImageEncoder.codec = it }
        ChatStreamRepositoryImpl(
            http = get(),
            media = getOrNull(named("local_backend")) ?: getOrNull(),
            protocols = get(),
            harnessEventsProvider = { koin.getOrNull() },
        )
    }
    single<ChatStreamRepository>(named("local_backend")) { get<ChatStreamRepositoryImpl>() }
    single<ChatStreamRepository> { get<ChatStreamRepositoryImpl>() }
    single { RemoteModelRepositoryImpl(get()) }
    single<RemoteModelRepository>(named("local_backend")) { get<RemoteModelRepositoryImpl>() }
    single<RemoteModelRepository> { get<RemoteModelRepositoryImpl>() }
    single<EmbeddingRepository> { EmbeddingRepositoryImpl(get()) }
    single<RerankRepository> { RerankRepositoryImpl(get()) }
    single<com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository>(named("local_backend")) {
        com.mine.mio.core.network.imagegen.advanced.AdvancedImageRouter(get(), cacheDir())
    }
    single<com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository> {
        get<com.mine.mio.core.domain.repository.AdvancedImageGenerationRepository>(named("local_backend"))
    }
    single<ImageGenerationRepository>(named("local_backend")) { ImageGenerationRepositoryImpl(get()) }
    single<ImageGenerationRepository> { get<ImageGenerationRepository>(named("local_backend")) }
    // 语音合成（云端 HTTP，OpenAI 兼容 /audio/speech；不含本地引擎）
    single<TtsRepository>(named("local_backend")) { TtsRepositoryImpl(get()) }
    single<TtsRepository> { get<TtsRepository>(named("local_backend")) }
    single<GeminiVoicesRepository>(named("local_backend")) { GeminiVoicesRepositoryImpl(get<HttpClients>()) }
    single<GeminiVoicesRepository> { get<GeminiVoicesRepository>(named("local_backend")) }
    // 语音识别（云端 HTTP，OpenAI 兼容 /audio/transcriptions，multipart）
    single<AsrRepository>(named("local_backend")) { AsrRepositoryImpl(get()) }
    single<AsrRepository> { get<AsrRepository>(named("local_backend")) }
}
