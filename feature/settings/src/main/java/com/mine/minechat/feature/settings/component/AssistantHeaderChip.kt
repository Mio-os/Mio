package com.mine.minechat.feature.settings.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.feature.settings.R

// 滑动两档从左到右：助手 → 模型（助手默认，居中）
private val SlideOrder = listOf(AssistantHeaderDisplay.Assistant, AssistantHeaderDisplay.Model)

/**
 * 「助手头像显示」二选一滑动胶囊（两档）：助手 → 模型，助手默认居中。
 * 拖拽 / 震动 / 吸附 / 缩放行为见 [SlideSelectChip]（三只胶囊共用基座）。
 */
@Composable
internal fun AssistantHeaderChip(
    current: AssistantHeaderDisplay,
    onSelect: (AssistantHeaderDisplay) -> Unit,
) {
    SlideSelectChip(
        order = SlideOrder,
        current = current,
        onSelect = onSelect,
        label = { display ->
            stringResource(
                when (display) {
                    AssistantHeaderDisplay.Assistant -> R.string.settings_item_assistant_header_assistant
                    AssistantHeaderDisplay.Model -> R.string.settings_item_assistant_header_model
                },
            )
        },
    )
}
