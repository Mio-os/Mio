package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.mioControls
import kotlinx.coroutines.delay

// 自动化测试定位标签（供 Compose 逐帧防闪测试区分「骨架加载中」与「真为空」）
const val LOADABLE_SKELETON_TAG = "loadable_skeleton"

// 快加载静默窗（ms）：本地磁盘 / Room 查询多在 5~30ms 内完成，静默窗内不亮骨架与转圈，杜绝快加载 1~2 帧闪烁；
// 超过该阈值（如云端节点/弱网）再显加载占位。
const val DEFAULT_LOADING_GRACE_MILLIS = 150L

/**
 * 延迟加载门控（全仓唯一快加载防闪原语）：
 * - [loading] 为 false 时当帧立即归 false；
 * - [loading] 为 true 时静默等待 [delayMillis]，超时未完才返回 true。
 */
@Composable
fun rememberDelayedLoading(
    loading: Boolean,
    delayMillis: Long = DEFAULT_LOADING_GRACE_MILLIS,
): Boolean {
    var visible by remember { mutableStateOf(loading && delayMillis <= 0L) }
    LaunchedEffect(loading, delayMillis) {
        if (!loading) {
            visible = false
        } else if (delayMillis <= 0L) {
            visible = true
        } else {
            visible = false
            delay(delayMillis)
            visible = true
        }
    }
    return loading && visible
}

/**
 * 标准居中加载指示器（带 [LOADABLE_SKELETON_TAG] 供测试定位）。
 */
@Composable
fun CenteredLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = MaterialTheme.mioControls.heightSm,
    strokeWidth: Dp = MaterialTheme.mioBorders.strong + MaterialTheme.mioBorders.hairline,
) {
    Box(
        modifier = modifier.testTag(LOADABLE_SKELETON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        MioLoadingIndicator(
            size = size,
            strokeWidth = strokeWidth,
        )
    }
}

/**
 * 非列表型内容统一加载壳（B 类纯业务状态机，SWR 保旧 + 静默窗防闪）：
 * - [loaded] == false：静默窗内保持空白占位，超过 [graceMillis] 再显 [placeholder]；
 * - [loaded] == true：持续渲染 [content]。
 */
@Composable
fun LoadableContent(
    loaded: Boolean,
    modifier: Modifier = Modifier,
    graceMillis: Long = DEFAULT_LOADING_GRACE_MILLIS,
    placeholder: @Composable () -> Unit = { CenteredLoadingIndicator(Modifier.fillMaxSize()) },
    content: @Composable () -> Unit,
) {
    val showPlaceholder = rememberDelayedLoading(!loaded, graceMillis)
    if (!loaded) {
        if (showPlaceholder) placeholder() else Box(modifier)
    } else {
        content()
    }
}

/**
 * 列表三态统一收口组件（B 类纯业务状态机，骨架渲染委托 A 类 `EntityCardSkeletonList`）：
 * - loaded == false → 静默窗内空白占位，超过 [graceMillis] 显骨架；
 * - loaded == true && isEmpty → 标准空态 EmptyStateHint；
 * - loaded == true && !isEmpty → 正常列表内容。
 */
@Composable
fun LoadableListContent(
    loaded: Boolean,
    isEmpty: Boolean,
    emptyText: String,
    modifier: Modifier = Modifier,
    graceMillis: Long = DEFAULT_LOADING_GRACE_MILLIS,
    skeleton: @Composable () -> Unit = { EntityCardSkeletonList() },
    emptyContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val showSkeleton = rememberDelayedLoading(!loaded, graceMillis)
    when {
        !loaded -> if (showSkeleton) skeleton() else Box(modifier)
        isEmpty -> emptyContent?.invoke() ?: EmptyStateHint(text = emptyText, modifier = modifier.fillMaxSize())
        else -> content()
    }
}
