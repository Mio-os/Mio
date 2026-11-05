package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState

// 模型 chip 私有尺寸（集中声明）
private val modelChipIconSize = 24.dp
// 两叉单容器：圆角、内槽宽、图标
private val modelChipForkCorner = 20.dp
private val modelChipForkSlotSize = 52.dp
private val modelChipForkIconSize = 22.dp

// chip 二级态：-1 = 关 / 0 = 两叉容器 / 1 = 思考弹窗 / 2 = 模型选择
private const val ChipPageClosed = -1
private const val ChipPageMain = 0
private const val ChipPageThinking = 1
private const val ChipPageModel = 2

// 模型 chip：左下 32dp 透明热区圆（品牌图标，无模型回退通用图标——原样式，无箭头无文字）。
// 单击 → 上方浮出**单容器**两叉（思考/模型两枚图标同一块圆角板，输入框同款表面：颗粒/玻璃 + 发丝描边）；
// 思考叉 → 旧版档位弹窗，模型叉 → 模型选择菜单。
@Composable
internal fun ModelChipMenu(
    modelName: String,
    thinking: ThinkingConfig,
    onThinkingLevelSelect: (Int) -> Unit,
    models: List<ModelInfo>,
    currentModelId: String,
    onSelect: (String) -> Unit,
    onManageModels: () -> Unit,
    // 毛玻璃开关与采样源：两叉为小面积浮层，按破例文档 E-001 允许跨窗采样
    glassBlur: Boolean = false,
    hazeState: HazeState? = null,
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
        // 两叉：思考/模型 同一块圆角容器（单容器，非两枚独立圆）
        DropdownMenu(
            expanded = page == ChipPageMain,
            onDismissRequest = close,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            // 输入框同款表面：颗粒贴纸（玻璃开 = 毛玻璃）+ 发丝描边（破例 E-001：小面积浮层跨窗采样）
            val surfaceStyle = surfaceStylePack(glassBlur && hazeState != null).composer
            Column(
                modifier = Modifier.surface(
                    surfaceStyle,
                    RoundedCornerShape(modelChipForkCorner),
                    hazeState,
                ),
            ) {
                ChipForkSlot(
                    icon = AppIcons.Model_Thinking,
                    contentDescription = stringResource(R.string.chat_config_thinking),
                    onClick = { page = ChipPageThinking },
                )
                ChipForkSlot(
                    icon = AppIcons.Settings_Model,
                    contentDescription = stringResource(R.string.chat_config_section_model),
                    onClick = { page = ChipPageModel },
                )
            }
        }
        // 思考叉：旧版档位弹窗（滑条 + 完成）
        if (page == ChipPageThinking) {
            ThinkingLevelDialog(
                labels = thinking.levels.map { it.label },
                selectedIndex = thinking.selectedIndex,
                onSelect = onThinkingLevelSelect,
                onDismiss = close,
            )
        }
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
                DropdownMenuItem(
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

// 两叉槽位：容器内一枚图标一格，整格可点。
@Composable
private fun ChipForkSlot(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(modelChipForkCorner),
        color = Color.Transparent,
        modifier = Modifier.size(width = modelChipForkSlotSize, height = modelChipForkSlotSize),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(modelChipForkIconSize),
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
