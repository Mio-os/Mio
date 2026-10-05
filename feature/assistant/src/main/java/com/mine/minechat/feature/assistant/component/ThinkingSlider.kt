package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.assistant.R

/**
 * ③ 当前档位分区（薄壳）：分区标题 + 卡片外观，滑条本体已上提 designsystem 的 [ThinkingLevelSlider]
 * （§5 两次法则：助手思考子页与聊天配置弹窗共用同一份实现，保证两处档位条完全一致）。
 */
@Composable
internal fun ThinkingSelectSection(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        ThinkingSectionTitle(title = stringResource(R.string.assistant_thinking_select_section))
        ThinkingSectionCard {
            ThinkingLevelSlider(
                labels = labels,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingSelectSectionPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ThinkingSelectSection(
                labels = listOf("关闭", "低", "中", "高"),
                selectedIndex = 1,
                onSelect = {},
            )
            ThinkingSelectSection(labels = listOf("关闭"), selectedIndex = 0, onSelect = {})
        }
    }
}
