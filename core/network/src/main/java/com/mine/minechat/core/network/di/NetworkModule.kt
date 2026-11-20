package com.mine.minechat.core.network.di

import com.mine.minechat.core.domain.debug.HttpCaptureGate
import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.EmbeddingRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import com.mine.minechat.core.domain.repository.RerankRepository
import com.mine.minechat.core.domain.repository.GeminiVoicesRepository
import com.mine.minechat.core.network.voice.GeminiVoicesRepositoryImpl
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.domain.tool.VercelGateway
import com.mine.minechat.core.network.chat.ChatStreamRepositoryImpl
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.core.network.embedding.EmbeddingRepositoryImpl
import com.mine.minechat.core.network.embedding.RerankRepositoryImpl
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.imagegen.ImageGenerationRepositoryImpl
import com.mine.minechat.core.network.model.RemoteModelRepositoryImpl
import com.mine.minechat.core.network.vercel.VercelGatewayClient
import com.mine.minechat.core.network.voice.AsrRepositoryImpl
import com.mine.minechat.core.network.voice.TtsRepositoryImpl
import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.network.search.WebSearchClient
import okhttp3.OkHttpClient
import org.koin.dsl.module

// core:network 的 Koin 装配：流式补全 / 模型目录 / 嵌入排序 / 生图 / 语音双向 / 网络抓包
val networkModule = module {
    single {
        val media = getKoin()
        com.mine.minechat.core.network.comfy.ComfyClient(get()) { reference ->
            media.get<com.mine.minechat.core.domain.repository.MediaRepository>().saveLocal(reference)
        }
    }
    single<com.mine.minechat.core.domain.generation.ComfyProfileTest> {
        com.mine.minechat.core.network.comfy.ComfyProfileVerifier(get(),get<android.content.Context>().cacheDir)
    }
    single<com.mine.minechat.core.domain.generation.ComfyDefinitions> {
        com.mine.minechat.core.domain.generation.ComfyDefinitions(get<com.mine.minechat.core.network.comfy.ComfyClient>()::definitions)
    }
    single<com.mine.minechat.core.domain.generation.VideoGateway> { com.mine.minechat.core.network.videogen.VideoNetworkGateway(get(), get()) }
    single { NetworkLogStore(get<android.content.Context>().cacheDir.resolve("network-requests")) }
    single<NetworkLogRepository> { get<NetworkLogStore>() }
    // 「记录 HTTP 响应体」的同步闸：app 启动时订阅偏好流写入，拦截器同步读
    single { HttpCaptureGate() }
    single { NetworkDebugInterceptor(get(), get()) }
    // 共享 OkHttp：各站点注入 HttpClients 派生读超时；core:tools 与 Coil 按类型取 base 共享连接池
    single { HttpClients(get()) }
    single<OkHttpClient> { get<HttpClients>().base }
    single<WebSearchRepository> { WebSearchClient(get()) }
    single<VercelGateway> { VercelGatewayClient(get(), get<HttpClients>()) }
    single<ChatStreamRepository> { ChatStreamRepositoryImpl(get(), media = getOrNull()) }
    single<RemoteModelRepository> { RemoteModelRepositoryImpl(get()) }
    single<EmbeddingRepository> { EmbeddingRepositoryImpl(get()) }
    single<RerankRepository> { RerankRepositoryImpl(get()) }
    single<com.mine.minechat.core.domain.repository.AdvancedImageGenerationRepository> { com.mine.minechat.core.network.imagegen.advanced.AdvancedImageRouter(get(), get<android.content.Context>().cacheDir) }
    single<ImageGenerationRepository> { ImageGenerationRepositoryImpl(get()) }
    // 语音合成（云端 HTTP，OpenAI 兼容 /audio/speech；不含本地引擎）
    single<TtsRepository> { TtsRepositoryImpl(get()) }
    single<GeminiVoicesRepository> { GeminiVoicesRepositoryImpl(get<HttpClients>()) }
    // 语音识别（云端 HTTP，OpenAI 兼容 /audio/transcriptions，multipart）
    single<AsrRepository> { AsrRepositoryImpl(get()) }
}
