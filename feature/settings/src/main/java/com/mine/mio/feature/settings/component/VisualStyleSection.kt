package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R

// UI 风格选择区：2 列网格展示全部内置骨相骨架预览卡（Mio 原风 / 纯新拟态 / 液态玻璃 / Material 3 Expressive），
// 360dp 窄屏每行两卡保证视觉清晰不挤压；颜色模式唯一入口留在「设置主页 → 通用设置」。
@Composable
internal fun VisualStyleSection(
    styleKitId: String,
    onStyleKitSelect: (String) -> Unit,
) {
    val activeKit = MioStyleKits.resolve(styleKitId)

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(R.string.settings_sub_ui_style),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.textColors.link,
            modifier = Modifier.padding(
                start = Dimens.cardGroupTitleStart,
                top = Dimens.cardGroupTitleVertical,
                bottom = Dimens.spacingXs,
            ),
        )

        MioStyleKits.all().chunked(2).forEach { rowKits ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                rowKits.forEach { kit ->
                    StyleKitWireframeCard(
                        kit = kit,
                        selected = kit.id == activeKit.id,
                        onClick = { onStyleKitSelect(kit.id) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowKits.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun VisualStyleSectionPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            VisualStyleSection(
                styleKitId = MioStyleKits.ID_FLOATING,
                onStyleKitSelect = {},
            )
        }
    }
}
