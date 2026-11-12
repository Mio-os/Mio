package com.mine.minechat.feature.chat.message.parts

import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiDeleteSurfaceMessage
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.a2ui.A2uiEnvelopeReader
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.model.A2uiProtocol
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.A2uiActionBus
import dev.chrisbanes.haze.HazeState

// A2UI 卡片渲染（方案档案 D4 + M2 跨块编排）：
// - 占位：块开且尚无已闭合信封 → 固定小占位行（占位已在，不参与高度轨迹）；
// - 渐进：信封逐个闭合逐个投喂（宿主 fed 游标只喂新到者——createSurface 重复投喂会被拒），
//   卡片原地长出（animateContentSize 同正文刀路，§3.9 高度纪律）；
// - 归属：消息级共享 processor（A2uiCardHost，M2）——后块可编排前块的面；各卡只画自己块建的面；
// - 降级：流结束仍未闭合 / 信封解析或投喂被拒 → 原文源码块（半截落库语义，元素级隔离不连坐）。
@Composable
internal fun A2uiCard(
    part: ChatMessagePart.A2ui,
    partIndex: Int,
    ordinal: Int,
    host: A2uiCardHost,
    hazeState: HazeState?,
) {
    val streaming = LocalBodyStreaming.current
    val envelopes = remember(part.raw) {
        runCatching { A2uiEnvelopeReader.readClosed(A2uiEnvelopeReader.blockBodyOf(part.raw)) }
            .getOrDefault(emptyList())
    }
    val rejected = host.rejected[ordinal] ?: false

    // TODO(debug) A2uiProbe 断点探针（M2.7 病灶取证：回 home 重进卡消失，结案后删）
    val branch = when {
        rejected -> "source-rejected"
        !streaming && !part.closed -> "source-unclosed"
        envelopes.isEmpty() -> "placeholder-empty"
        else -> "host"
    }
    MineLog.w(
        "A2uiProbe",
        "card pIdx=$partIndex ord=$ordinal closed=${part.closed} envN=${envelopes.size} " +
            "rejected=$rejected streaming=$streaming -> $branch",
    )
    when (branch) {
        "source-rejected" -> A2uiSourceBlock(part.raw, "⚠ 卡片格式被拒", hazeState)
        "source-unclosed" -> A2uiSourceBlock(part.raw, "⚠ 卡片未完成", hazeState)
        "placeholder-empty" -> A2uiPlaceholder(hazeState)
        else -> A2uiSurfaceHost(envelopes, partIndex, ordinal, host, hazeState)
    }
}

// A2UI 卡壳（M2.6 用户裁定：与代码块完全同款 = CodeBlock 槽表面——颗粒/发丝描边/毛玻璃；
// 颜色仍是 A2UI 渲染器自己赋予的 Material 色，壳只叠一层玻璃不换内脏色；「显示消息气泡」门同走）。
// M2.8 官方 Card 容器透壳：官方 Card = 不透明 surface 底 + 自带 outline 描边（源码实证
// CardDefaults.outlinedCardColors → OutlinedCardTokens.ContainerColor），直接盖死身后的玻璃/颗粒壳——
// 卡内把 surface/outline 两槽改透明，玻璃壳透出；其余组件色（按钮/chips/文字）原样保留。
@Composable
private fun A2uiShell(hazeState: HazeState?, content: @Composable () -> Unit) {
    val contour = MaterialTheme.shapes.large
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.CodeBlock, hazeState).respectMessageSurface()
    val innerScheme = MaterialTheme.colorScheme.copy(
        surface = Color.Transparent,
        outline = Color.Transparent,
    )
    Box(modifier = Modifier.fillMaxWidth().surface(style, contour, hazeState)) {
        MaterialTheme(colorScheme = innerScheme) { content() }
    }
}

