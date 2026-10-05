package com.mine.minechat.feature.regex.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.feature.regex.R

// 五个生效位置固定展示顺序（对齐 ST placement 码序）
private val PlacementOrder = listOf(
    RegexPlacement.USER_INPUT,
    RegexPlacement.AI_OUTPUT,
    RegexPlacement.SLASH,
    RegexPlacement.WORLD_INFO,
    RegexPlacement.REASONING,
)

/** 生效位置 → 文案资源（列表摘要与影响范围 chips 共用；原 RegexScriptCard 迁入，卡已删）。 */
internal fun placementLabelRes(placement: RegexPlacement): Int = when (placement) {
    RegexPlacement.USER_INPUT -> R.string.regex_placement_user_input
    RegexPlacement.AI_OUTPUT -> R.string.regex_placement_ai_output
    RegexPlacement.SLASH -> R.string.regex_placement_slash
    RegexPlacement.WORLD_INFO -> R.string.regex_placement_world_info
    RegexPlacement.REASONING -> R.string.regex_placement_reasoning
}

/** 列表卡摘要（EntityCard subtitle 用）：启停 · 生效位置（/ 连接）· 宏替换（仅 substituteRegex 时追加）。 */
@Composable
internal fun regexSummary(script: RegexScript): String {
    val state = stringResource(
        if (script.disabled) R.string.regex_state_disabled else R.string.regex_state_enabled
    )
    val placements = if (script.placement.isEmpty()) {
        stringResource(R.string.regex_summary_no_placement)
    } else {
        // stringResource 不能在 joinToString/map 的非 @Composable lambda 里调用：for 循环先收集再拼接
        val labels = ArrayList<String>(script.placement.size)
        for (placement in script.placement) {
            labels += stringResource(placementLabelRes(placement))
        }
        labels.joinToString("/")
    }
    return if (script.substituteRegex) {
        "$state · $placements · ${stringResource(R.string.regex_summary_macro)}"
    } else {
        "$state · $placements"
    }
}

/**
 * 影响范围多选 chips：两枚一行等宽（落单补占位），点选切换（已选移除 / 未选加入）。
 * 对齐 MR SelectChips 版式，仅正则编辑器使用 → feature 私有组件。
 */
@Composable
internal fun PlacementChipGrid(
    selected: Set<RegexPlacement>,
    onToggle: (RegexPlacement) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        PlacementOrder.chunked(2).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                rowItems.forEach { placement ->
                    FilterChip(
                        selected = placement in selected,
                        onClick = { onToggle(placement) },
                        label = { Text(stringResource(placementLabelRes(placement))) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PlacementChipGridPreview() {
    MineChatTheme {
        PlacementChipGrid(
            selected = setOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
            onToggle = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
