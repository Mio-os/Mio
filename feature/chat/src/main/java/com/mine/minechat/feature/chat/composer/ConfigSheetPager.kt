package com.mine.minechat.feature.chat.composer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 横向换页时长（整页替换：新页自右进、旧页向左出）。 */
private const val PageSlideMillis = 260

/**
 * 配置弹窗的页枚举：**声明顺序即层级**（`Main` 是母页；`MemoryEdit` 是唯一第三级——记忆页点文件左滑进）。
 * 与 rikkahub 的 `FilesPickerPage` 同构——顺序决定滑动方向，新增详情页只往后追加。
 */
internal enum class ConfigSheetPage { Main, Params, Tools, Subagents, Inject, Flow, Memory, MemoryEdit }

/** 页返回目标：第二级一律回主格栅；`MemoryEdit`（第三级）回记忆页。 */
internal val ConfigSheetPage.parent: ConfigSheetPage
    get() = if (this == ConfigSheetPage.MemoryEdit) ConfigSheetPage.Memory else ConfigSheetPage.Main

/**
 * 配置弹窗页宿主：**主格栅 ⇄ 详情页**的「主推左、详情右进」整页替换滑动（手机宽度不做并排双栏）；
 * 记忆编辑页（[ConfigSheetPage.MemoryEdit]）是唯一第三级——记忆页点文件**继续向左**滑入（用户令：
 * 禁止路由，编辑留在弹窗内），返回键/返回头回记忆页。
 *
 * 高度由内容自己决定、由 `AnimatedContent` 的默认 `SizeTransform` **动画**过渡（§3.9：高度变化必须过动画）：
 * 主格栅 = 内容自然高（与改造前逐像素一致，无空白），详情页 = 内容自然高只封顶 80%（[SheetDetailPage]）。
 * 弹窗高度是内容驱动测量 ⇒ 换页时弹窗跟着动画长高/缩回，不出现一帧硬跳。
 *
 * ⚠ 这里**不做**「实测主格栅高度再固定约束」那套：实测值来自弹窗尚未展开时的受限测量，
 * 一旦把它当固定高度回灌，弹窗会被自己锁在一个小高度上（首版实机即卡在 peek 高）。
 */
@Composable
internal fun ConfigSheetPager(
    page: ConfigSheetPage,
    onPageChange: (ConfigSheetPage) -> Unit,
    main: @Composable () -> Unit,
    params: @Composable () -> Unit,
    tools: @Composable () -> Unit,
    subagents: @Composable () -> Unit,
    inject: @Composable () -> Unit,
    /** 执行模式详情页（#65 M0：自由/流程 + 流程图软引用）。 */
    flow: @Composable () -> Unit = {},
    memory: @Composable () -> Unit,
    /** 记忆文件编辑页（第三级；app 薄壳注入：编辑内容住 feature:memory，禁止 feature 互依赖）。 */
    memoryEdit: @Composable () -> Unit = {},
) {
    BackHandler(enabled = page != ConfigSheetPage.Main) { onPageChange(page.parent) }

    AnimatedContent(
        targetState = page,
        transitionSpec = {
            // 进入下一级 = 新页从右进、旧页向左出；返回 = 完全镜像（枚举序即层级）
            if (targetState.ordinal > initialState.ordinal) {
                slideInHorizontally(tween(PageSlideMillis)) { it } + fadeIn() togetherWith
                    slideOutHorizontally(tween(PageSlideMillis)) { -it } + fadeOut()
            } else {
                slideInHorizontally(tween(PageSlideMillis)) { -it } + fadeIn() togetherWith
                    slideOutHorizontally(tween(PageSlideMillis)) { it } + fadeOut()
            }
        },
        modifier = Modifier.fillMaxWidth(),
        label = "configSheetPage",
    ) { current ->
        when (current) {
            ConfigSheetPage.Main -> main()
            ConfigSheetPage.Params -> params()
            ConfigSheetPage.Tools -> tools()
            ConfigSheetPage.Subagents -> subagents()
            ConfigSheetPage.Inject -> inject()
            ConfigSheetPage.Flow -> flow()
            ConfigSheetPage.Memory -> memory()
            ConfigSheetPage.MemoryEdit -> memoryEdit()
        }
    }
}
