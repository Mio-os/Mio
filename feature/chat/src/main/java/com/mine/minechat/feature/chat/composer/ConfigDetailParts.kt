package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import com.mine.minechat.core.designsystem.component.SheetDetailPage
import com.mine.minechat.core.designsystem.component.SheetDetailSection

/** 详情页高度上限比例（语义见 [SheetDetailPage]：只封顶不填满）。 */
internal val configDetailHeightFraction = 0.9f

/**
 * 配置弹窗详情页公共壳（思考 / 参数 / 工具 / 子代理 / 注入共用）：
 * **实现已上提 designsystem** [SheetDetailPage]（2026-10-26：会话记忆 sheet 页也要用，两次法则）；
 * 本件只留 `internal` 别名，聊天侧调用点零改动。
 */
@Composable
internal fun ConfigDetailPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    SheetDetailPage(title = title, onBack = onBack, bottomBar = bottomBar, content = content)
}

/**
 * 详情页分区：小标题（primary titleSmall，右可带动作）+ surfaceBright 圆角卡。
 * 实现已上提 designsystem [SheetDetailSection]（同上）；本件为 `internal` 别名。
 */
@Composable
internal fun ConfigDetailSection(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    SheetDetailSection(title = title, actionLabel = actionLabel, onAction = onAction, content = content)
}