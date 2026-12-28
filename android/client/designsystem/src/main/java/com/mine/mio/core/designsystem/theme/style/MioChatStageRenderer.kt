package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeState

/**
 * 聊天主舞台渲染插槽（纯抽象接口，零默认方法体，规避 Compose K2 `ComposableDefaultParamLowering` 栈溢出）。
 * 仅接受纯 Props 与 Slot Lambda，严禁任何业务 ViewModel / Store / Domain 反向依赖。
 *
 * 自定义 [StylePack] 请继承 [DelegatingChatStageRenderer] 覆写关心的单槽，其余槽自动转发至 [StandardChatStageRenderer]。
 */
@Immutable
interface MioChatStageRenderer {
    /** 顶栏内容区占位高度（不含状态栏 `topInsetHeight`），供聊天列表计算首项顶部留白。 */
    val topBarHeight: Dp

    /** 风格包暂挂标准消息气泡（`suspendMessageBubble = true`）时，是否仍保留聊天内代码块/折叠卡/表格/图片框/摘要卡等已编译表面。 */
    val preserveInnerContentSurfacesWhenBubbleSuspended: Boolean

    @Composable
    fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier = Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit = {},
        trailingSlot: @Composable RowScope.() -> Unit,
    )

    @Composable
    fun MessageFrame(
        isUser: Boolean,
        openTop: Boolean,
        openBottom: Boolean,
        isSliced: Boolean,
        surfaceVisible: Boolean,
        hazeState: HazeState?,
        shape: Shape,
        modifier: Modifier = Modifier,
        content: @Composable () -> Unit,
    )

    @Composable
    fun ComposerChrome(
        hazeState: HazeState?,
        hasFocusedInput: Boolean,
        imeProgress: Float,
        modifier: Modifier = Modifier,
        attachmentsSlot: @Composable () -> Unit,
        inputSlot: @Composable () -> Unit,
        bottomRowSlot: @Composable () -> Unit,
    )

    @Composable
    fun DrawerChrome(
        modifier: Modifier = Modifier,
        roundedEnd: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun TurnProcessPill(
        label: String,
        running: Boolean,
        expanded: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        failed: Boolean = false,
        hazeState: HazeState? = null,
        leadingIcon: ImageVector? = null,
    )
}

/**
 * 聊天主舞台插槽委派基类：纯成员转发给注入的 [delegate]（零 `super.` 递归），
 * 供自定义 [StylePack] 选择性覆写单个或多个主舞台插槽。
 */
@Immutable
open class DelegatingChatStageRenderer(
    private val delegate: MioChatStageRenderer = StandardChatStageRenderer,
) : MioChatStageRenderer {
    override val topBarHeight: Dp
        get() = delegate.topBarHeight

    override val preserveInnerContentSurfacesWhenBubbleSuspended: Boolean
        get() = delegate.preserveInnerContentSurfacesWhenBubbleSuspended

    @Composable
    override fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit,
        trailingSlot: @Composable RowScope.() -> Unit,
    ) = delegate.TopBar(
        topInsetHeight = topInsetHeight,
        hazeState = hazeState,
        modifier = modifier,
        leadingSlot = leadingSlot,
        titleSlot = titleSlot,
        trailingSlot = trailingSlot,
    )

    @Composable
    override fun MessageFrame(
        isUser: Boolean,
        openTop: Boolean,
        openBottom: Boolean,
        isSliced: Boolean,
        surfaceVisible: Boolean,
        hazeState: HazeState?,
        shape: Shape,
        modifier: Modifier,
        content: @Composable () -> Unit,
    ) = delegate.MessageFrame(
        isUser = isUser,
        openTop = openTop,
        openBottom = openBottom,
        isSliced = isSliced,
        surfaceVisible = surfaceVisible,
        hazeState = hazeState,
        shape = shape,
        modifier = modifier,
        content = content,
    )

    @Composable
    override fun ComposerChrome(
        hazeState: HazeState?,
        hasFocusedInput: Boolean,
        imeProgress: Float,
        modifier: Modifier,
        attachmentsSlot: @Composable () -> Unit,
        inputSlot: @Composable () -> Unit,
        bottomRowSlot: @Composable () -> Unit,
    ) = delegate.ComposerChrome(
        hazeState = hazeState,
        hasFocusedInput = hasFocusedInput,
        imeProgress = imeProgress,
        modifier = modifier,
        attachmentsSlot = attachmentsSlot,
        inputSlot = inputSlot,
        bottomRowSlot = bottomRowSlot,
    )

    @Composable
    override fun DrawerChrome(
        modifier: Modifier,
        roundedEnd: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) = delegate.DrawerChrome(
        modifier = modifier,
        roundedEnd = roundedEnd,
        content = content,
    )

    @Composable
    override fun TurnProcessPill(
        label: String,
        running: Boolean,
        expanded: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        failed: Boolean,
        hazeState: HazeState?,
        leadingIcon: ImageVector?,
    ) = delegate.TurnProcessPill(
        label = label,
        running = running,
        expanded = expanded,
        onClick = onClick,
        modifier = modifier,
        failed = failed,
        hazeState = hazeState,
        leadingIcon = leadingIcon,
    )
}

/**
 * 标记当前 `ComposerChrome` 是否启用离屏层以支持底部居中装饰胶囊的 `BlendMode.Clear` 挖孔与上下文环绘制；
 * 仅默认浮动气泡壳提供 `true`，自定义硬框/极简壳自动关闭挖孔，防止无离屏层时击穿窗口底色。
 */
val LocalComposerSupportsPillCutout = staticCompositionLocalOf { false }

/**
 * 由 `ComposerBar` 下发给支持离屏合成层的 `ComposerChrome` 背景层（`mio_chat_composer_surface`）的后处理修饰器
 * （如居中装饰胶囊 `BlendMode.Clear` 挖格线与上下文环）；将背景离屏模糊/挖孔层与前景输入/旋转胶囊层彻底分离，
 * 避免每帧动画击穿整宽 `Offscreen` FBO 与 `hazeBlur`。
 */
val LocalComposerSurfaceOverlay = compositionLocalOf<Modifier> { Modifier }
