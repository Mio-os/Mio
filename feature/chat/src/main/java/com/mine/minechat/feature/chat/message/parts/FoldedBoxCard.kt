package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.model.ChatMessagePart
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
 * 表面走 `Modifier.surface` 收口（`foldedBox` 槽）：玻璃闸开 = 真·毛玻璃（与思考卡同面），关 = 颗粒质感。
 */
@Composable
internal fun FoldedBoxCard(fold: FoldResult, config: MessageDisplayConfig) {
    var open by remember { mutableStateOf(false) }
    val haze = config.hazeState
    // 盒头卡在消息流内 ⇒ 与气泡同一条「显示消息气泡」门（关 = 颗粒态隐身 / 玻璃态无色玻璃）；
    // 弹窗内另有一份重设（LocalMessageSurfaceVisible provides true），不随本门关门
    val style = surfaceStylePack(config.glassBlur && haze != null).foldedBox.respectMessageSurface()
    Surface(
        shape = BoxCardShape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳（同思考卡/气泡的既有写法）
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        // surface 收口填/描边；再 clip 一次是给 clickable 涟漪收边（surface 内层 clip 只裁填充）
        modifier = Modifier.fillMaxWidth().surface(style, BoxCardShape, haze)
            .clip(BoxCardShape)
            .clickable { open = true },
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
 *
 * **材质（用户拍板，铁律）**：弹窗 = 独立窗口 ⇒ **一律不做 haze 高斯模糊**，外壳与内部全部
 * 噪点颗粒贴纸（外壳 = `foldedBoxDialog` 槽两包同配恒颗粒）。内部正文通过局部 `dialogConfig`
 * （`glassBlur = false` + `hazeState = null`）⇒ 自动落 MineSolid 颗粒包（连带其内嵌代码块同路），
 * 思考链裸调 [ThinkingBlock] 本就零玻璃参数。理由：采样源在主窗口，跨窗口模糊透出的是「窗后背景」
 * 而非「卡身后那层」= 观感错位 + 逐帧全价重模糊。日后要做弹窗玻璃，须先解决跨窗口采样语义。
 */
@Composable
private fun FoldBoxDialog(fold: FoldResult, config: MessageDisplayConfig, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * FoldDialogMaxHeightFactor
        val dialogStyle = surfaceStylePack(false).foldedBoxDialog
        // 弹窗内渲染配置：掐掉玻璃两件（blur 闸 + 采样源）⇒ 全部下游组件自动落颗粒包
        val dialogConfig = remember(config) { config.copy(glassBlur = false, hazeState = null) }
        // 十三拍·C 路根治（2026-10-18 真机判别实验：封顶态稳定、动态伸缩即卡）：Dialog 窗口高度随内容
        // 逐帧变 ⇒ 每帧 ViewRootImpl.relayoutWindow（WindowManager IPC + 表面重建）——gfxinfo 遍历段
        // 6.6ms 中 Compose 测量仅 0.9ms，差值即此；动画帧 17~22ms 全超 16.7 预算。修法 = 窗口与动画
        // 解耦：**窗口恒为封顶高度**（透明区不占视觉、点外照常关窗），圆角卡在窗口内自适应（纯
        // Compose 层，零窗口 IPC）——五拍动态高度观感全保留（少量矮/封顶滚动），逐帧窗口 resize 消灭。
        val scrollState = rememberScrollState()
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth(0.95f).height(maxHeight),
        ) {
            Surface(
                shape = DialogShape,
                // 填充/描边全由 Modifier.surface 收口（恒颗粒槽，两包同配）
                color = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.heightIn(max = maxHeight).surface(dialogStyle, DialogShape),
            ) {
                // 「显示消息气泡」门在弹窗内**重设为开**（用户拍板）：弹窗是独立窗口，壳与内容
                // 恒有实体底——跟着聊天流隐形会变成「一堆字浮在照片上 + 点按区还在」，不可读。
                CompositionLocalProvider(LocalMessageSurfaceVisible provides true) {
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
                        Column(modifier = Modifier.fillMaxWidth().verticalScroll(scrollState)) {
                            fold.box.forEach { block ->
                                key(block.foldKey()) { FoldBoxItem(block, dialogConfig) }
                            }
                        }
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
                .clickable { expanded = !expanded }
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
            Box(modifier = Modifier.padding(start = ChatPartsDimens.iconSlotWidth)) {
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
