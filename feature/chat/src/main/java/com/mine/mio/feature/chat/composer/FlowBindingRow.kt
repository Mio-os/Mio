package com.mine.mio.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.rememberConfigurationBindingPicker
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.FlowGraph

@Composable
internal fun rememberFlowBindingItem(flowId: String, flows: List<FlowGraph>, onSelect: (String) -> Unit): CardGroupScope.() -> Unit {
    val options = remember(flows) { flows.map { OptionPickerItem(it.id, it.name.ifBlank { it.id }) } }
    return rememberConfigurationBindingPicker(ConfigurationBinding.Flow, flowId, options, onSelect)
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun FlowBindingRowPreview() {
    MioTheme {
        val flow = FlowGraph(id = "f1", name = "资料整理")
        CardGroup(content = rememberFlowBindingItem(flow.id, listOf(flow)) {})
    }
}
