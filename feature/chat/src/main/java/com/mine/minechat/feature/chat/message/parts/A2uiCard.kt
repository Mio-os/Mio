package com.mine.minechat.feature.chat.message.parts

import androidx.a2ui.model.processor.A2uiMessageProcessor
import androidx.a2ui.model.processor.A2uiSurfaceModel
import androidx.a2ui.compose.ui.A2uiMessageProcessor
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.material3.a2ui.catalog.A2uiImageRenderer
import androidx.compose.material3.a2ui.catalog.A2uiVideoRenderer
import androidx.compose.material3.a2ui.catalog.A2uiAudioPlayerRenderer
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import androidx.compose.material3.a2ui.catalog.materialA2uiBasicCatalogV1
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.a2ui.A2uiEnvelopeReader
import com.mine.minechat.core.model.A2uiProtocol
import com.mine.minechat.core.model.ChatMessagePart

// A2UI 卡片渲染（方案档案 D4）：
// - 占位：块开且尚无已闭合信封 → 固定小占位行（占位已在，不参与高度轨迹）；
// - 渐进：信封逐个闭合逐个投喂（fed 游标只喂新到者——createSurface 重复投喂会被拒），卡片原地长出
//   （animateContentSize 同正文刀路，§3.9 高度纪律）；
// - 降级：流结束仍未闭合 / 信封解析或投喂被拒 → 原文源码块（半截落库语义，不留死占位）；
// - stableKey = messageId:partIndex——流式期 part 实例每 delta 换新，processor 必须跨实例存活。
@Composable
internal fun A2uiCard(part: ChatMessagePart.A2ui, stableKey: String) {
    val streaming = LocalBodyStreaming.current
    val envelopes = remember(part.raw) {
        runCatching { A2uiEnvelopeReader.readClosed(A2uiEnvelopeReader.blockBodyOf(part.raw)) }
            .getOrDefault(emptyList())
    }
    val rejected = remember(stableKey) { mutableStateOf(false) }

    when {
        rejected.value -> A2uiSourceBlock(part.raw, "⚠ 卡片格式被拒")
        !streaming && !part.closed -> A2uiSourceBlock(part.raw, "⚠ 卡片未完成")
        envelopes.isEmpty() -> A2uiPlaceholder()
        else -> A2uiSurfaceHost(envelopes, stableKey, onRejected = { rejected.value = true })
    }
}

// 占位行：块开但还没有已闭合信封——固定小尺寸，不随流抖动
@Composable
private fun A2uiPlaceholder() {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.padding(vertical = 2.dp),
    ) {
        Text(
            text = "卡片生成中…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

// 渲染宿主：processor 跨流式实例存活（stableKey），信封增量投喂 + 官方 Compose 渲染
@Composable
private fun A2uiSurfaceHost(
    envelopes: List<String>,
    stableKey: String,
    onRejected: () -> Unit,
) {
    val context = LocalContext.current
    val processor = remember(stableKey) {
        A2uiMessageProcessor(catalogs = listOf(basicCatalog(context)))
    }
    val fed = remember(stableKey) { mutableIntStateOf(0) }
    LaunchedEffect(processor) { processor.collectMessages() }
    LaunchedEffect(envelopes) {
        while (fed.intValue < envelopes.size) {
            val message = A2uiEnvelopeMapper.parse(envelopes[fed.intValue])
            val ok = message != null && runCatching { processor.processMessage(message) }.isSuccess
            fed.intValue++
            if (!ok) {
                onRejected()
                break
            }
        }
    }
    val surfaces by processor.activeSurfaces.collectAsStateWithLifecycle()
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
    ) {
        surfaces.forEach { surface -> key(surface.id) { A2uiSurface(surfaceModel = surface) } }
    }
}

// 降级源码块：未完成/被拒的块原文直出（等宽小字），不吞不留死占位
@Composable
private fun A2uiSourceBlock(raw: String, caption: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            Text(
                text = raw,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// 媒体三渲染器空桩（v1 卡不含图/视/音；URL 开放与按钮回传 = M2，方案档案 D7）
private fun basicCatalog(context: android.content.Context) = materialA2uiBasicCatalogV1(
    image = MaterialA2uiBasicCatalogV1Defaults.image(
        A2uiImageRenderer { _, _, _, modifier, _ -> Box(modifier) },
    ),
    video = MaterialA2uiBasicCatalogV1Defaults.video(
        A2uiVideoRenderer { _, modifier, _ -> Box(modifier) },
    ),
    audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer(
        A2uiAudioPlayerRenderer { _, _, modifier, _ -> Box(modifier) },
    ),
    functions = A2uiBasicCatalogV1.Functions(context),
)

@Preview(showBackground = true)
@Composable
private fun A2uiPlaceholderPreview() {
    MaterialTheme { A2uiPlaceholder() }
}

@Preview(showBackground = true)
@Composable
private fun A2uiSourceBlockPreview() {
    MaterialTheme {
        A2uiSourceBlock("<a2ui-json>[{\"version\":\"v0.9.1\",", "⚠ 卡片未完成")
    }
}

@Preview(showBackground = true)
@Composable
private fun A2uiCardStreamingPreview() {
    MaterialTheme { A2uiCard(ChatMessagePart.A2ui(A2uiProtocol.OPEN_TAG), stableKey = "p:0") }
}
