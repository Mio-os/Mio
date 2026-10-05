package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.mine.minechat.core.designsystem.theme.Dimens

/**
 * CardGroup 的实现件（2026-09-26 ④ 拆包第一件，文件闸「单 .kt 有效 300 行」）：
 * 条目模型 + DSL 收集器 + 三种条目渲染器，原样自 CardGroup.kt 平移——**公共 API
 * （[CardGroup] / [CardGroupScope]）留在原文件、调用点零改动**，本文件不含任何公共面。
 *
 * ⚠ `internal`（原 `private`）：Kotlin 顶层 private 是**文件作用域**，跨文件即失效，
 * 只能放宽到 internal；仍不出 designsystem 模块，对 feature 层不可见，公开面零变化。
 */

internal data class CardGroupItem(
    val onClick: (() -> Unit)?,
    val onLongClick: (() -> Unit)?,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
)

/** 可展开条目：[expanded]/[onExpandedChange] 由调用方持有（组件无状态），[expandedContent] 是展开面板。 */
internal data class CardGroupExpandableItem(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val modifier: Modifier,
    val headlineContent: @Composable () -> Unit,
    val supportingContent: (@Composable () -> Unit)?,
    val leadingContent: (@Composable () -> Unit)?,
    val trailingContent: (@Composable () -> Unit)?,
    val expandedContent: @Composable () -> Unit,
)

/**
 * 气泡内的一条内容：要么是普通 item，要么是「子标题」（视觉分区，不另起气泡），
 * 要么是「可展开条目」（头部行 + 同气泡展开面板）。
 */
internal sealed interface CardGroupEntry {
    data class Row(val item: CardGroupItem) : CardGroupEntry
    data class Header(val content: @Composable () -> Unit) : CardGroupEntry
    data class Expandable(val item: CardGroupExpandableItem) : CardGroupEntry
}

internal class CardGroupScopeImpl : CardGroupScope {
    val entries = mutableListOf<CardGroupEntry>()

    override fun item(
        onClick: (() -> Unit)?,
        onLongClick: (() -> Unit)?,
        modifier: Modifier,
        supportingContent: (@Composable () -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?,
        headlineContent: @Composable () -> Unit,
    ) {
        entries.add(
            CardGroupEntry.Row(
                CardGroupItem(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    modifier = modifier,
                    headlineContent = headlineContent,
                    supportingContent = supportingContent,
                    leadingContent = leadingContent,
                    trailingContent = trailingContent,
                )
            )
        )
    }

    override fun header(content: @Composable () -> Unit) {
        entries.add(CardGroupEntry.Header(content))
    }

    override fun expandableItem(
        expanded: Boolean,
        onExpandedChange: (Boolean) -> Unit,
        modifier: Modifier,
        supportingContent: (@Composable () -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        trailingContent: (@Composable () -> Unit)?,
        headlineContent: @Composable () -> Unit,
        expandedContent: @Composable () -> Unit,
    ) {
        entries.add(
            CardGroupEntry.Expandable(
                CardGroupExpandableItem(
                    expanded = expanded,
                    onExpandedChange = onExpandedChange,
                    modifier = modifier,
                    headlineContent = headlineContent,
                    supportingContent = supportingContent,
                    leadingContent = leadingContent,
                    trailingContent = trailingContent,
                    expandedContent = expandedContent,
                )
            )
        )
    }
}

@Composable
internal fun CardGroupListItem(
    item: CardGroupItem,
    isFirst: Boolean,
    isLast: Boolean,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    // 首条/末条（或跨子标题的边界）用外圆角、中间 item 用近直角内圆角；按下时整条浮起为全圆角
    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
        label = "CardGroupTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
        label = "CardGroupBottomCorner",
    )

    ListItem(
        supportingContent = item.supportingContent,
        leadingContent = item.leadingContent,
        trailingContent = item.trailingContent,
        modifier = item.modifier
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = topCorner,
                    topEnd = topCorner,
                    bottomStart = bottomCorner,
                    bottomEnd = bottomCorner,
                )
            )
            .then(
                // 点击/长按任一非空即可点：combinedClickable 统一承载（涟漪按压效果与旧 clickable 一致）
                if (item.onClick != null || item.onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        onClick = { item.onClick?.invoke() },
                        onLongClick = item.onLongClick,
                    )
                } else Modifier
            ),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
    ) {
        item.headlineContent()
    }
}

/**
 * 可展开条目：头部行视觉与普通 item 一致（surfaceBright + ListItem）；整段（头部 + 展开面板）
 * 共用一个 clip 轮廓——首/尾外圆角、中间内圆角、按下整段浮起全圆角，展开面板与头部无缝同气泡。
 */
@Composable
internal fun CardGroupExpandableListItem(
    item: CardGroupExpandableItem,
    isFirst: Boolean,
    isLast: Boolean,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val topCorner by animateDpAsState(
        targetValue = if (isPressed || isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
        label = "CardGroupExpandableTopCorner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (isPressed || isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
        label = "CardGroupExpandableBottomCorner",
    )

    Column(
        modifier = item.modifier
            .fillMaxWidth()
            .clip(
                RoundedCornerShape(
                    topStart = topCorner,
                    topEnd = topCorner,
                    bottomStart = bottomCorner,
                    bottomEnd = bottomCorner,
                )
            ),
    ) {
        ListItem(
            supportingContent = item.supportingContent,
            leadingContent = item.leadingContent,
            trailingContent = item.trailingContent,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = { item.onExpandedChange(!item.expanded) },
                ),
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        ) {
            item.headlineContent()
        }
        AnimatedVisibility(visible = item.expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceBright),
            ) {
                item.expandedContent()
            }
        }
    }
}

/** 气泡内子标题：同背景、次级颜色小标签，上下留白以分区；跨分组处恢复外圆角。 */
@Composable
internal fun CardGroupHeader(
    content: @Composable () -> Unit,
    isFirst: Boolean,
    isLast: Boolean,
) {
    val topCorner = if (isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner
    val bottomCorner = if (isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner

    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(
                        RoundedCornerShape(
                            topStart = topCorner,
                            topEnd = topCorner,
                            bottomStart = bottomCorner,
                            bottomEnd = bottomCorner,
                        )
                    )
                    .background(MaterialTheme.colorScheme.surfaceBright)
                    .padding(
                        start = Dimens.cardGroupHeaderStart,
                        top = Dimens.cardGroupHeaderTop,
                        bottom = Dimens.cardGroupHeaderBottom,
                    ),
            ) {
                content()
            }
        }
    }
}
