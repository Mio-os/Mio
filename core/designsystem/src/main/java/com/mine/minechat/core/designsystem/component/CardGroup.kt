package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 公共 API 面（2026-09-26 ④ 拆包第一件）：DSL 标注 + [CardGroupScope] + [CardGroup] 容器。
 * 实现件（条目模型 / ScopeImpl / 三种条目渲染器）在 [CardGroupEntries.kt]（同包 internal），
 * 拆文件只为过「单 .kt 有效 300 行」文件闸——**组件没拆、公共 API 零变化、调用点零改动**。
 */

@DslMarker
private annotation class CardGroupDsl

@CardGroupDsl
interface CardGroupScope {
    /** 普通条目行；[onLongClick] 为可选长按动作（如长按移除，2026-09-18 背景图行首用），两者皆空则整行不可点。 */
    fun item(
        onClick: (() -> Unit)? = null,
        onLongClick: (() -> Unit)? = null,
        modifier: Modifier = Modifier,
        supportingContent: (@Composable () -> Unit)? = null,
        leadingContent: (@Composable () -> Unit)? = null,
        trailingContent: (@Composable () -> Unit)? = null,
        headlineContent: @Composable () -> Unit,
    )

    /** 同一个气泡内的「子标题」：把一组 item 与下一组 item 视觉分隔开，仍共享同一气泡背景。 */
    fun header(content: @Composable () -> Unit)

    /**
     * 可展开条目：点击整行切换展开；展开面板与本行共享同一气泡背景与首尾圆角逻辑，
     * 可与普通 [item] 混排成组（如「入口行 + 就地展开的更多字段」融合为一个气泡）。
     * [expanded] 状态由调用方持有，组件保持无状态。
     */
    fun expandableItem(
        expanded: Boolean,
        onExpandedChange: (Boolean) -> Unit,
        modifier: Modifier = Modifier,
        supportingContent: (@Composable () -> Unit)? = null,
        leadingContent: (@Composable () -> Unit)? = null,
        trailingContent: (@Composable () -> Unit)? = null,
        headlineContent: @Composable () -> Unit,
        expandedContent: @Composable () -> Unit,
    )
}

/**
 * 分组气泡：同一分组下的多条 item 融合成一个圆角大气泡（首尾圆角、中间分隔）。
 * 公共组件（ui/component），尺寸统一取 `Dimens.cardGroup*`。
 * [title] 是分组小标题（primary 色，如「通用设置」「服务配置」）；气泡内可用 [CardGroupScope.header] 再细分。
 * [titleAction] 是标题行右侧的动作（如「创建」按钮），与标题同色、同排右对齐。
 * [CardGroupScope.expandableItem] 是就地展开条目（头部行 + 同气泡展开面板），可与普通 item 混排融合成一个气泡。
 */
@Composable
fun CardGroup(
    modifier: Modifier = Modifier,
    title: (@Composable () -> Unit)? = null,
    titleAction: (@Composable () -> Unit)? = null,
    content: CardGroupScope.() -> Unit,
) {
    val scope = CardGroupScopeImpl()
    scope.content()

    Column(modifier = modifier) {
        if (title != null || titleAction != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                ProvideTextStyle(MaterialTheme.typography.titleSmall) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = Dimens.cardGroupTitleStart,
                                top = Dimens.cardGroupTitleVertical,
                                bottom = Dimens.cardGroupTitleVertical,
                            ),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            title?.invoke()
                        }
                        titleAction?.invoke()
                    }
                }
            }
        }
        scope.entries.forEachIndexed { index, entry ->
            // 子标题视作「分区边界」：紧邻它的 item 恢复外圆角，视觉上切成独立小段
            val prevIsHeader = index > 0 && scope.entries[index - 1] is CardGroupEntry.Header
            val nextIsHeader = index < scope.entries.lastIndex && scope.entries[index + 1] is CardGroupEntry.Header
            val isFirst = index == 0 || prevIsHeader
            val isLast = index == scope.entries.lastIndex || nextIsHeader

            when (entry) {
                is CardGroupEntry.Header -> CardGroupHeader(content = entry.content, isFirst = isFirst, isLast = isLast)
                is CardGroupEntry.Row -> CardGroupListItem(item = entry.item, isFirst = isFirst, isLast = isLast)
                is CardGroupEntry.Expandable -> CardGroupExpandableListItem(item = entry.item, isFirst = isFirst, isLast = isLast)
            }
            if (index != scope.entries.lastIndex && entry !is CardGroupEntry.Header) {
                Spacer(modifier = Modifier.height(Dimens.cardGroupItemSpacing))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CardGroupPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            CardGroup(title = { Text("通用设置") }) {
                item(
                    headlineContent = { Text("颜色模式") },
                    supportingContent = { Text("跟随系统") },
                )
                item(
                    onClick = {},
                    headlineContent = { Text("偏好设置") },
                    supportingContent = { Text("主题、配置等个性偏好") },
                )
            }
            CardGroup(title = { Text("视觉") }) {
                header { Text("主题") }
                item(headlineContent = { Text("动态颜色") })
                header { Text("容器") }
                item(headlineContent = { Text("容器宽度") })
                item(headlineContent = { Text("容器间距") })
            }
            var expandableOpen by remember { mutableStateOf(true) }
            CardGroup(title = { Text("可展开") }) {
                item(headlineContent = { Text("普通条目") })
                expandableItem(
                    expanded = expandableOpen,
                    onExpandedChange = { expandableOpen = it },
                    headlineContent = { Text("更多角色字段") },
                    supportingContent = { Text("点击展开/收起") },
                ) {
                    Text(
                        text = "展开面板与头部行共享同一气泡背景与首尾圆角",
                        modifier = Modifier.padding(Dimens.spacingM),
                    )
                }
            }
        }
    }
}
