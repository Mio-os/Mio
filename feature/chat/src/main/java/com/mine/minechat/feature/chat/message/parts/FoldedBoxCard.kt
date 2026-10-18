package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.AssistantBodyBubble
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.UserBodyBubble
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext

private val BoxCardShape = RoundedCornerShape(16.dp)
private val DialogShape = RoundedCornerShape(20.dp)
// 弹窗高度封顶系数（屏高占比）：少量 → 包内容即矮；封顶后内部滚动（2026-10-18 五拍动态高度）
private const val FoldDialogMaxHeightFactor = 0.78f

/**
 * 装箱盒头卡片（`design/功能/块装箱/方案.md` §2）：一行摘要「已收起 N 块 · 思考 a · 工具 b · 正文 c」，
 * 点击开 [FoldBoxDialog]。**渲染成本恒定**（一张卡 + 计数文本）——盒内几十块永不进组合树，
 * 这是本功能的性能本体。进场动画由调用方（MessageBubble 的 boxShown 状态）承载。
 */
@Composable
internal fun FoldedBoxCard(fold: FoldResult, config: MessageDisplayConfig) {
    var open by remember { mutableStateOf(false) }
    Surface(
        shape = BoxCardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clip(BoxCardShape).clickable { open = true },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Chat_Tool,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize),
            )
            Text(
                text = stringResource(
                    R.string.chat_fold_box_header,
                    fold.boxTotal, fold.boxThinking, fold.boxTool, fold.boxText,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = Dimens.spacingS),
            )
        }
    }
    if (open) FoldBoxDialog(fold, config, onDismiss = { open = false })
}

/**
 * 盒子弹窗（用户拍板：浮层懒列表）：列表项 = 盒内一个块，项头轻渲染；**点开该项才组合真内容**
 * （渲染级懒加载——未点开的块零内容组合）；内容复用既有渲染器（思考链卡 / 正文气泡）。
 * 高度动态（2026-10-18 五拍）：少量项 → 包内容即矮；至屏高 78% 封顶后内部滚动——LazyColumn 在
 * 有界约束下只会撑满 max ⇒ 换普通 Column + verticalScroll（头列表放弃回收；头为轻渲染，
 * 点开才组真内容的核心懒加载不受影响）。
 */
@Composable
private fun FoldBoxDialog(fold: FoldResult, config: MessageDisplayConfig, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * FoldDialogMaxHeightFactor
        // TODO(debug) 盒子全链路取证（结案后删）：帧时间轴（OnPreDraw）+ 关弹窗落盘 → BoxProbe
        val probeView = LocalView.current
        val probeScroll = rememberScrollState()
        BoxProbeHost(view = probeView, items = fold.box.size, scroll = probeScroll)
        Surface(
            shape = DialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(0.95f).heightIn(max = maxHeight)
                // TODO(debug) C 路（结案后删）：弹窗根高度逐帧差 = 窗口级 resize 帧
                .let { if (ProbeGate.ON) it.onGloballyPositioned { BoxProbe.onDialogSize(it.size.height) } else it },
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.chat_fold_box_title, fold.boxTotal),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(probeScroll)
                        // TODO(debug) B 路（结案后删）：滚动列整树测量计时——非 lazy 列每帧全量重测的直接量
                        .let { m ->
                            if (ProbeGate.ON) m.layout { measurable, constraints ->
                                val t0 = System.nanoTime()
                                val placeable = measurable.measure(constraints)
                                BoxProbe.onRootMeasure(System.nanoTime() - t0)
                                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                            } else m
                        },
                ) {
                    fold.box.forEach { block ->
                        key(block.foldKey()) { FoldBoxItem(block, config) }
                    }
                }
            }
        }
    }
}

