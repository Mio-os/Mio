package com.mine.minechat.feature.tools.component.pluginpage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.tools.PluginPageUiState
import kotlinx.serialization.json.JsonObject

// column 组件：纵向布局容器，children 逐个递归渲染。
@Composable
internal fun PluginColumnNode(
    node: JsonObject,
    state: PluginPageUiState,
    onInput: (String, String) -> Unit,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        node.objArray("children").forEach { child ->
            PluginNode(child, state, onInput, onAction)
        }
    }
}
