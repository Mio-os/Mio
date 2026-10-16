package com.mine.minechat.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.parts.TextPart
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur

// 聊天气泡毛玻璃模糊半径（原版样式，无 tint）；开启毛玻璃时气泡改透明，糊出的背景直接透出
private val BubbleBlurRadius = 16.dp
// 助手气泡垂直内边距 10dp（2026-10-14 B2，用户点头）：流式首 chunk 落地 = 一行 + 2×10dp（原 2×16dp），
// §3.9 首帧预算收窄；水平保持 spacingM 不动。用户侧气泡暂保持 16dp（观感裁定后再统一）。
private val AssistantBubbleVerticalPadding = 10.dp

/**
 * 助手 / 用户正文气泡容器（2026-10-13 拆自 `MessageBubble.kt`，触发＝该文件达单 .kt 硬门 300 行）。
 * 两容器共用「气泡色 + 毛玻璃 + 关闭气泡时透明」这套骨架，仅配色与圆角不同，故同居一处；
 * 分文件而非压注释：`MessageBubble.kt` 早已 296/300 无余量，属 ui-rules 硬门「超即必须拆文件」。
 *
 * ⚠ **高度动画必须住在各自圆角 `Surface` 的「内侧」**（即下面那个 `Column` 上），**不得**上提到
 * 气泡之外的父布局。理由（2026-10-13 用户逐帧目视 + 实测回退）：动画节点若在形状节点之上，`Surface`
 * 仍按**终值**测量、圆角底边落在仍在动画中的父高度之外被裁掉 ⇒ 屏上反复「直角切口 ↔ 圆角」；
 * 动画在内侧时 `Surface` 按**动画中的高度**测量，圆角始终贴着底边走（= rikkahub `ChainOfThought`
 * 的同构做法：`Card(shape=…) { Column(animateContentSize()) }`）。
 */

