package com.mine.minechat.feature.automation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BindingSection
import com.mine.minechat.core.designsystem.component.BindingSectionCard
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfigurationBinding
import com.mine.minechat.core.designsystem.component.configurationBindingItem
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SessionConfig
import kotlin.reflect.KProperty1
import com.mine.minechat.feature.automation.R

internal data class BindingField(
    val title: String?,
    val source: String?,
    val selected: Set<String>,
    val options: List<OptionPickerItem>,
    val onClear: (() -> Unit)? = null,
    val property: KProperty1<SessionConfig, *>? = null,
    val binding: ConfigurationBinding? = null,
    val onSelect: (String) -> Unit,
)

@Composable
internal fun BindingRows(fields: List<BindingField>, onInherit: (KProperty1<SessionConfig, *>) -> Unit = {}) {
    var picker by remember { mutableStateOf<BindingField?>(null) }
    val none = stringResource(R.string.automation_none_selected)
    val selected = fields.firstOrNull { it.binding == null }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL), modifier = Modifier.padding(bottom = Dimens.spacingL)) {
        if (selected != null) {
            CardGroup {
                item(
                    onClick = { picker = selected },
                    headlineContent = { Text(selected.title.orEmpty()) },
                    supportingContent = { Text(selected.value(none)) },
                )
            }
        }
        BindingSection.entries.forEach { section ->
            val rows = fields.filter { it.binding?.section == section }
            if (rows.isNotEmpty()) BindingSectionCard(section) {
                rows.forEach { field ->
                    val binding = requireNotNull(field.binding)
                    configurationBindingItem(binding, field.value(none), onClick = { picker = field })
                }
            }
        }
    }
    // 保留弹层期间随配置流更新的选中状态。
    picker?.let { opened ->
        val field = fields.first { it.binding == opened.binding }
        val missing = field.selected.filter { id -> id.isNotBlank() && field.options.none { it.id == id } }
        val inherit = field.property?.let { OptionPickerItem(InheritBinding, stringResource(R.string.automation_binding_inherit)) }
        val clear = field.onClear?.let { OptionPickerItem(ClearGroups, stringResource(R.string.automation_binding_clear_groups)) }
        SingleOptionPickerDialog(
            title = field.binding?.let { stringResource(it.title) } ?: field.title.orEmpty(), options = listOfNotNull(inherit, clear) + field.options + missing.map { OptionPickerItem(it, it) },
            selectedId = field.selected.firstOrNull(),
            selectedIds = field.selected.takeIf { field.onClear != null },
            onSelect = { id ->
                when (id) {
                    InheritBinding -> field.property?.let(onInherit)
                    ClearGroups -> field.onClear?.invoke()
                    else -> field.onSelect(id)
                }
                if (id == InheritBinding || id == ClearGroups) picker = null
            },
            onDismiss = { picker = null },
        )
    }
}

private fun BindingField.value(none: String): String {
    val value = selected.joinToString("、") { id -> options.firstOrNull { it.id == id }?.label ?: id }.ifBlank { none }
    return listOfNotNull(value, source).joinToString(" · ")
}

private const val InheritBinding = "\u0000inherit"
private const val ClearGroups = "\u0000clear"

@Preview(showBackground = true)
@Composable
private fun BindingRowsPreview() {
    MineChatTheme {
        BindingRows(listOf(BindingField("默认配置来源", null, setOf(""), listOf(OptionPickerItem("", "全局"))) {}))
    }
}
