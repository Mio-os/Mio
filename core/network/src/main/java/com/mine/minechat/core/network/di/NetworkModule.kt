package com.mine.minechat.core.network.di

import com.mine.minechat.core.domain.debug.HttpCaptureGate
import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.EmbeddingRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.domain.repository.RemoteModelRepository
import com.mine.minechat.core.domain.repository.RerankRepository
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.network.chat.ChatStreamRepositoryImpl
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.core.network.embedding.EmbeddingRepositoryImpl
import com.mine.minechat.core.network.embedding.RerankRepositoryImpl
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.imagegen.ImageGenerationRepositoryImpl
import com.mine.minechat.core.network.model.RemoteModelRepositoryImpl
import com.mine.minechat.core.network.voice.AsrRepositoryImpl
import com.mine.minechat.core.network.voice.TtsRepositoryImpl
import okhttp3.OkHttpClient
import org.koin.dsl.module

// 流式补全客户端（OpenAI / Claude / Gemini 三种原生格式）+ 远端模型目录（「自动获取模型」GET /models）
// + 嵌入/排序客户端（RAG：OpenAI 兼容 /embeddings + /rerank）+ 生图客户端（图片生成 /images/generations）
// + 网络抓包（内存环形缓冲 + OkHttp 调试拦截器，共用）
val networkModule = module {
    single { NetworkLogStore() }
    single<NetworkLogRepository> { get<NetworkLogStore>() }
    // 「记录 HTTP 响应体」的同步闸：app 启动时订阅偏好流写入，拦截器同步读（详见 HttpCaptureGate KDoc）
    single { HttpCaptureGate() }
    single { NetworkDebugInterceptor(get(), get()) }
    // 共享 OkHttp：本模块内各站点注入 HttpClients 派生自己的读超时；
    // core:tools（爬页面 / MCP，与本模块**无编译期依赖**）与 Coil 按 `OkHttpClient` 类型取 [HttpClients.base]，
    // 目的只是共享那一个连接池——不要在这里再注册第二个 OkHttpClient。
    single { HttpClients(get()) }
    single<OkHttpClient> { get<HttpClients>().base }
    single<ChatStreamRepository> { ChatStreamRepositoryImpl(get()) }
    single<RemoteModelRepository> { RemoteModelRepositoryImpl(get()) }
    single<EmbeddingRepository> { EmbeddingRepositoryImpl(get()) }
    single<RerankRepository> { RerankRepositoryImpl(get()) }
    single<ImageGenerationRepository> { ImageGenerationRepositoryImpl(get()) }
    // 语音合成（云端 HTTP，OpenAI 兼容 /audio/speech；L1 配置级，不含本地引擎）
    single<TtsRepository> { TtsRepositoryImpl(get()) }
    // 语音识别（云端 HTTP，OpenAI 兼容 /audio/transcriptions，multipart；不含任何本地模型）
    single<AsrRepository> { AsrRepositoryImpl(get()) }
}
