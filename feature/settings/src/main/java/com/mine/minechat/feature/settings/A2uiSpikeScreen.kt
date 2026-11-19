package com.mine.minechat.feature.settings

import androidx.a2ui.model.processor.A2uiSurfaceModel
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel

/**
 * A2UI 试点页（功能调试 → A2UI 试点，a2ui-spike 分支）：协议消息流驱动的隔离 demo，
 * 不进消息管线。三动作行：装载 / 模拟流式 / 备选目录重建；渲染面与出站事件实时回显。
 */
@Composable
fun A2uiSpikeScreen(
    viewModel: A2uiSpikeViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val surfaces by viewModel.surfaces.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    A2uiSpikeScreenContent(
        surfaces = surfaces,
        events = uiState.events,
        streaming = uiState.streaming,
        onBack = onBack,
        onLoadDemoClick = viewModel::onLoadDemoClick,
        onStreamClick = viewModel::onStreamClick,
        onAltCatalogClick = viewModel::onAltCatalogClick,
    )
}

@Composable
private fun A2uiSpikeScreenContent(
    surfaces: List<A2uiSurfaceModel>,
    events: List<String>,
    streaming: Boolean,
    onBack: () -> Unit,
    onLoadDemoClick: () -> Unit,
    onStreamClick: () -> Unit,
    onAltCatalogClick: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_a2ui_spike), onBack = onBack) {
        CardGroup(title = { Text("协议消息流") }) {
            item(
                onClick = onLoadDemoClick,
                headlineContent = { Text("① 装载演示") },
                supportingContent = { Text("建面 + 发组件树 + 发数据") },
            )
            item(
                onClick = onStreamClick,
                headlineContent = { Text(if (streaming) "② 流式播放中…" else "② 模拟流式更新") },
                supportingContent = { Text("数据补丁热更 + 组件树长出") },
            )
            item(
                onClick = onAltCatalogClick,
                headlineContent = { Text("③ 备选目录重建") },
                supportingContent = { Text("换 v0_9_1 目录 id（诊断位）") },
            )
        }
        SectionLabel("渲染面")
        if (surfaces.isEmpty()) {
            Text(
                text = "尚未创建面——点上方「① 装载演示」开始",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            surfaces.forEach { surface ->
                key(surface.id) { A2uiSurface(surfaceModel = surface) }
            }
        }
        if (events.isNotEmpty()) {
            SectionLabel("出站事件（点渲染面里的「掷骰」）")
            events.takeLast(6).forEach { line ->
                Text(text = line, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** 与 CardGroup 分组标题同视觉的裸段标签（渲染面/事件区不用气泡，Surface 自带卡面） */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun A2uiSpikeScreenPreview() {
    MineChatTheme {
        A2uiSpikeScreenContent(
            surfaces = emptyList(),
            events = emptyList(),
            streaming = false,
            onBack = {},
            onLoadDemoClick = {},
            onStreamClick = {},
            onAltCatalogClick = {},
        )
    }
}
