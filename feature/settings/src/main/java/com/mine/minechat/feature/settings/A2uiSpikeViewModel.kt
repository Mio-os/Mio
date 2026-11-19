package com.mine.minechat.feature.settings

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.ui.A2uiMessageProcessor
import androidx.a2ui.model.catalog.functions.A2uiLocaleProvider
import androidx.a2ui.model.catalog.functions.A2uiMessageFormatter
import androidx.a2ui.model.catalog.functions.A2uiUrlOpener
import androidx.a2ui.model.processor.A2uiMessageParser
import androidx.a2ui.model.processor.A2uiSurfaceModel
import androidx.a2ui.model.processor.processInput
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.a2ui.catalog.A2uiAudioPlayerRenderer
import androidx.compose.material3.a2ui.catalog.A2uiImageRenderer
import androidx.compose.material3.a2ui.catalog.A2uiVideoRenderer
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import androidx.compose.material3.a2ui.catalog.materialA2uiBasicCatalogV1
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A2UI 试点 VM：Processor 工厂 + 后台 collectMessages（官方 ViewModel 接入模式），
 * 消息源 = [A2uiDemoScript] 手写剧本（非网络流）。demo 面不与任何聊天/消息链路相接。
 */
class A2uiSpikeViewModel : ViewModel() {
    private val parser: A2uiMessageParser<String> = A2uiMessageParser()
    private val processor = A2uiMessageProcessor(catalogs = listOf(demoCatalog()))

    /** 渲染面列表（数据层暴露，Screen 经 collectAsStateWithLifecycle 消费） */
    val surfaces: StateFlow<List<A2uiSurfaceModel>> = processor.activeSurfaces

    private val _uiState = MutableStateFlow(A2uiSpikeUiState())
    val uiState: StateFlow<A2uiSpikeUiState> = _uiState.asStateFlow()

    init {
        // 官方模式：消息处理住后台协程（快照感知状态由此喂进 UI）；出站事件（Button 动作）回显到页尾
        viewModelScope.launch(Dispatchers.Default) { processor.collectMessages() }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            processor.outboundEvents.collect { msg ->
                _uiState.update { it.copy(events = (it.events + msg.toString()).takeLast(8)) }
            }
        }
    }

    /** ① 装载演示：删旧面 → 建面（库原生 v0_9 目录）→ 发组件树 → 发初始数据 */
    fun onLoadDemoClick() {
        feed(A2uiDemoScript.deleteSurface())
        feed(A2uiDemoScript.createSurface(A2uiDemoScript.CatalogUriPrimary))
        feed(A2uiDemoScript.components())
        feed(A2uiDemoScript.initialData())
    }

    /** ③ 备选目录重建：换 0.9.1 规范示例的 v0_9_1 目录 id（诊断位：若主目录被拒） */
    fun onAltCatalogClick() {
        feed(A2uiDemoScript.deleteSurface())
        feed(A2uiDemoScript.createSurface(A2uiDemoScript.CatalogUriAlt))
        feed(A2uiDemoScript.components())
        feed(A2uiDemoScript.initialData())
    }

    /** ② 模拟流式更新：名称四连补丁（纯数据热更）+ 每波列尾长出一行（组件树增量） */
    fun onStreamClick() {
        if (_uiState.value.streaming) return
        viewModelScope.launch {
            _uiState.update { it.copy(streaming = true) }
            A2uiDemoScript.nameSequence.forEachIndexed { index, name ->
                feed(A2uiDemoScript.namePatch(name))
                feed(A2uiDemoScript.appendedNote(index + 1))
                delay(600)
            }
            _uiState.update { it.copy(streaming = false) }
        }
    }

    private fun feed(json: String) {
        processor.processInput(parser, json)
    }
}

/** 媒体三渲染器给空桩（试点不含图/视/音），文本件套与 URL/格式化走最小实现 */
private fun demoCatalog() = materialA2uiBasicCatalogV1(
    image = MaterialA2uiBasicCatalogV1Defaults.image { _, _, _, modifier, _ -> Box(modifier) },
    video = MaterialA2uiBasicCatalogV1Defaults.video { _, modifier, _ -> Box(modifier) },
    audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer { _, _, modifier, _ -> Box(modifier) },
    urlOpener = A2uiUrlOpener { },
    messageFormatter = A2uiMessageFormatter { pattern, _, _ -> pattern },
    localeProvider = A2uiLocaleProvider { Locale.getDefault() },
)
