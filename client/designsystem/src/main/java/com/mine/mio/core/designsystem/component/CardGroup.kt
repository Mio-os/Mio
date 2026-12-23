package com.mine.mio.core.designsystem.component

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
import androidx.compose.ui.unit.Dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 分组气泡公共 API 面：DSL 标注 + CardGroupScope + CardGroup 容器；
// 实现件在 CardGroupEntries.kt（同包 internal，拆文件只为过 300 行文件闸）

@DslMarker
private annotation class CardGroupDsl

@CardGroupDsl
interface CardGroupScope {
    // 普通条目行；onClick/onLongClick 皆空则整行不可点
    fun item(
        onClick: (() -> Unit)? = null,
        onLongClick: (() -> Unit)? = null,
        modifier: Modifier = Modifier,
        supportingContent: (@Composable () -> Unit)? = null,
        leadingContent: (@Composable () -> Unit)? = null,
        trailingContent: (@Composable () -> Unit)? = null,
        headlineContent: @Composable () -> Unit,
    )

    // 同一个气泡内的「子标题」：视觉分隔一组 item，仍共享同一气泡背景
    fun header(content: @Composable () -> Unit)

    // 可展开条目：点击整行切换展开，可与普通 item 混排融合成一个气泡；expanded 由调用方持有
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

// 分组气泡：同一分组的多条 item 融合成一个圆角大气泡（首尾圆角、中间分隔）。
// title = 分组小标题；titleAction = 标题行右侧动作；header 可再细分；expandableItem 就地展开
@Composable
fun CardGroup(
    modifier: Modifier = Modifier,
    title: (@Composable () -> Unit)? = null,
    titleAction: (@Composable () -> Unit)? = null,
    outerCorner: Dp = LocalMioStyleKit.current.shapes.groupOuterCorner,
    content: CardGroupScope.() -> Unit,
) {
    val shapes = LocalMioStyleKit.current.shapes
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
        when (shapes.groupCardVariant) {
            GroupCardVariant.Split -> {
                scope.entries.forEachIndexed { index, entry ->
                    // 子标题视作「分区边界」：紧邻它的 item 恢复外圆角，视觉上切成独立小段
                    val prevIsHeader = index > 0 && scope.entries[index - 1] is CardGroupEntry.Header
                    val nextIsHeader = index < scope.entries.lastIndex && scope.entries[index + 1] is CardGroupEntry.Header
                    val isFirst = index == 0 || prevIsHeader
                    val isLast = index == scope.entries.lastIndex || nextIsHeader

                    when (entry) {
                        is CardGroupEntry.Header -> CardGroupHeader(content = entry.content, isFirst = isFirst, isLast = isLast, outerCorner = outerCorner)
                        is CardGroupEntry.Row -> CardGroupListItem(item = entry.item, isFirst = isFirst, isLast = isLast, outerCorner = outerCorner)
                        is CardGroupEntry.Expandable -> CardGroupExpandableListItem(item = entry.item, isFirst = isFirst, isLast = isLast, outerCorner = outerCorner)
                    }
                    if (index != scope.entries.lastIndex && entry !is CardGroupEntry.Header) {
                        Spacer(modifier = Modifier.height(shapes.groupItemSpacing))
                    }
                }
            }
            GroupCardVariant.SingleEtched, GroupCardVariant.SingleHairlineInset -> {
                UnifiedShellCardGroupBody(
                    entries = scope.entries,
                    variant = shapes.groupCardVariant,
                    outerCorner = outerCorner,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CardGroupPreview() {
    MioTheme {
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