/** 助手正文容器：surfaceContainerHigh 圆角气泡；气泡关闭时透明（毛玻璃开则无色玻璃 + 边框，否则完全透明）。 */
@Composable
internal fun AssistantBodyBubble(
    content: String,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
) {
    val bubbleColor = MaterialTheme.colorScheme.surfaceContainerHigh
    // 气泡关闭时 tint=Transparent：毛玻璃仍糊但不再叠加气泡色
    val style = glassHazeStyle(
        tint = if (config.messageBubble) bubbleColor else Color.Transparent,
        blurRadius = BubbleBlurRadius,
    )
    val shape = RoundedCornerShape(16.dp)
    val haze = config.hazeState
    val useBlur = config.glassBlur && haze != null
    // TODO(debug) 复现诊断（结案后移除）：换版本期气泡高度逐帧轨迹（外层 Surface 按动画中高度测量 = 用户所见）
    var geoH by remember { mutableIntStateOf(-1) }
    Surface(
        shape = shape,
        color = if (useBlur || !config.messageBubble) Color.Transparent else bubbleColor,
        // 显式 contentColor：气泡透明时 contentColorFor(Transparent) 推导不出 onSurface，正文会变黑
        contentColor = MaterialTheme.colorScheme.onSurface,
        // 毛玻璃：先 clip 圆角再 hazeBlur——hazeBlur 画矩形不认 shape，必须先裁圆角
        modifier = modifier.fillMaxWidth()
            .onGloballyPositioned {
                if (it.size.height != geoH) {
                    geoH = it.size.height
                    MineLog.w("RichRepro", "气泡高: ${it.size.height}")
                }
            }
            .then(
                if (useBlur) Modifier
                    .clip(shape)
                    .hazeBlur(HazeInput.Sources(haze), style)
                    .border(1.dp, glassBorderColor(), shape)
                else Modifier
            ),
    ) {
        // 圆角 Surface 内侧的增长平滑：气泡按动画中的高度测量，圆角贴近底边（见文件头 ⚠）。
        // 治C 收尾（夜八 2026-10-15，帧序定罪 + 三轮自写节点教训）：换版本 = 整串替换 ⇒ key 换代 ⇒
        // 全新 animateContentSize ⇒ **首测即终值**（官方行为：初值不产生补间）⇒ 双向一帧到位 =
        // 用户按「瞬时档直给终态」判收（感知交付定调 ui-rules §3.9；左 766ms 蔓生 / 右空玻璃尾、
        // 两类各向异性伪影同根拔除）；流式追加、
        // 卡片首现 = 同键存续 ⇒ 增量走动画（§3.9 本意）。夜五~夜七自写节点废弃（在飞动画与直报
        // 互搏 = 真机「抖」定罪）。
        val lastContent = remember { mutableStateOf<String?>(null) }
        val prev = lastContent.value
        val swapped = prev != null && prev != content &&
            !content.startsWith(prev) && !prev.startsWith(content)
        // TODO(debug) 取证网（结案后删）：每帧组合内容身份（长度+哈希前 8 位）——钉死「原文→皮」
        // 双跳是否真实发生、发生几次；key 换代单独一行。
        MineLog.w(
            "RichRepro",
            "气泡组合: len=${content.length} h=${(content.hashCode().toLong() and 0xffffffffL).toString(16).take(8)} 前len=${prev?.length ?: -1} 键换=$swapped",
        )
        SideEffect { lastContent.value = content }
        if (swapped) MineLog.w("RichRepro", "键换代: len=${content.length}")
        // 夜十六（「→闪←不闪」定罪 + 夜十五复盘）：动画路线在变矮向产生**空气泡尾巴**——盒高是动画
        // 滞后值、内容顶锚 ⇒ 底边被拉在文本终点下方（用户原话「底部被拉伸往下，仿佛内容在下面再被
        // 顶上去」）；变高向被 Surface 裁剪看不见 ⇒ 方向不对称。版本切换 = 结构突变类，正解 = 瞬时档
        // 直给终态（感知交付定调 ui-rules §3.9）：换代即拆子树（夜十二 swapKey：盒高首测即终值——
        // 无尾、无补间、无中间态）
        // + 观察器①源放行结构变更（前置钉底电平由新高度自己那次测量消费）⇒ 底边钉在锚线**纹丝不动**，
        // 界限稳定即验收。流式追加 / 首现仍同键存续走动画（§3.9 原域）。
        val swapKey = remember { mutableStateOf<Any>(Unit) }
        if (swapped) swapKey.value = content
        key(swapKey.value) {
            Column(
                modifier = Modifier
                    .padding(horizontal = Dimens.spacingM, vertical = AssistantBubbleVerticalPadding)
                    .animateContentSize(),
            ) {
                TextPart(
                    content,
                    blur = config.glassBlur,
                    hazeState = config.hazeState,
                    markdownEnabled = config.markdownEnabled,
                    latexEnabled = config.latexEnabled,
                    htmlEnabled = config.htmlEnabled,
                    // TODO(debug) 取证（结案后删）：只认助手正文，④ 才等于「回答开始出现」
                    isAssistantBody = true,
                )
            }
        }
    }
}

/** 用户消息正文容器（沿用原 primaryContainer 气泡样式）；气泡关闭时透明（毛玻璃开则无色玻璃 + 边框，否则完全透明）。 */
@Composable
internal fun UserBodyBubble(content: String, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    val bubbleColor = MaterialTheme.colorScheme.primaryContainer
    val style = glassHazeStyle(
        tint = if (config.messageBubble) bubbleColor else Color.Transparent,
        blurRadius = BubbleBlurRadius,
    )
    val shape = MaterialTheme.shapes.large
    val haze = config.hazeState
    val useBlur = config.glassBlur && haze != null
    Surface(
        shape = shape,
        color = if (useBlur || !config.messageBubble) Color.Transparent else bubbleColor,
        // 显式 contentColor：气泡透明时 contentColorFor(Transparent) 推导不出 onPrimaryContainer，正文会变黑
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.then(
            if (useBlur) Modifier
                .clip(shape)
                .hazeBlur(HazeInput.Sources(haze), style)
                .border(1.dp, glassBorderColor(), shape)
            else Modifier
        ),
    ) {
        Column(modifier = Modifier.padding(Dimens.spacingM)) {
            TextPart(
                content,
                blur = config.glassBlur,
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
            )
        }
    }
}
