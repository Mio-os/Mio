package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityIconBackground
import com.mine.minechat.core.designsystem.component.EntityIconSpec
import com.mine.minechat.core.designsystem.component.EntityIconStyle
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.feature.provider.R

// 测试模型弹层的列表封顶高度（提供商动辄几十个模型，超出内部滚动，弹层不撑满整屏）
private val TestModelSheetMaxHeight = 420.dp

// 测试连接前选模型：只列**已挂载的 CHAT 模型**（远端未落库目录不进来——它测不出连接配置），
// 点行即用该模型发最小请求并关层；空集给可读提示，不静默什么都不做。
@Composable
internal fun ProviderTestModelSheet(
    models: List<ModelInfo>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val chatModels = models.filter { it.type == ModelType.CHAT }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Dimens.spacingXl),
        ) {
            Text(
                text = stringResource(R.string.provider_test_model_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.spacingS))
            if (chatModels.isEmpty()) {
                Text(
                    text = stringResource(R.string.provider_test_model_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                    modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingM),
                )
                return@Column
            }
            Column(
                modifier = Modifier
                    .heightIn(max = TestModelSheetMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Dimens.spacingL),
            ) {
                chatModels.forEach { model ->
                    EntityOptionRow(
                        name = model.displayName,
                        // 副标题 = 请求真名：同名显示名下选谁，靠它分辨
                        subtitle = model.wireId,
                        selected = false,
                        onClick = { onPick(model.id) },
                        icon = EntityIconSpec(
                            name = model.wireId,
                            type = BrandIconType.Model,
                            style = EntityIconStyle(
                                size = Dimens.entityOptionRowAvatarSize,
                                contentSize = Dimens.entityOptionRowAvatarSize,
                                background = EntityIconBackground.None,
                            ),
                        ),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderTestModelSheetPreview() {
    MineChatTheme {
        ProviderTestModelSheet(
            models = listOf(
                ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1"),
                ModelInfo(id = "m2", wireId = "o3-mini", name = "o3 mini", providerId = "p1"),
                ModelInfo(id = "m3", wireId = "text-embedding-3", name = "embed", providerId = "p1", type = ModelType.EMBEDDING),
            ),
            onPick = {},
            onDismiss = {},
        )
    }
}
