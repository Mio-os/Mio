package com.mine.minechat.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.message.parts.TextPart
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface

// 助手气泡垂直内边距 10dp：收窄流式首 chunk 首帧预算；水平保持 spacingM 不动。
private val AssistantBubbleVerticalPadding = 10.dp

// 助手 / 用户正文气泡容器：共用「气泡色 + 毛玻璃 + 关闭气泡时透明」骨架，仅配色与圆角不同。
// 高度动画必须住在圆角 Surface 内侧的 Column 上，不得上提——否则圆角底边被裁出直角切口。

// 助手正文容器：surfaceContainerHigh 圆角气泡；气泡关闭时透明；宽度随内容收窄，顶层不挂 fillMaxWidth。
@Composable
internal fun AssistantBodyBubble(
    content: String,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
) {
    val haze = config.hazeState
    // 气泡关闭 = 无 tint：玻璃态无色玻璃，质感态完全隐身（untinted 编码既有语义）
    val packed = LocalSurfaceEngine.current.surface(SurfaceSlot.AssistantBubble, haze)
    // 与其它消息内表面同一条门（LocalMessageSurfaceVisible），收口一致
    val style = packed.respectMessageSurface()
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
        color = Color.Transparent,
        // 显式 contentColor：透明壳时 contentColorFor 推导不出 onSurface，正文会变黑
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.surface(style, shape, haze),
    ) {
        // 圆角 Surface 内侧的增长平滑：气泡按动画中的高度测量，圆角贴近底边。
        // 换版本 = 整串替换 ⇒ key 换代 ⇒ 全新 animateContentSize 首测即终值，双向一帧到位；
        // 流式追加、卡片首现 = 同键存续 ⇒ 增量走动画。
        val lastContent = remember { mutableStateOf<String?>(null) }
        val prev = lastContent.value
        val swapped = prev != null && prev != content &&
            !content.startsWith(prev) && !prev.startsWith(content)
        // 取证网（debug 结案后删）：每帧组合内容身份；必须整段包在闸内，避免重组期拼接开销。
        if (ProbeGate.ON) {
            MineLog.w(
                "RichRepro",
                "气泡组合: len=${content.length} h=${(content.hashCode().toLong() and 0xffffffffL).toString(16).take(8)} 前len=${prev?.length ?: -1} 键换=$swapped",
            )
        }
        SideEffect { lastContent.value = content }
        if (swapped && ProbeGate.ON) MineLog.w("RichRepro", "键换代: len=${content.length}")
        // 版本切换 = 结构突变类：换代即拆子树直给终态（瞬时档，底边钉在锚线不动）；
        // 流式追加 / 首现仍同键存续走动画。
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
                )
            }
        }
    }
}

// 用户消息正文容器（primaryContainer 气泡样式）；气泡关闭时透明。
@Composable
internal fun UserBodyBubble(content: String, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    val haze = config.hazeState
    val packed = LocalSurfaceEngine.current.surface(SurfaceSlot.UserBubble, haze)
    val style = packed.respectMessageSurface()
    val shape = MaterialTheme.shapes.large
    Surface(
        shape = shape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
        color = Color.Transparent,
        // 显式 contentColor：透明壳时 contentColorFor 推导不出 onPrimaryContainer，正文会变黑
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.surface(style, shape, haze),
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
