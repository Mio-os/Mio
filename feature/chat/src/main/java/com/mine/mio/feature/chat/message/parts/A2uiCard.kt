package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.respectMessageSurface
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiDeleteSurfaceMessage
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.a2ui.A2uiEnvelopeReader
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.A2uiProtocol
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.LocalListAnchor
import dev.chrisbanes.haze.HazeState

private const val A2uiFallbackResizeMillis = 320
private val A2uiPlaceholderVerticalPadding = 6.dp
private val A2uiSurfaceSpacing = 6.dp

// A2UI 卡片渲染（方案档案 D4 + M2 跨块编排）：
// - 占位：块开且尚无已闭合信封 → 小占位行；
// - 渐进：信封逐个闭合逐个投喂（宿主 fed 游标只喂新到者——createSurface 重复投喂会被拒），
//   卡片原地长出（animateContentSize 同正文刀路，§3.9 高度纪律）；
// - 归属：消息级共享 processor（A2uiCardHost，M2）——后块可编排前块的面；各卡只画自己块建的面；
// - 降级：流结束仍未闭合 / 信封解析或投喂被拒 → 简短提示，原文由用户展开。
@Composable
internal fun A2uiCard(
    part: ChatMessagePart.A2ui,
    partIndex: Int,
    ordinal: Int,
    host: A2uiCardHost,
    hazeState: HazeState?,
) {
    val streaming = LocalBodyStreaming.current
    // 统一 SWR 准备：part.raw 增量更新时持有上一帧有效解析产物，避免卡片被卸载闪回占位行。
    val prepared = com.mine.mio.core.contentui.rememberStablePrepared<PreparedA2ui>(
        ownerKey = host to ordinal,
        part.raw,
        prepare = { host.preparation(ordinal).prepare(part.raw) },
    )
    val envelopes = prepared?.result?.envelopes.orEmpty()
    val invalidBody = prepared != null && part.closed && (prepared.result.complete != true || envelopes.isEmpty())

    val warning = when {
        host.rejected[ordinal] == true || invalidBody -> R.string.chat_a2ui_rejected
        !streaming && !part.closed -> R.string.chat_a2ui_incomplete
        else -> null
    }
    // 流式增长及降级展开沿用壳内的同一个尺寸节点；已完成的正常卡回屏时直接测量。
    val growth = when {
        warning != null -> Modifier.animateContentSize(tween(A2uiFallbackResizeMillis, easing = LinearEasing))
        streaming -> Modifier.animateContentSize()
        else -> Modifier
    }
    A2uiShell(hazeState) {
        Box(Modifier.fillMaxWidth().then(growth)) {
            when {
                warning != null -> A2uiFallback(part.raw, stringResource(warning))
                envelopes.isEmpty() -> A2uiPlaceholder()
                else -> A2uiSurfaceHost(prepared!!, partIndex, ordinal, host)
            }
        }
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

@Composable
private fun A2uiPlaceholder() {
    Text(
        text = stringResource(R.string.chat_a2ui_loading),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = A2uiPlaceholderVerticalPadding),
    )
}

// 渲染宿主：信封增量投喂进消息级 processor；只画本 partIndex 建的面（跨块更新经共享 activeSurfaces 自然生效）。
// 投喂键挂 restartEpoch——插话段重启后账本清零，全体卡重新从零投喂。
// 账本键 = [ordinal]（卡序号，跨「流式/落库回读」稳定）；归属 owner 值 = [partIndex]（当前绝对下标，
// 每次组合幂等重登记——落库丢空白分片导致下标前移时，归属自动跟上，不再出现「喂过但画不出」）。
@Composable
private fun A2uiSurfaceHost(
    prepared: PreparedA2ui,
    partIndex: Int,
    ordinal: Int,
    host: A2uiCardHost,
) {
    val restartEpoch = host.restartEpoch.intValue
    val envelopes = prepared.result.envelopes
    LaunchedEffect(prepared, partIndex, restartEpoch) {
        var fedCount = host.fed[ordinal] ?: 0
        // 段重启检测：已喂信封前缀对不上（steer 清 parts 后同消息重吐卡）→ 删旧面清账本从零重喂
        val previous = host.fedEnvelopes[ordinal]
        if (fedCount > 0 && (envelopes.size < fedCount || previous == null || envelopes.take(fedCount) != previous)) {
            host.resetForRestart()
            fedCount = 0
        }
        if (host.cardOwners.put(ordinal, partIndex) != partIndex) {
            host.ownedSurfaces[ordinal]?.forEach { host.owner[it] = partIndex }
        }
        while (fedCount < envelopes.size) {
            val message = prepared.messages[fedCount]
            when (message) {
                is A2uiCreateSurfaceMessage -> {
                    host.owner[message.surfaceId] = partIndex
                    host.ownedSurfaces.getOrPut(ordinal) { HashSet() }.add(message.surfaceId)
                }
                is A2uiDeleteSurfaceMessage -> {
                    host.owner.remove(message.surfaceId)
                    host.ownedSurfaces.values.forEach { it.remove(message.surfaceId) }
                }
                else -> Unit
            }
            val ok = message != null && runCatching { host.processor.processMessage(message) }.isSuccess
            fedCount++
            host.fed[ordinal] = fedCount
            host.fedEnvelopes[ordinal] = envelopes.take(fedCount)
            if (!ok) {
                host.rejected[ordinal] = true
                break
            }
        }
    }
    val surfaces by host.processor.activeSurfaces.collectAsStateWithLifecycle()
    val mine by remember(host, partIndex) {
        androidx.compose.runtime.derivedStateOf { surfaces.filter { host.owner[it.id] == partIndex } }
    }
    // ⚠ 不限高（用户令 2026-11-12：写多高渲染多高）——List 纵向滚动件的无限高崩溃由
    // A2uiEnvelopeMapper 在映射层把纵向 List 改写为 Column 解决（M2.3），容器不再设界。
    Column(
        verticalArrangement = Arrangement.spacedBy(A2uiSurfaceSpacing),
        modifier = Modifier.fillMaxWidth(),
    ) {
        mine.forEach { surface -> key(surface.id) { A2uiSurface(surfaceModel = surface) } }
    }
}

@Composable
private fun A2uiFallback(raw: String, caption: String) {
    var expanded by rememberSaveable(raw) { mutableStateOf(false) }
    val anchor = LocalListAnchor.current
    Column(Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingM)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                caption, modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { if (!expanded) anchor?.enterReading(); expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.chat_a2ui_hide_source else R.string.chat_a2ui_show_source))
            }
        }
        if (expanded) {
            Text(
                text = raw,
                modifier = Modifier.padding(bottom = Dimens.spacingM),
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
    MaterialTheme { A2uiShell(null) { A2uiPlaceholder() } }
}

@Preview(showBackground = true)
@Composable
private fun A2uiSourceBlockPreview() {
    MaterialTheme {
        A2uiShell(null) {
            A2uiFallback("<a2ui-json>[{\"version\":\"v0.9.1\",", stringResource(R.string.chat_a2ui_incomplete))
        }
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
