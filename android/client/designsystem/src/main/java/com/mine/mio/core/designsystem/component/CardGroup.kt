package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 分组气泡公共 API 面：DSL 标注 + CardGroupScope + CardGroup 容器；
// 视觉容器与分隔策略完全委托 LocalMioStyleKit.current.controlRenderer.CardGroup。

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

// 分组气泡：同一分组的多条 item 按当前风格包 controlRenderer.CardGroup 渲染（分离拼合 / 整壳蚀刻 / 整壳发丝 / 自定义）。
@Composable
fun CardGroup(
    modifier: Modifier = Modifier,
    title: (@Composable () -> Unit)? = null,
    titleAction: (@Composable () -> Unit)? = null,
    outerCorner: Dp? = null,
    content: CardGroupScope.() -> Unit,
) {
    LocalMioStyleKit.current.controlRenderer.CardGroup(
        modifier = modifier,
        title = title,
        titleAction = titleAction,
        outerCorner = outerCorner,
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun CardGroupPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(MaterialTheme.mioSpacing.l)) {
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
                        modifier = Modifier.padding(MaterialTheme.mioSpacing.m),
                    )
                }
            }
        }
    }
}
