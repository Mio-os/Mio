package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.feature.preset.R

/**
 * 详情页「参数」页签：按产品裁剪仅保留 温度 / Top P / 输出预算 三项（两组卡）。
 * 每项参数可空（未设 = 请求体不带），区间与默认值对齐 MR。
 * 其余采样参数（频率/存在惩罚、Top K、Min P、Top A、重复惩罚）仅不在 UI 露出：
 * PresetModelParams 模型、请求拼装与 ST 导入导出往返全部保留，导入预设里的值照常生效。
 */
@Composable
internal fun PresetParamsTab(
    params: PresetModelParams,
    onParamsChange: (PresetModelParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = Dimens.pageSideInset, end = Dimens.pageSideInset, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        ParamCard(title = stringResource(R.string.preset_param_group_standard)) {
            NullableDoubleField(
                label = stringResource(R.string.preset_param_temperature),
                value = params.temperature,
                defaultValue = 1.0,
                range = 0.0..2.0,
                hint = stringResource(R.string.preset_hint_range_0_2),
                onUpdate = { onParamsChange(params.copy(temperature = it)) },
            )
            CompactDivider()
            NullableDoubleField(
                label = stringResource(R.string.preset_param_top_p),
                value = params.topP,
                defaultValue = 1.0,
                range = 0.0..1.0,
                hint = stringResource(R.string.preset_hint_range_0_1),
                onUpdate = { onParamsChange(params.copy(topP = it)) },
            )
        }

        ParamCard(title = stringResource(R.string.preset_param_group_budget)) {
            NullableIntField(
                label = stringResource(R.string.preset_param_max_tokens),
                value = params.maxTokens,
                defaultValue = 1,
                range = 1..Int.MAX_VALUE,
                hint = stringResource(R.string.preset_hint_max_tokens),
                onUpdate = { onParamsChange(params.copy(maxTokens = it)) },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetParamsTabPreview() {
    MineChatTheme {
        PresetParamsTab(
            params = PresetModelParams(temperature = 1.0, topP = 1.0),
            onParamsChange = {},
        )
    }
}
