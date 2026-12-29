package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TabRowDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.mioBorders
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors

/**
 * 全站标准横向可滚动页签条薄封装：
 * 消费 `MaterialTheme.styleColors.colorScheme`、`LocalMioStyleKit` 形状/边框令牌与 `MioDivider` 主题发丝线。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioScrollableTabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    containerColor: Color = Color.Transparent,
    contentColor: Color = MaterialTheme.styleColors.colorScheme.primary,
    edgePadding: Dp = 0.dp,
    indicator: @Composable TabIndicatorScope.() -> Unit = {
        val indicatorCorner = LocalMioStyleKit.current.tokens.shapes.xsCorner
        TabRowDefaults.PrimaryIndicator(
            modifier = Modifier.tabIndicatorOffset(selectedTabIndex, matchContentSize = true),
            width = Dp.Unspecified,
            height = MaterialTheme.mioBorders.strong,
            color = contentColor,
            shape = MaterialTheme.mioShapes.shapeFor(
                topStart = indicatorCorner,
                topEnd = indicatorCorner,
                bottomEnd = 0.dp,
                bottomStart = 0.dp,
            ),
        )
    },
    divider: @Composable () -> Unit = {
        MioDivider(
            thickness = MaterialTheme.mioBorders.hairline,
            color = LocalSurfaceEngine.current.dividerColor(),
        )
    },
    tabs: @Composable () -> Unit,
) {
    PrimaryScrollableTabRow(
        selectedTabIndex = selectedTabIndex,
        modifier = modifier,
        scrollState = scrollState,
        containerColor = containerColor,
        contentColor = contentColor,
        edgePadding = edgePadding,
        indicator = indicator,
        divider = divider,
        tabs = tabs,
    )
}

/**
 * 全站标准页签项薄封装：消费 `MaterialTheme.mioShapes` 顶角曲率与 `MaterialTheme.styleColors.colorScheme` 选态色彩。
 */
@Composable
fun MioTab(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    text: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    selectedContentColor: Color = MaterialTheme.styleColors.colorScheme.primary,
    unselectedContentColor: Color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
    interactionSource: MutableInteractionSource? = null,
) {
    val tabCorner = MaterialTheme.mioShapes.mediumCorner
    val resolvedShape = shape ?: MaterialTheme.mioShapes.shapeFor(
        topStart = tabCorner,
        topEnd = tabCorner,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )
    Tab(
        selected = selected,
        onClick = onClick,
        modifier = modifier.clip(resolvedShape),
        enabled = enabled,
        text = text,
        icon = icon,
        selectedContentColor = selectedContentColor,
        unselectedContentColor = unselectedContentColor,
        interactionSource = interactionSource,
    )
}
