package com.mine.mio.feature.home.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.roundToInt
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EntityIconBackground
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.format.compactNumber
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.AssistantUsageSummary
import com.mine.mio.core.model.ModelUsageSummary
import com.mine.mio.feature.home.HomeBreakdownTab
import com.mine.mio.feature.home.R

private val breakdownCorner = 22.dp
private val breakdownPad = 16.dp
private val breakdownGap = 12.dp
private val breakdownRowGap = 10.dp
private val breakdownIconSize = 32.dp
private val breakdownModelIconContent = 20.dp
private val breakdownBarHeight = 5.dp
private val emptyBreakdownPadV = 24.dp
private const val DefaultVisibleLimit = 5

// 构成排行卡：卡内分段切换「按助手」与「按模型（wireId）」，默认展示 Top 5 并支持展开全部。
@Composable
internal fun HomeBreakdownCard(
    tab: HomeBreakdownTab,
    assistants: List<AssistantUsageSummary>,
    models: List<ModelUsageSummary>,
    onTabSelect: (HomeBreakdownTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(breakdownCorner)
    var expanded by remember(tab) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .padding(breakdownPad),
        verticalArrangement = Arrangement.spacedBy(breakdownGap),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.home_breakdown_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.textColors.primary,
            )
            MiniSwitchPill(
                firstLabel = stringResource(R.string.home_breakdown_assistant),
                secondLabel = stringResource(R.string.home_breakdown_model),
                secondSelected = tab == HomeBreakdownTab.Model,
                onFirstClick = { onTabSelect(HomeBreakdownTab.Assistant) },
                onSecondClick = { onTabSelect(HomeBreakdownTab.Model) },
            )
        }

        when (tab) {
            HomeBreakdownTab.Assistant -> AssistantBreakdownList(
                items = assistants,
                expanded = expanded,
                onToggleExpand = { expanded = !expanded },
            )
            HomeBreakdownTab.Model -> ModelBreakdownList(
                items = models,
                expanded = expanded,
                onToggleExpand = { expanded = !expanded },
            )
        }
    }
}

@Composable
private fun AssistantBreakdownList(
    items: List<AssistantUsageSummary>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    if (items.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.home_empty),
            modifier = Modifier.fillMaxWidth().padding(vertical = emptyBreakdownPadV),
        )
        return
    }
    val maxTokens = items.maxOf { it.totalTokens }.coerceAtLeast(1L)
    val sumTokens = items.sumOf { it.totalTokens }.coerceAtLeast(1L)
    val visible = if (expanded) items else items.take(DefaultVisibleLimit)
    Column(verticalArrangement = Arrangement.spacedBy(breakdownRowGap)) {
        visible.forEachIndexed { index, item ->
            val ratio = (item.totalTokens.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
            val pct = ((item.totalTokens * 100.0) / sumTokens).roundToInt().coerceIn(0, 100)
            BreakdownItemRow(
                leading = {
                    EntityIcon(
                        name = item.name.take(1).ifBlank { "?" },
                        image = item.avatar.ifBlank { null },
                        style = entityAvatarStyle(breakdownIconSize),
                    )
                },
                title = item.name,
                subtitle = stringResource(
                    R.string.home_breakdown_msg_req,
                    item.totalMessages.compactNumber(),
                    item.requestCount.compactNumber(),
                ),
                value = stringResource(R.string.home_breakdown_value_pct, item.totalTokens.compactNumber(), pct),
                ratio = ratio,
                isTop = index == 0,
            )
        }
        if (items.size > DefaultVisibleLimit) {
            ExpandToggleRow(expanded = expanded, totalCount = items.size, onClick = onToggleExpand)
        }
    }
}

@Composable
private fun ModelBreakdownList(
    items: List<ModelUsageSummary>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    if (items.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.home_empty),
            modifier = Modifier.fillMaxWidth().padding(vertical = emptyBreakdownPadV),
        )
        return
    }
    val maxTokens = items.maxOf { it.totalTokens }.coerceAtLeast(1L)
    val sumTokens = items.sumOf { it.totalTokens }.coerceAtLeast(1L)
    val visible = if (expanded) items else items.take(DefaultVisibleLimit)
    val iconStyle = EntityIconStyle(
        size = breakdownIconSize,
        contentSize = breakdownModelIconContent,
        shape = LocalMioStyleKit.current.tokens.shapes.avatar,
        background = EntityIconBackground.SurfaceBright,
    )
    Column(verticalArrangement = Arrangement.spacedBy(breakdownRowGap)) {
        visible.forEachIndexed { index, item ->
            val ratio = (item.totalTokens.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
            val pct = ((item.totalTokens * 100.0) / sumTokens).roundToInt().coerceIn(0, 100)
            val reqMeta = stringResource(R.string.home_breakdown_req_only, item.requestCount.compactNumber())
            val subtitle = if (item.displayName.isNotBlank() && item.displayName != item.modelWireId) {
                "${item.displayName} · $reqMeta"
            } else {
                reqMeta
            }
            BreakdownItemRow(
                leading = {
                    EntityIcon(
                        name = item.modelWireId.ifBlank { item.providerType },
                        type = BrandIconType.Model,
                        style = iconStyle,
                    )
                },
                // 严格以请求用模型 ID（wireId）为主标题
                title = item.modelWireId,
                subtitle = subtitle,
                value = stringResource(R.string.home_breakdown_value_pct, item.totalTokens.compactNumber(), pct),
                ratio = ratio,
                isTop = index == 0,
            )
        }
        if (items.size > DefaultVisibleLimit) {
            ExpandToggleRow(expanded = expanded, totalCount = items.size, onClick = onToggleExpand)
        }
    }
}

@Composable
private fun BreakdownItemRow(
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String,
    value: String,
    ratio: Float,
    isTop: Boolean,
) {
    val barColor = if (isTop) {
        MaterialTheme.styleColors.colorScheme.primary
    } else {
        MaterialTheme.styleColors.colorScheme.primary.copy(alpha = 0.58f)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.compact),
    ) {
        leading()
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.textColors.primary,
                    maxLines = 1,
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(breakdownBarHeight)
                    .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), pillShape)
                    .clip(pillShape),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio.coerceAtLeast(0.03f))
                        .fillMaxHeight()
                        .surface(dataTrackSurface(barColor), pillShape),
                )
            }
        }
    }
}

@Composable
private fun ExpandToggleRow(
    expanded: Boolean,
    totalCount: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LocalMioStyleKit.current.tokens.shapes.pill)
            .clickable(onClick = onClick)
            .padding(vertical = MaterialTheme.mioSpacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (expanded) {
                stringResource(R.string.home_breakdown_collapse)
            } else {
                stringResource(R.string.home_breakdown_expand, totalCount)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.link,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeBreakdownCardPreview() {
    MioTheme {
        HomeBreakdownCard(
            tab = HomeBreakdownTab.Model,
            assistants = emptyList(),
            models = listOf(
                ModelUsageSummary("gemini-2.5-pro", "Gemini 2.5 Pro", "Google", 640_000, 230_000, 290_000, 14, 19),
                ModelUsageSummary("claude-sonnet-4-20250514", "Claude Sonnet 4", "Claude", 280_000, 134_300, 120_000, 9, 12),
                ModelUsageSummary("gpt-4o", "", "OpenAI", 110_000, 48_000, 20_000, 4, 5),
            ),
            onTabSelect = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
