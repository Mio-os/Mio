package com.mine.minechat.feature.worldbook.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorDropdownField
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EditorToggleField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorldInfoPosition
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.WorldBookEntryUiState

/**
 * 条目编辑页「激活」页签：常驻 / 注入位置（8 位）/ @深度（仅 AT_DEPTH 时出现）/
 * 注入角色 / 排序权重 / 概率激活（勾选后才出现概率输入）。
 *
 * 2026-09-26 ④ A批拆包：主件只留滚动 Column 骨架；字段按内聚分两组——
 * 注入组 [InjectionFields]（两张选项表仅其消费，随迁）+ 排序/概率组 [OrderProbabilityFields]。
 */
@Composable
internal fun EntryActivationTab(
    uiState: WorldBookEntryUiState,
    onConstantChange: (Boolean) -> Unit,
    onPositionChange: (Int) -> Unit,
    onDepthTextChange: (String) -> Unit,
    onRoleChange: (Int) -> Unit,
    onSortOrderTextChange: (String) -> Unit,
    onUseProbabilityChange: (Boolean) -> Unit,
    onProbabilityTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        InjectionFields(
            uiState = uiState,
            onConstantChange = onConstantChange,
            onPositionChange = onPositionChange,
            onDepthTextChange = onDepthTextChange,
            onRoleChange = onRoleChange,
        )
        OrderProbabilityFields(
            uiState = uiState,
            onSortOrderTextChange = onSortOrderTextChange,
            onUseProbabilityChange = onUseProbabilityChange,
            onProbabilityTextChange = onProbabilityTextChange,
        )
    }
}

/** 注入组字段：常驻 / 注入位置 / @深度（仅 AT_DEPTH）/ 注入角色。 */
@Composable
private fun InjectionFields(
    uiState: WorldBookEntryUiState,
    onConstantChange: (Boolean) -> Unit,
    onPositionChange: (Int) -> Unit,
    onDepthTextChange: (String) -> Unit,
    onRoleChange: (Int) -> Unit,
) {
    // 注入位置八位（对齐 worldinfo.py POS，整数码存库）
    val positionOptions = listOf(
        WorldInfoPosition.BEFORE.code.toString() to stringResource(R.string.worldbook_pos_before),
        WorldInfoPosition.AFTER.code.toString() to stringResource(R.string.worldbook_pos_after),
        WorldInfoPosition.AN_TOP.code.toString() to stringResource(R.string.worldbook_pos_an_top),
        WorldInfoPosition.AN_BOTTOM.code.toString() to stringResource(R.string.worldbook_pos_an_bottom),
        WorldInfoPosition.AT_DEPTH.code.toString() to stringResource(R.string.worldbook_pos_at_depth),
        WorldInfoPosition.EM_TOP.code.toString() to stringResource(R.string.worldbook_pos_em_top),
        WorldInfoPosition.EM_BOTTOM.code.toString() to stringResource(R.string.worldbook_pos_em_bottom),
        WorldInfoPosition.OUTLET.code.toString() to stringResource(R.string.worldbook_pos_outlet),
    )
    // 深度注入角色：0=system 1=user 2=assistant（assembler.py group_depth）
    val roleOptions = listOf(
        "0" to stringResource(R.string.worldbook_entry_role_system),
        "1" to stringResource(R.string.worldbook_entry_role_user),
        "2" to stringResource(R.string.worldbook_entry_role_assistant),
    )

    EditorToggleField(
        label = stringResource(R.string.worldbook_entry_constant),
        checked = uiState.constant,
        onCheckedChange = onConstantChange,
    )
    EditorDropdownField(
        label = stringResource(R.string.worldbook_entry_position),
        valueKey = uiState.positionCode.toString(),
        options = positionOptions,
        onValueChange = { key -> onPositionChange(key.toInt()) },
    )
    if (uiState.positionCode == WorldInfoPosition.AT_DEPTH.code) {
        EditorTextField(
            label = stringResource(R.string.worldbook_entry_depth),
            value = uiState.depthText,
            onValueChange = onDepthTextChange,
            keyboardType = KeyboardType.Number,
        )
    }
    EditorDropdownField(
        label = stringResource(R.string.worldbook_entry_role),
        valueKey = uiState.role.toString(),
        options = roleOptions,
        onValueChange = { key -> onRoleChange(key.toInt()) },
    )
}

/** 排序/概率组字段：排序权重 + 概率激活（勾选后才出现概率输入）。 */
@Composable
private fun OrderProbabilityFields(
    uiState: WorldBookEntryUiState,
    onSortOrderTextChange: (String) -> Unit,
    onUseProbabilityChange: (Boolean) -> Unit,
    onProbabilityTextChange: (String) -> Unit,
) {
    EditorTextField(
        label = stringResource(R.string.worldbook_entry_sort_order),
        value = uiState.sortOrderText,
        onValueChange = onSortOrderTextChange,
        keyboardType = KeyboardType.Number,
    )
    EditorToggleField(
        label = stringResource(R.string.worldbook_entry_use_probability),
        checked = uiState.useProbability,
        onCheckedChange = onUseProbabilityChange,
    )
    if (uiState.useProbability) {
        EditorTextField(
            label = stringResource(R.string.worldbook_entry_probability),
            value = uiState.probabilityText,
            onValueChange = onProbabilityTextChange,
            keyboardType = KeyboardType.Number,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun EntryActivationTabPreview() {
    MineChatTheme {
        EntryActivationTab(
            uiState = WorldBookEntryUiState(
                constant = true,
                positionCode = WorldInfoPosition.AT_DEPTH.code,
                useProbability = true,
            ),
            onConstantChange = {},
            onPositionChange = {},
            onDepthTextChange = {},
            onRoleChange = {},
            onSortOrderTextChange = {},
            onUseProbabilityChange = {},
            onProbabilityTextChange = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