// 占位行：块开但还没有已闭合信封——固定小尺寸，不随流抖动（壳与卡同款表面）
@Composable
private fun A2uiPlaceholder(hazeState: HazeState?) {
    A2uiShell(hazeState) {
        Text(
            text = "卡片生成中…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

// 渲染宿主：信封增量投喂进消息级 processor；只画本 partIndex 建的面（跨块更新经共享 activeSurfaces 自然生效）。
// 投喂键挂 restartEpoch——插话段重启后账本清零，全体卡重新从零投喂。
// 账本键 = [ordinal]（卡序号，跨「流式/落库回读」稳定）；归属 owner 值 = [partIndex]（当前绝对下标，
// 每次组合幂等重登记——落库丢空白分片导致下标前移时，归属自动跟上，不再出现「喂过但画不出」）。
@Composable
private fun A2uiSurfaceHost(
    envelopes: List<String>,
    partIndex: Int,
    ordinal: Int,
    host: A2uiCardHost,
    hazeState: HazeState?,
) {
    val streaming = LocalBodyStreaming.current
    val restartEpoch = host.restartEpoch.intValue
    LaunchedEffect(envelopes, restartEpoch) {
        var fedCount = host.fed[ordinal] ?: 0
        // 段重启检测：已喂信封前缀对不上（steer 清 parts 后同消息重吐卡）→ 删旧面清账本从零重喂
        val previous = host.fedEnvelopes[ordinal]
        if (fedCount > 0 && (envelopes.size < fedCount || previous == null || envelopes.take(fedCount) != previous)) {
            // TODO(debug) A2uiProbe（结案后删）
            MineLog.w("A2uiProbe", "feed RESET-detect ord=$ordinal fed=$fedCount prevNull=${previous == null} envN=${envelopes.size}")
            host.resetForRestart()
            fedCount = 0
        }
        // 归属幂等重登记（先登记后投喂——面出现前归属已定；下标漂移时这里就是自愈点）
        envelopes.forEach { envelope ->
            when (val message = A2uiEnvelopeMapper.parse(envelope)) {
                is A2uiCreateSurfaceMessage -> host.owner[message.surfaceId] = partIndex
                is A2uiDeleteSurfaceMessage -> host.owner.remove(message.surfaceId)
                else -> Unit
            }
        }
        while (fedCount < envelopes.size) {
            val message = A2uiEnvelopeMapper.parse(envelopes[fedCount])
            val ok = message != null && runCatching { host.processor.processMessage(message) }.isSuccess
            fedCount++
            host.fed[ordinal] = fedCount
            host.fedEnvelopes[ordinal] = envelopes.take(fedCount)
            // TODO(debug) A2uiProbe（结案后删）
            MineLog.w("A2uiProbe", "feed ord=$ordinal n=$fedCount ok=$ok")
            if (!ok) {
                host.rejected[ordinal] = true
                break
            }
        }
    }
    val surfaces by host.processor.activeSurfaces.collectAsStateWithLifecycle()
    val mine = surfaces.filter { host.owner[it.id] == partIndex }
    // TODO(debug) A2uiProbe（结案后删）：每次重组的面账——回 home 重进卡消失的现场就在这
    MineLog.w(
        "A2uiProbe",
        "surf pIdx=$partIndex ord=$ordinal surfaces=${surfaces.size} mine=${mine.size} " +
            "fed=${host.fed[ordinal] ?: 0} epoch=$restartEpoch " +
            "owner=${host.owner.entries.joinToString { (k, v) -> "$k->$v" }}",
    )
    // 高度动画只服务流式增长期（M2.1 修复）：完成态卡高度恒定——回屏重入挂动画 = LazyColumn 锚点被
    // 0→全高的弹簧逐帧顶（「滑一半弹回 0.5s 前」的病根）；完成态零动画 = 回屏首帧即终高。
    // ⚠ 不限高（用户令 2026-11-12：写多高渲染多高）——List 纵向滚动件的无限高崩溃由
    // A2uiEnvelopeMapper 在映射层把纵向 List 改写为 Column 解决（M2.3），容器不再设界。
    val growthModifier = if (streaming) {
        Modifier.fillMaxWidth().animateContentSize()
    } else {
        Modifier.fillMaxWidth()
    }
    // 卡壳与代码块同款（M2.6）：颗粒/描边/毛玻璃由表面引擎收口，A2UI 内部组件色原样透出
    A2uiShell(hazeState) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = growthModifier,
        ) {
            mine.forEach { surface -> key(surface.id) { A2uiSurface(surfaceModel = surface) } }
        }
    }
}

// 降级源码块：未完成/被拒的块原文直出（等宽小字），不吞不留死占位（壳与卡同款表面）
@Composable
private fun A2uiSourceBlock(raw: String, caption: String, hazeState: HazeState?) {
    A2uiShell(hazeState) {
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

@Preview(showBackground = true)
@Composable
private fun A2uiPlaceholderPreview() {
    MaterialTheme { A2uiPlaceholder(hazeState = null) }
}

@Preview(showBackground = true)
@Composable
private fun A2uiSourceBlockPreview() {
    MaterialTheme {
        A2uiSourceBlock("<a2ui-json>[{\"version\":\"v0.9.1\",", "⚠ 卡片未完成", hazeState = null)
    }
}

@Preview(showBackground = true)
@Composable
private fun A2uiCardStreamingPreview() {
    MaterialTheme {
        A2uiCard(
            ChatMessagePart.A2ui(A2uiProtocol.OPEN_TAG),
            partIndex = 0,
            ordinal = 0,
            host = A2uiCardHost(LocalContext.current, A2uiActionBus()),
            hazeState = null,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun A2uiCardClosedPreview() {
    MaterialTheme {
        A2uiCard(
            ChatMessagePart.A2ui(
                "<a2ui-json>[{\"version\":\"v0.9.1\",\"createSurface\":{\"surfaceId\":\"s\",\"catalogId\":\"" +
                    "https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json\"}}]</a2ui-json>",
            ),
            partIndex = 0,
            ordinal = 0,
            host = A2uiCardHost(LocalContext.current, A2uiActionBus()),
            hazeState = null,
        )
    }
}
