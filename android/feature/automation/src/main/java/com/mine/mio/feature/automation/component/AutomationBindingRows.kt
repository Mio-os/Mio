package com.mine.mio.feature.automation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.BindingSection
import com.mine.mio.core.designsystem.component.BindingSectionCard
import com.mine.mio.core.designsystem.component.ConfigurationBinding
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.configurationBindingItem
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.automation.R
import kotlin.reflect.KProperty1
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

internal data class BindingField(
    val binding: ConfigurationBinding,
    val selected: Set<String>,
    val options: List<OptionPickerItem>,
    val property: KProperty1<SessionConfig, *>,
    val multiple: Boolean = false,
    val onSelect: (String) -> Unit,
)

@Composable
internal fun BindingRows(
    fields: List<BindingField>,
    inherited: String,
    onReset: (KProperty1<SessionConfig, *>) -> Unit,
) {
    var picker by remember { mutableStateOf<ConfigurationBinding?>(null) }
    var reset by remember { mutableStateOf<ConfigurationBinding?>(null) }
    val unavailable = stringResource(R.string.automation_binding_unavailable)
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l), modifier = Modifier.padding(bottom = MaterialTheme.mioSpacing.l)) {
        BindingSection.entries.forEach { section ->
            val rows = fields.filter { it.binding.section == section }
            if (rows.isNotEmpty()) BindingSectionCard(section) {
                rows.forEach { field ->
                    val value = field.selected.joinToString("、") { id ->
                        field.options.firstOrNull { it.id == id }?.label ?: unavailable
                    }.ifBlank { inherited }
                    configurationBindingItem(
                        field.binding, value, onClick = { picker = field.binding },
                        onClear = if (field.selected.isEmpty()) null else ({ reset = field.binding }),
                    )
                }
            }
        }
    }
    fields.firstOrNull { it.binding == picker }?.let { field ->
        SingleOptionPickerDialog(
            title = stringResource(field.binding.title),
            options = field.options,
            selectedId = field.selected.firstOrNull(),
            selectedIds = field.selected.takeIf { field.multiple },
            onSelect = field.onSelect,
            onDismiss = { picker = null },
        )
    }
    fields.firstOrNull { it.binding == reset }?.let { field ->
        ConfirmDialog(
            title = stringResource(R.string.automation_binding_reset_title),
            message = stringResource(R.string.automation_binding_reset_message, stringResource(field.binding.title), inherited),
            confirmLabel = stringResource(R.string.automation_binding_reset),
            onDismiss = { reset = null },
            onConfirm = { onReset(field.property); reset = null },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun BindingRowsPreview() {
    MioTheme {
        BindingRows(
            listOf(BindingField(ConfigurationBinding.Preset, emptySet(), emptyList(), SessionConfig::presetId) {}),
            inherited = "跟随全局",
            onReset = {},
        )
    }
}
