package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroupScope

// 设置骨架期控件：绑定真实状态的开关 item（checked / 回调由上层 ViewModel 注入）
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