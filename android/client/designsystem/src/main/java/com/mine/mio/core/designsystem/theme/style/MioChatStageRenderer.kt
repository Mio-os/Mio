package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeState

/**
 * 聊天主舞台渲染插槽（纯抽象接口，零默认方法体，规避 Compose K2 `ComposableDefaultParamLowering` 栈溢出）。
 * 仅接受纯 Props 与 Slot Lambda，严禁任何业务 ViewModel / Store / Domain 反向依赖。
 * 每个 [StylePack] 必须完整自供 5 槽渲染实现。
 */
@Immutable
interface MioChatStageRenderer {
    /** 顶栏内容区占位高度（不含状态栏 `topInsetHeight`），供聊天列表计算首项顶部留白。 */
    val topBarHeight: Dp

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
 * 由 `ComposerBar` 下发给支持离屏合成层的 `ComposerChrome` 背景层（`mio_chat_composer_surface`）的后处理修饰器
 * （如居中装饰胶囊 `BlendMode.Clear` 挖格线与上下文环）；将背景离屏模糊/挖孔层与前景输入/旋转胶囊层彻底分离，
 * 避免每帧动画击穿整宽 `Offscreen` FBO 与 `hazeBlur`。
 *
 * 消费方挂载此修饰器前必须同时满足两项硬前置条件：
 * 1. 挂载节点必须先开启 `graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }`，
 *    否则 `BlendMode.Clear` 挖孔会击穿窗口底色；
 * 2. 该背景节点必须与 `bottomRowSlot()` 底沿平齐且水平对称，以保证挖孔与上下文环和居中前景胶囊几何重合。
 * 未满足条件的自定义硬框/极简壳直接不读取本 CompositionLocal 即可安全跳过挖孔。
 */
val LocalComposerSurfaceOverlay = compositionLocalOf<Modifier> { Modifier }
