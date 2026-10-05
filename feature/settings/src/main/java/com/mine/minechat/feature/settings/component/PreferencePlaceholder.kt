package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroupScope

/**
 * 设置骨架期控件。
 * - [preferenceSwitch]：绑定真实状态的开关（checked / onCheckedChange 由上层 ViewModel 注入，仅落盘、未接入渲染）。
 * - [mockValue]：取值型占位（尾部灰字展示当前值，交互后续接入）。
 */

/** 开关型 item（绑定真实状态）：开关位随传入 checked，切换回调 onCheckedChange（接 ViewModel 落盘）。 */
internal fun CardGroupScope.preferenceSwitch(
    @StringRes headline: Int,
    @StringRes supporting: Int? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    item(
        headlineContent = { Text(stringResource(headline)) },
        supportingContent = supporting?.let { id -> { Text(stringResource(id)) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
    )
}

/** 取值型占位 item（Slider / Select）：尾部灰字展示当前值，交互后续接入。 */
internal fun CardGroupScope.mockValue(
    @StringRes headline: Int,
    @StringRes supporting: Int? = null,
    @StringRes value: Int,
) {
    item(
        headlineContent = { Text(stringResource(headline)) },
        supportingContent = supporting?.let { id -> { Text(stringResource(id)) } },
        trailingContent = {
            Text(
                text = stringResource(value),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}