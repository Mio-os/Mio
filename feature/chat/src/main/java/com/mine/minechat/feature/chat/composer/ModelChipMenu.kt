package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.EntityIconStyle
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R

// 模型 chip 私有尺寸（集中声明）
private val modelChipIconSize = 24.dp
private val modelChipMenuGap = 20.dp
private val modelChipOptionIconSize = 22.dp
private val modelChipOptionGap = 6.dp

// chip 二级叉：-1 = 关 / 0 = 两选项主叉 / 1 = 思考档位 / 2 = 模型选择
private const val ChipPageClosed = -1
private const val ChipPageMain = 0
private const val ChipPageThinking = 1
private const val ChipPageModel = 2

// 模型 chip：左下 32dp 透明热区圆（品牌图标，无模型回退通用图标——原样式，无箭头无文字）。
// 单击 = 上方浮出「思考 | 模型」两叉；思考叉进档位滑条盒，模型叉进选择菜单（含管理尾行）。
@Composable
internal fun ModelChipMenu(
    modelName: String,
    thinking: ThinkingConfig,
    onThinkingLevelSelect: (Int) -> Unit,
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onManageModels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var page by rememberSaveable { mutableIntStateOf(ChipPageClosed) }
    val close: () -> Unit = { page = ChipPageClosed }
    Box(modifier = modifier) {
        Surface(
            onClick = { page = ChipPageMain },
            modifier = Modifier.size(ComposerDimens.buttonSize),
            shape = CircleShape,
            color = Color.Transparent,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (modelName.isBlank()) {
                    Icon(
                        imageVector = AppIcons.Settings_Model,
                        contentDescription = stringResource(R.string.chat_select_model),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(modelChipIconSize),
                    )
                } else {
                    EntityIcon(
                        name = modelName,
                        type = BrandIconType.Model,
                        contentDescription = stringResource(R.string.chat_select_model),
                        style = EntityIconStyle(size = modelChipIconSize, contentSize = modelChipIconSize),
                    )
                }
            }
        }
        // 主叉：思考 | 模型 两选项横排
        DropdownMenu(
            expanded = page == ChipPageMain,
            onDismissRequest = close,
            shape = MaterialTheme.shapes.large,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(modelChipMenuGap),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                ChipOption(
                    icon = AppIcons.Model_Thinking,
                    label = stringResource(R.string.chat_config_thinking),
                    onClick = { page = ChipPageThinking },
                )
                ChipOption(
                    icon = AppIcons.Settings_Model,
                    label = stringResource(R.string.chat_config_section_model),
                    onClick = { page = ChipPageModel },
                )
            }
        }
        ThinkingLevelMenu(
            shown = page == ChipPageThinking,
            thinking = thinking,
            onSelect = onThinkingLevelSelect,
            onDismiss = close,
        )
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = {
                onSelect(it)
                close()
            },
            onDismissRequest = close,
            expanded = page == ChipPageModel,
            footer = {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.chat_model_menu_manage)) },
                    onClick = {
                        onManageModels()
                        close()
                    },
                )
            },
        )
    }
}

// 主叉单选项：图标上、两字标签下。
@Composable
private fun ChipOption(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(modelChipOptionGap),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(modelChipOptionIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ModelChipMenuPreview() {
    MineChatTheme {
        Box(Modifier.padding(16.dp).height(64.dp)) {
            ModelChipMenu(
                modelName = "DeepSeek Chat",
                thinking = ThinkingConfig(),
                onThinkingLevelSelect = {},
                models = listOf(ModelInfo(id = "m1", wireId = "deepseek-chat", name = "DeepSeek Chat", providerId = "p1")),
                currentModelId = "m1",
                onSelect = {},
                onManageModels = {},
            )
        }
    }
}