/** 弹窗内一项：轻头（类型图标 + 标题 + 展开箭头）+ 点开后的块内容（Accordion，揭示动画 = 共享 [RevealBox]）。 */
@Composable
private fun FoldBoxItem(block: MessagePartBlock, config: MessageDisplayConfig) {
    var expanded by remember(block) { mutableStateOf(false) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable {
                    // TODO(debug) A 路起点（结案后删）：tap 帧归因锚点
                    if (ProbeGate.ON) BoxProbe.onAccordionTap(block.foldKey())
                    expanded = !expanded
                }
                .padding(vertical = 6.dp),
        ) {
            Box(modifier = Modifier.width(ChatPartsDimens.iconSlotWidth), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = when (block) {
                        is MessagePartBlock.ThinkingBlock -> AppIcons.Model_Thinking
                        else -> AppIcons.Chat_Text
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(ChatPartsDimens.stepIconSize),
                )
            }
            Text(
                text = foldItemTitle(block),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(ChatPartsDimens.stepIconSize).rotate(if (expanded) -90f else 90f),
            )
        }
        RevealBox(visible = expanded) {
            // 弹窗内不复用 messageId 的富内容路由（盒内是历史块，富交互 WebView 不值得在弹窗里拉起）
            Box(
                modifier = Modifier.padding(start = ChatPartsDimens.iconSlotWidth)
                    // TODO(debug) A 路终点（结案后删）：tap → 内容首布局延迟 = 点开帧懒组合 spike 整帧代价
                    .let { if (ProbeGate.ON) it.onGloballyPositioned { BoxProbe.onItemContentFirstLayout() } else it },
            ) {
                when (block) {
                    is MessagePartBlock.ThinkingBlock ->
                        ThinkingBlock(block.steps, autoCollapse = false)
                    is MessagePartBlock.ContentBlock ->
                        if (block.part is ChatMessagePart.Text) AssistantBodyBubble(block.part.content, config) else Unit
                }
            }
        }
    }
}

/** 项头标题：思考链（含工具数）/ 正文（字数）。 */
@Composable
private fun foldItemTitle(block: MessagePartBlock): String = when (block) {
    is MessagePartBlock.ThinkingBlock -> {
        val thinking = block.steps.count { it is ChatMessagePart.Thinking }
        val tool = block.steps.count { it is ChatMessagePart.Tool }
        if (tool > 0) stringResource(R.string.chat_fold_item_chain_with_tools, thinking, tool)
        else stringResource(R.string.chat_fold_item_chain, thinking)
    }
    is MessagePartBlock.ContentBlock -> {
        val len = (block.part as? ChatMessagePart.Text)?.content?.length ?: 0
        stringResource(R.string.chat_fold_item_text, len)
    }
}

/**
 * 共享块渲染器（自 MessageBubble 的 when 分派抽出，装箱内联/弹窗/Grace 离场三处同源）：
 * 思考链 → [ThinkingBlock]；内容块按类型分派（富内容语境按块标识提供）。
 */
@Composable
internal fun PartBlockItem(
    block: MessagePartBlock,
    isUser: Boolean,
    config: MessageDisplayConfig,
    messageId: String,
) {
    when (block) {
        is MessagePartBlock.ThinkingBlock -> ThinkingBlock(
            block.steps,
            blur = config.glassBlur,
            hazeState = config.hazeState,
            autoCollapse = config.autoCollapseThinking,
        )
        is MessagePartBlock.ContentBlock -> ProvideRichContentContext(
            messageId, block.partIndex, config.mermaidEnabled, config.richHtmlEnabled,
        ) {
            when (val part = block.part) {
                is ChatMessagePart.Text -> if (isUser) UserBodyBubble(part.content, config) else AssistantBodyBubble(part.content, config)
                is ChatMessagePart.Image -> ImageAttachment(part.url)
                is ChatMessagePart.Document -> DocumentAttachment(part.fileName)
                is ChatMessagePart.Summary -> SummaryBlock(part, config)
                else -> Unit
            }
        }
    }
}
